package com.ytprolite.app.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object VideoDownloadManager {

    data class DownloadResult(val started: Boolean, val message: String)

    suspend fun downloadVideoToLocalStorage(
        context: Context,
        videoId: String,
        rawTitle: String,
        preferredQuality: String,
        inPageDirectUrl: String
    ): DownloadResult = withContext(Dispatchers.IO) {
        val safeTitle = rawTitle
            .replace(Regex("[^a-zA-Z0-9\\s_-]"), "")
            .trim()
            .take(50)
            .ifEmpty { "YT_Video_$videoId" }

        val ext = if (preferredQuality == "audio") "m4a" else "mp4"
        val fileName = "${safeTitle}_${preferredQuality}.$ext"

        // Step 1: Prefer already extracted direct URL from WebView player, otherwise resolve via Innertube ANDROID client
        val finalUrl = inPageDirectUrl.takeIf { it.startsWith("http") }
            ?: resolveDirectStreamUrl(videoId, preferredQuality)

        if (finalUrl.isNullOrBlank()) {
            return@withContext DownloadResult(
                false,
                "Stream URL lock/cipher me hai. Video 2-3 sec play karke dubara Save MP4 tap karein."
            )
        }

        return@withContext runCatching {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(finalUrl)).apply {
                setTitle(safeTitle)
                setDescription("Saving $preferredQuality $ext to Local Storage")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
                addRequestHeader(
                    "User-Agent",
                    "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip"
                )
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "YTProPremium/$fileName"
                )
            }
            dm.enqueue(req)
            DownloadResult(true, "Downloading started -> Downloads/YTProPremium/$fileName")
        }.getOrElse { err ->
            DownloadResult(false, "Download error: ${err.localizedMessage}")
        }
    }

    private fun resolveDirectStreamUrl(videoId: String, preferredQuality: String): String? {
        if (videoId.isBlank()) return null
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "ANDROID")
                    put("clientVersion", "19.29.37")
                    put("androidSdkVersion", 34)
                    put("hl", "en")
                    put("gl", "IN")
                })
            })
        }

        val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 10000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip")
        }

        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val streaming = json.optJSONObject("streamingData") ?: return null

            val formats = streaming.optJSONArray("formats")
            val adaptive = streaming.optJSONArray("adaptiveFormats")
            val targetHeight = when (preferredQuality) {
                "1080p" -> 1080
                "720p" -> 720
                "480p" -> 480
                else -> 360
            }

            if (preferredQuality == "audio" && adaptive != null) {
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.getJSONObject(i)
                    val mime = f.optString("mimeType")
                    val url = f.optString("url")
                    if (mime.contains("audio/mp4") && url.startsWith("http")) return url
                }
            }

            var bestProgressive: String? = null
            var bestHeight = 0
            if (formats != null) {
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    val url = f.optString("url")
                    val h = f.optInt("height", 0)
                    if (url.startsWith("http")) {
                        if (h == targetHeight) return url
                        if (h in (bestHeight + 1)..targetHeight || bestProgressive == null) {
                            bestHeight = h
                            bestProgressive = url
                        }
                    }
                }
            }
            if (!bestProgressive.isNullOrBlank()) return bestProgressive

            if (adaptive != null) {
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.getJSONObject(i)
                    val mime = f.optString("mimeType")
                    val url = f.optString("url")
                    if (mime.contains("video/mp4") && url.startsWith("http")) return url
                }
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
