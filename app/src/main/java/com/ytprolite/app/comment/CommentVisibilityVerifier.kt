package com.ytprolite.app.comment

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object CommentVisibilityVerifier {

    /**
     * Checks publicly (without user login cookies) whether a newly posted comment
     * appears in the video's public comment thread response.
     */
    suspend fun isCommentPubliclyVisible(videoId: String, commentText: String): Boolean =
        withContext(Dispatchers.IO) {
            if (videoId.isBlank() || commentText.isBlank()) return@withContext false
            val targetSnippet = commentText.trim().take(36).lowercase()

            runCatching {
                // Step 1: Fetch public /next payload to get comments continuation token
                val nextPayload = JSONObject().apply {
                    put("videoId", videoId)
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20240826.01.00")
                            put("hl", "en")
                            put("gl", "IN")
                        })
                    })
                }
                val firstResp = postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", nextPayload.toString())
                    ?: return@withContext false

                if (firstResp.lowercase().contains(targetSnippet)) return@withContext true

                // Step 2: Find newest/comments continuation token and query public comments
                val tokenRegex = Regex("\"token\":\"([^\"]{20,})\"")
                val tokens = tokenRegex.findAll(firstResp).map { it.groupValues[1] }.take(3).toList()
                for (tok in tokens) {
                    val contPayload = JSONObject().apply {
                        put("continuation", tok)
                        put("context", nextPayload.getJSONObject("context"))
                    }
                    val contResp = postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", contPayload.toString())
                    if (contResp != null && contResp.lowercase().contains(targetSnippet)) {
                        return@withContext true
                    }
                }
                false
            }.getOrDefault(false)
        }

    private fun postJson(urlStr: String, body: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 9000
            readTimeout = 9000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
            )
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }
}
