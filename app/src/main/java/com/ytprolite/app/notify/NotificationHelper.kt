package com.ytprolite.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ytprolite.app.MainActivity
import com.ytprolite.app.R
import com.ytprolite.app.data.PrefsManager
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

object NotificationHelper {

    const val CH_NEW_VIDEO = "ytpro_new_video_v2"
    const val CH_LIVE_NOW = "ytpro_live_now_v2"
    const val CH_REPLY = "ytpro_reply_v2"
    const val CH_ONLINE_DOT = "ytpro_online_dot_v2"
    const val CH_COMMENT_STATUS = "ytpro_comment_status_v2"
    const val CH_SERVICE = "ytpro_monitor_service"
    const val CH_AUDIO = "ytpro_bg_audio_service"

    private val notifId = AtomicInteger(2000)
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val alertSound = Uri.parse("android.resource://${context.packageName}/${R.raw.alert_beep}")
        val liveSound = Uri.parse("android.resource://${context.packageName}/${R.raw.live_beep}")
        val replySound = Uri.parse("android.resource://${context.packageName}/${R.raw.reply_beep}")
        val pubSound = Uri.parse("android.resource://${context.packageName}/${R.raw.published_beep}")

        val channels = listOf(
            NotificationChannel(CH_NEW_VIDEO, "New Video Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(alertSound, audioAttrs)
                enableVibration(true)
            },
            NotificationChannel(CH_LIVE_NOW, "Channel Live Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(liveSound, audioAttrs)
                enableVibration(true)
            },
            NotificationChannel(CH_REPLY, "Comment Reply Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(replySound, audioAttrs)
                enableVibration(true)
            },
            NotificationChannel(CH_ONLINE_DOT, "Channel Online / Blue Dot Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(alertSound, audioAttrs)
                enableVibration(true)
            },
            NotificationChannel(CH_COMMENT_STATUS, "Comment Published Status", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(pubSound, audioAttrs)
                enableVibration(true)
            },
            NotificationChannel(CH_SERVICE, "Background Monitor", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CH_AUDIO, "Background Music Playback", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannels(channels)
    }

    fun playInstantBeep() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
        }
    }

    private fun speakIfEnabled(context: Context, prefs: PrefsManager, text: String) {
        if (!prefs.voiceAnnounceEnabled) return
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale("en", "IN")
                    ttsReady = true
                    tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "ytpro_tts")
                }
            }
        } else if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "ytpro_tts")
        }
    }

    fun notifyNewVideo(context: Context, channelName: String, videoTitle: String, videoUrl: String) {
        send(context, CH_NEW_VIDEO, "New Video - $channelName", videoTitle, videoUrl, "New video from $channelName")
    }

    fun notifyChannelLive(context: Context, channelName: String, profileName: String, url: String = "https://m.youtube.com/feed/subscriptions") {
        send(context, CH_LIVE_NOW, "LIVE NOW - $channelName", "Channel is Live! (Profile: $profileName)", url, "$channelName is now live")
    }

    fun notifyCommentReply(context: Context, channelName: String, profileName: String, preview: String) {
        send(
            context,
            CH_REPLY,
            "Reply - $channelName",
            "Profile [$profileName]: $preview",
            "https://m.youtube.com/feed/notifications",
            "Reply from $channelName on $profileName",
            openQuickReply = true
        )
    }

    fun notifyChannelOnlineBlueDot(context: Context, channelName: String, profileName: String) {
        send(
            context,
            CH_ONLINE_DOT,
            "Online - $channelName",
            "Blue dot / new activity detected on $profileName",
            "https://m.youtube.com/feed/subscriptions",
            "Online $channelName"
        )
    }

    fun notifyCommentPublishedStatus(context: Context, profileName: String, isPublic: Boolean, snippet: String) {
        val title = if (isPublic) "✓ Comment Publicly Visible ($profileName)" else "⏳ Comment Held / Not Public Yet ($profileName)"
        val body = if (isPublic) {
            "Verified live for everyone: '${snippet.take(70)}'"
        } else {
            "YouTube filter ne abhi hold kiya hai: '${snippet.take(70)}'"
        }
        send(context, CH_COMMENT_STATUS, title, body, "", title)
    }

    private fun send(
        context: Context,
        channelId: String,
        title: String,
        body: String,
        targetUrl: String,
        ttsMessage: String,
        openQuickReply: Boolean = false
    ) {
        val prefs = PrefsManager(context)
        if (prefs.beepSoundEnabled) playInstantBeep()
        speakIfEnabled(context, prefs, ttsMessage)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (targetUrl.isNotBlank()) putExtra("open_url", targetUrl)
            putExtra("open_quick_reply", openQuickReply)
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId.incrementAndGet(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)

        if (openQuickReply) {
            builder.addAction(R.drawable.ic_reply, "Quick Reply", pi)
        }

        NotificationManagerCompat.from(context).notify(notifId.incrementAndGet(), builder.build())
    }
}
