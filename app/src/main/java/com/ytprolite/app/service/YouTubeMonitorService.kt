package com.ytprolite.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ytprolite.app.MainActivity
import com.ytprolite.app.R
import com.ytprolite.app.data.PrefsManager
import com.ytprolite.app.notify.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

class YouTubeMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private lateinit var prefs: PrefsManager

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        NotificationHelper.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildForegroundNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        ServiceCompat.startForeground(this, 101, notification, fgsType)

        startPollingLoop()
        return START_STICKY
    }

    private fun buildForegroundNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, NotificationHelper.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("YT Premium Pro Monitor Active")
            .setContentText("Checking Live, New Videos, Replies & Blue-Dot updates...")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun startPollingLoop() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                if (prefs.monitorEnabled) checkTrackedChannels()
                delay(90_000L)
            }
        }
    }

    private fun checkTrackedChannels() {
        val channels = prefs.getTrackedChannels()
        for (ch in channels) {
            runCatching {
                val xml = fetchText("https://www.youtube.com/feeds/videos.xml?channel_id=${ch.channelId}")
                if (xml != null) {
                    val vidId = Regex("<yt:videoId>([^<]+)</yt:videoId>").find(xml)?.groupValues?.get(1)
                    val title = Regex("<entry>[\\s\\S]*?<title>([^<]+)</title>").find(xml)?.groupValues?.get(1)
                    if (!vidId.isNullOrBlank()) {
                        val prev = prefs.getLastVideoId(ch.channelId)
                        if (prev != null && prev != vidId) {
                            NotificationHelper.notifyNewVideo(
                                this,
                                ch.name,
                                title ?: "New upload available",
                                "https://m.youtube.com/watch?v=$vidId"
                            )
                            NotificationHelper.notifyChannelOnlineBlueDot(this, ch.name, "Subscribed Feed")
                        }
                        prefs.setLastVideoId(ch.channelId, vidId)
                    }
                }

                val livePage = fetchText("https://www.youtube.com/channel/${ch.channelId}/live")
                if (livePage != null) {
                    val isLiveNow = livePage.contains("\"isLive\":true") || livePage.contains("\"isLiveNow\":true")
                    val wasLive = prefs.wasChannelLive(ch.channelId)
                    if (isLiveNow && !wasLive) {
                        NotificationHelper.notifyChannelLive(
                            this,
                            ch.name,
                            "All Profiles",
                            "https://m.youtube.com/channel/${ch.channelId}/live"
                        )
                    }
                    prefs.setChannelLive(ch.channelId, isLiveNow)
                }
            }
        }
    }

    private fun fetchText(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0 Mobile Safari/537.36"
            )
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, YouTubeMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, YouTubeMonitorService::class.java))
        }
    }
}
