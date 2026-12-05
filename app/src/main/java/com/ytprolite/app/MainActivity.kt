package com.ytprolite.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.switchmaterial.SwitchMaterial
import com.ytprolite.app.adblock.AdBlockEngine
import com.ytprolite.app.comment.CommentVisibilityVerifier
import com.ytprolite.app.data.AdBlockConfig
import com.ytprolite.app.data.PrefsManager
import com.ytprolite.app.databinding.ActivityMainBinding
import com.ytprolite.app.download.VideoDownloadManager
import com.ytprolite.app.notify.NotificationHelper
import com.ytprolite.app.service.BackgroundAudioService
import com.ytprolite.app.service.YouTubeMonitorService
import com.ytprolite.app.web.BackgroundWebView
import com.ytprolite.app.web.YTBridgeListener
import com.ytprolite.app.web.YTJsBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity(), YTBridgeListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private lateinit var adConfig: AdBlockConfig

    private val profileCount = 5
    private val profileWebViews = arrayOfNulls<BackgroundWebView>(profileCount)
    private val profilePills = mutableListOf<TextView>()
    private val adsBlockedCount = AtomicInteger(0)
    private val proxyExecutor = Executors.newSingleThreadExecutor()

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var isVideoCurrentlyPlaying = false
    private var currentVideoTitle = "YouTube Premium Audio"

    private val quickTemplates = listOf(
        "Bahut informative video hai!",
        "Great explanation, kaafi helpful laga.",
        "Awesome content, waiting for next part!",
        "Nice breakdown, clear samajh aa gaya.",
        "Superb video quality & topic!"
    )

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && prefs.monitorEnabled) {
            YouTubeMonitorService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyImmersiveStatusBar()
        setupEdgeInsets()

        prefs = PrefsManager(this)
        adConfig = prefs.getAdBlockConfig()

        setupProfileBar()
        setupQuickReplyTemplates()
        setupClickListeners()
        setupBackNavigation()

        switchToProfile(prefs.activeProfileIndex)
        handleIncomingIntent(intent)
        requestNotificationPermissionAndStartMonitor()
        updateBgMusicIndicator()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveStatusBar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveStatusBar()
        }
    }

    /**
     * Hides top status bar (time, battery, 5G signal) cleanly while using the app.
     * Swiping down from top temporarily reveals it, then auto-hides again.
     */
    private fun applyImmersiveStatusBar() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.statusBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun setupEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(navBars.bottom, ime.bottom)
            v.setPadding(navBars.left, 0, navBars.right, bottomInset)
            insets
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val url = intent?.getStringExtra("open_url") ?: intent?.dataString
        if (!url.isNullOrBlank() && url.contains("youtu")) {
            getCurrentWebView()?.loadUrl(url)
        }
        if (intent?.getBooleanExtra("open_quick_reply", false) == true) {
            binding.quickReplyDock.visibility = View.VISIBLE
            binding.etQuickReply.requestFocus()
        }
    }

    private fun requestNotificationPermissionAndStartMonitor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        if (prefs.monitorEnabled) {
            YouTubeMonitorService.start(this)
        }
    }

    // --- Picture-in-Picture (PiP) Support ---
    private fun enterPipModeSafely() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, "Device PiP support nahi karta", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }.onFailure {
            Toast.makeText(this, "PiP error: ${it.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val url = getCurrentWebView()?.url.orEmpty()
        val onVideo = url.contains("/watch") || url.contains("/shorts/")
        if (adConfig.autoPip && onVideo && isVideoCurrentlyPlaying) {
            enterPipModeSafely()
        } else if (adConfig.backgroundPlay && isVideoCurrentlyPlaying) {
            BackgroundAudioService.start(this, currentVideoTitle)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val chromeVis = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        binding.topBrandBar.visibility = chromeVis
        binding.profileStripBar.visibility = chromeVis
        binding.bottomBar.visibility = chromeVis
        if (isInPictureInPictureMode) {
            binding.quickReplyDock.visibility = View.GONE
        } else {
            applyImmersiveStatusBar()
        }
    }

    // --- Multi-Profile Live Management + Per-Profile Device & Proxy ---
    private fun setupProfileBar() {
        binding.profileBarContainer.removeAllViews()
        profilePills.clear()

        for (i in 0 until profileCount) {
            val pill = TextView(this).apply {
                text = prefs.getProfileName(i)
                textSize = 11.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(24, 8, 24, 8)
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                layoutParams = lp
                setOnClickListener { switchToProfile(i) }
                setOnLongClickListener {
                    showRenameProfileDialog(i)
                    true
                }
            }
            profilePills.add(pill)
            binding.profileBarContainer.addView(pill)
        }
        refreshProfileBarUI()
    }

    private fun refreshProfileBarUI() {
        val active = prefs.activeProfileIndex
        val dev = prefs.getDeviceForProfile(active)
        val hasProxy = prefs.getProfileProxy(active).isNotBlank()
        profilePills.forEachIndexed { idx, tv ->
            tv.text = prefs.getProfileName(idx)
            tv.setBackgroundResource(
                if (idx == active) R.drawable.bg_pill_active else R.drawable.bg_pill_inactive
            )
        }
        val netLabel = if (hasProxy) "Proxy ON" else "Direct Net"
        binding.tvReplyProfileBadge.text =
            "${prefs.getProfileName(active)} • ${dev.label} • $netLabel"
    }

    private fun showRenameProfileDialog(index: Int) {
        val input = EditText(this).apply {
            setText(prefs.getProfileName(index))
            setTextColor(Color.WHITE)
            hint = "Profile Name (e.g. Main / Tech)"
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Profile ${index + 1}")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefs.setProfileName(index, input.text.toString())
                refreshProfileBarUI()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyProxyForProfile(index: Int) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
        val proxyStr = prefs.getProfileProxy(index)
        runCatching {
            if (proxyStr.isBlank()) {
                ProxyController.getInstance().clearProxyOverride(proxyExecutor) {}
            } else {
                val config = ProxyConfig.Builder()
                    .addProxyRule(proxyStr)
                    .addDirect()
                    .build()
                ProxyController.getInstance().setProxyOverride(config, proxyExecutor) {}
            }
        }
    }

    private fun switchToProfile(index: Int) {
        prefs.activeProfileIndex = index
        applyProxyForProfile(index)
        refreshProfileBarUI()

        if (profileWebViews[index] == null) {
            val wv = createProfileWebView(index)
            profileWebViews[index] = wv
            binding.webViewContainer.addView(
                wv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            wv.loadUrl("https://m.youtube.com")
        }

        for (i in 0 until profileCount) {
            profileWebViews[i]?.visibility = if (i == index) View.VISIBLE else View.GONE
        }
    }

    private fun getCurrentWebView(): BackgroundWebView? = profileWebViews[prefs.activeProfileIndex]

    @SuppressLint("SetJavaScriptEnabled")
    private fun createProfileWebView(profileIndex: Int): BackgroundWebView {
        val webView = BackgroundWebView(this)
        webView.keepAudioAliveInBackground = adConfig.backgroundPlay
        val profileKey = "ytpro_premium_profile_$profileIndex"
        val deviceProfile = prefs.getDeviceForProfile(profileIndex)

        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(webView, profileKey)
            }
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = deviceProfile.userAgent
        }

        webView.addJavascriptInterface(YTJsBridge(this), "YTProBridge")

        fun injectAllScripts(targetView: WebView?) {
            val profileName = prefs.getProfileName(profileIndex)
            val js = AdBlockEngine.buildInjectionScript(
                adConfig,
                profileName,
                deviceProfile,
                prefs.downloadQuality
            )
            targetView?.evaluateJavascript(js, null)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (AdBlockEngine.shouldBlockUrl(url, adConfig)) {
                    onAdBlocked("Method1-Network")
                    return AdBlockEngine.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectAllScripts(view)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                injectAllScripts(view)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (profileIndex != prefs.activeProfileIndex) return
                binding.progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                binding.progressBar.progress = newProgress
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customFullscreenView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customFullscreenView = view
                customViewCallback = callback
                binding.fullscreenContainer.addView(view)
                binding.fullscreenContainer.visibility = View.VISIBLE
                binding.topBrandBar.visibility = View.GONE
                binding.profileStripBar.visibility = View.GONE
                binding.bottomBar.visibility = View.GONE
                binding.quickReplyDock.visibility = View.GONE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                applyImmersiveStatusBar()
            }

            override fun onHideCustomView() {
                binding.fullscreenContainer.removeAllViews()
                binding.fullscreenContainer.visibility = View.GONE
                binding.topBrandBar.visibility = View.VISIBLE
                binding.profileStripBar.visibility = View.VISIBLE
                binding.bottomBar.visibility = View.VISIBLE
                customFullscreenView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                applyImmersiveStatusBar()
            }
        }

        return webView
    }

    // --- Smart Anti-Spam Humanized Commenting ---
    private fun setupQuickReplyTemplates() {
        binding.quickTemplatesContainer.removeAllViews()
        for (tpl in quickTemplates) {
            val chip = TextView(this).apply {
                text = tpl
                textSize = 11.5f
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.bg_pill_inactive)
                setPadding(20, 8, 20, 8)
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                layoutParams = lp
                setOnClickListener {
                    binding.etQuickReply.setText(tpl)
                }
            }
            binding.quickTemplatesContainer.addView(chip)
        }
    }

    private fun sendSmartHumanizedComment(rawText: String) {
        val clean = rawText.trim()
        if (clean.isEmpty()) return
        val activeIdx = prefs.activeProfileIndex
        val profileName = prefs.getProfileName(activeIdx)
        val now = System.currentTimeMillis()

        val globalElapsedSec = (now - prefs.getLastGlobalCommentTime()) / 1000L
        if (adConfig.humanizedComment && globalElapsedSec in 1..24) {
            val waitLeft = 25 - globalElapsedSec
            binding.tvCommentVerifyStatus.setTextColor(ContextCompat.getColor(this, R.color.yt_amber))
            binding.tvCommentVerifyStatus.text = "Cooldown: ${waitLeft}s (Anti-Spam)"
            Toast.makeText(
                this,
                "Spam se bachne ke liye ${waitLeft}s ruk kar post karein (ya dubara Post tap karein)",
                Toast.LENGTH_SHORT
            ).show()
            prefs.setLastGlobalCommentTime(0L)
            return
        }

        prefs.setLastCommentTime(activeIdx, now)
        prefs.setLastGlobalCommentTime(now)

        binding.tvCommentVerifyStatus.setTextColor(ContextCompat.getColor(this, R.color.yt_blue))
        binding.tvCommentVerifyStatus.text = "Human Typing..."

        val wv = getCurrentWebView() ?: return
        val script = AdBlockEngine.buildHumanizedCommentScript(
            clean,
            profileName,
            adConfig.humanizedComment
        )
        wv.evaluateJavascript(script, null)
        binding.etQuickReply.text.clear()
    }

    private fun updateBgMusicIndicator() {
        val colorRes = if (adConfig.backgroundPlay) R.color.yt_green else R.color.yt_text_secondary
        val c = ContextCompat.getColor(this, colorRes)
        binding.ivBgMusicIcon.setColorFilter(c)
        binding.tvBgMusicLabel.setTextColor(c)
        binding.tvBgMusicLabel.text = if (adConfig.backgroundPlay) "BG Play ON" else "BG Play OFF"
    }

    private fun setupClickListeners() {
        binding.navHome.setOnClickListener {
            getCurrentWebView()?.loadUrl("https://m.youtube.com")
        }
        binding.navShorts.setOnClickListener {
            getCurrentWebView()?.loadUrl("https://m.youtube.com/shorts")
        }
        binding.navSubs.setOnClickListener {
            getCurrentWebView()?.loadUrl("https://m.youtube.com/feed/subscriptions")
        }
        binding.navQuickReply.setOnClickListener {
            binding.quickReplyDock.visibility =
                if (binding.quickReplyDock.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        binding.navBgMusic.setOnClickListener {
            adConfig = adConfig.copy(backgroundPlay = !adConfig.backgroundPlay)
            prefs.saveAdBlockConfig(adConfig)
            profileWebViews.forEach { it?.keepAudioAliveInBackground = adConfig.backgroundPlay }
            updateBgMusicIndicator()
            if (adConfig.backgroundPlay) {
                BackgroundAudioService.start(this, currentVideoTitle)
                Toast.makeText(this, "Screen-Off Background Music ON!", Toast.LENGTH_SHORT).show()
            } else {
                BackgroundAudioService.stop(this)
                Toast.makeText(this, "Background Music OFF", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnSendQuickReply.setOnClickListener {
            sendSmartHumanizedComment(binding.etQuickReply.text.toString())
        }
        binding.etQuickReply.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendSmartHumanizedComment(binding.etQuickReply.text.toString())
                true
            } else false
        }
        binding.btnPip.setOnClickListener { enterPipModeSafely() }
        binding.btnDownloadSettings.setOnClickListener { showDownloadSettingsDialog() }
        binding.btnAdBlock.setOnClickListener { showAdBlockSettingsDialog() }
        binding.btnAlerts.setOnClickListener { showAlertsSettingsDialog() }
    }

    private fun showDownloadSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_download_settings, null)
        val rg = view.findViewById<RadioGroup>(R.id.rgQuality)
        val rb1080 = view.findViewById<RadioButton>(R.id.rb1080p)
        val rb720 = view.findViewById<RadioButton>(R.id.rb720p)
        val rb480 = view.findViewById<RadioButton>(R.id.rb480p)
        val rbAudio = view.findViewById<RadioButton>(R.id.rbAudio)
        val btnNow = view.findViewById<Button>(R.id.btnDownloadNow)

        when (prefs.downloadQuality) {
            "1080p" -> rb1080.isChecked = true
            "480p" -> rb480.isChecked = true
            "audio" -> rbAudio.isChecked = true
            else -> rb720.isChecked = true
        }

        fun saveQualityChoice() {
            prefs.downloadQuality = when (rg.checkedRadioButtonId) {
                R.id.rb1080p -> "1080p"
                R.id.rb480p -> "480p"
                R.id.rbAudio -> "audio"
                else -> "720p"
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Save Quality") { _, _ ->
                saveQualityChoice()
                Toast.makeText(this, "Download quality set: ${prefs.downloadQuality}", Toast.LENGTH_SHORT).show()
                getCurrentWebView()?.reload()
            }
            .setNegativeButton("Close", null)
            .create()

        btnNow.setOnClickListener {
            saveQualityChoice()
            dialog.dismiss()
            getCurrentWebView()?.evaluateJavascript("if(window.__ytProTriggerDownload) window.__ytProTriggerDownload();", null)
        }
        dialog.show()
    }

    private fun showAdBlockSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_adblock_settings, null)
        val sw1 = view.findViewById<SwitchMaterial>(R.id.swMethod1Network)
        val sw2 = view.findViewById<SwitchMaterial>(R.id.swMethod2Css)
        val sw3 = view.findViewById<SwitchMaterial>(R.id.swMethod3AutoSkip)
        val sw4 = view.findViewById<SwitchMaterial>(R.id.swMethod4JsonPatch)
        val sw5 = view.findViewById<SwitchMaterial>(R.id.swMethod5PopupKiller)
        val swBg = view.findViewById<SwitchMaterial>(R.id.swBackgroundPlay)
        val swPip = view.findViewById<SwitchMaterial>(R.id.swAutoPip)
        val swHum = view.findViewById<SwitchMaterial>(R.id.swHumanizedComment)
        val swVer = view.findViewById<SwitchMaterial>(R.id.swVerifyPublicTick)

        sw1.isChecked = adConfig.method1Network
        sw2.isChecked = adConfig.method2Css
        sw3.isChecked = adConfig.method3AutoSkip
        sw4.isChecked = adConfig.method4JsonPatch
        sw5.isChecked = adConfig.method5PopupKiller
        swBg.isChecked = adConfig.backgroundPlay
        swPip.isChecked = adConfig.autoPip
        swHum.isChecked = adConfig.humanizedComment
        swVer.isChecked = adConfig.verifyPublicTick

        AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Apply & Reload") { _, _ ->
                adConfig = AdBlockConfig(
                    method1Network = sw1.isChecked,
                    method2Css = sw2.isChecked,
                    method3AutoSkip = sw3.isChecked,
                    method4JsonPatch = sw4.isChecked,
                    method5PopupKiller = sw5.isChecked,
                    backgroundPlay = swBg.isChecked,
                    autoPip = swPip.isChecked,
                    humanizedComment = swHum.isChecked,
                    verifyPublicTick = swVer.isChecked
                )
                prefs.saveAdBlockConfig(adConfig)
                profileWebViews.forEach { it?.keepAudioAliveInBackground = adConfig.backgroundPlay }
                updateBgMusicIndicator()
                getCurrentWebView()?.reload()
                Toast.makeText(this, "Premium settings updated!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAlertsSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_alerts_settings, null)
        val swMonitor = view.findViewById<SwitchMaterial>(R.id.swMonitorEnabled)
        val swBeep = view.findViewById<SwitchMaterial>(R.id.swBeepSound)
        val swVoice = view.findViewById<SwitchMaterial>(R.id.swVoiceAnnounce)
        val tvDev = view.findViewById<TextView>(R.id.tvActiveProfileDevice)
        val etProxy = view.findViewById<EditText>(R.id.etProfileProxy)
        val etAdd = view.findViewById<EditText>(R.id.etAddChannel)
        val btnAdd = view.findViewById<Button>(R.id.btnAddTrackedChannel)
        val btnTest = view.findViewById<Button>(R.id.btnTestBeep)
        val tvList = view.findViewById<TextView>(R.id.tvTrackedList)

        val activeIdx = prefs.activeProfileIndex
        val activeName = prefs.getProfileName(activeIdx)
        val activeDev = prefs.getDeviceForProfile(activeIdx)

        swMonitor.isChecked = prefs.monitorEnabled
        swBeep.isChecked = prefs.beepSoundEnabled
        swVoice.isChecked = prefs.voiceAnnounceEnabled
        tvDev.text = "Profile $activeName | Virtual Device: ${activeDev.label}"
        etProxy.setText(prefs.getProfileProxy(activeIdx))

        fun refreshTrackedText() {
            val list = prefs.getTrackedChannels()
            tvList.text = if (list.isEmpty()) {
                "No manual channels added yet.\n(In-app Subscriptions Blue-Dot, Live & Reply scanner is ACTIVE automatically)"
            } else {
                list.joinToString("\n") { "• ${it.name} (${it.channelId})" }
            }
        }
        refreshTrackedText()

        btnAdd.setOnClickListener {
            val parts = etAdd.text.toString().split("|")
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                prefs.addTrackedChannel(parts[0], parts[1])
                etAdd.text.clear()
                refreshTrackedText()
                Toast.makeText(this, "Channel added to Live/Video monitor!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Format use karein: Name|UCxxxxxxxx", Toast.LENGTH_LONG).show()
            }
        }

        btnTest.setOnClickListener {
            NotificationHelper.notifyNewVideo(this, "Demo Channel", "Test Beep Sound Working!", "https://m.youtube.com")
            NotificationHelper.notifyCommentReply(this, "Demo Creator", activeName, "Test reply notification!")
            NotificationHelper.notifyCommentPublishedStatus(this, activeName, true, "Test comment verified public!")
        }

        AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Save") { _, _ ->
                prefs.monitorEnabled = swMonitor.isChecked
                prefs.beepSoundEnabled = swBeep.isChecked
                prefs.voiceAnnounceEnabled = swVoice.isChecked
                prefs.setProfileProxy(activeIdx, etProxy.text.toString())
                applyProxyForProfile(activeIdx)
                refreshProfileBarUI()
                if (prefs.monitorEnabled) {
                    YouTubeMonitorService.start(this)
                } else {
                    YouTubeMonitorService.stop(this)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) {
                    getCurrentWebView()?.webChromeClient?.onHideCustomView()
                    return
                }
                val wv = getCurrentWebView()
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    // --- YTBridgeListener Callbacks ---
    override fun onAdBlocked(method: String) {
        val count = adsBlockedCount.incrementAndGet()
        runOnUiThread {
            binding.tvAdBlockedCount.text = "Ads: $count"
        }
    }

    override fun onChannelLive(channelName: String, profileName: String) {
        NotificationHelper.notifyChannelLive(this, channelName, profileName)
    }

    override fun onChannelBlueDot(channelName: String, profileName: String) {
        NotificationHelper.notifyChannelOnlineBlueDot(this, channelName, profileName)
    }

    override fun onCommentReply(channelName: String, profileName: String, preview: String) {
        NotificationHelper.notifyCommentReply(this, channelName, profileName, preview)
    }

    override fun onQuickReplyStatus(success: Boolean, message: String) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCommentPostedForVerification(videoId: String, commentText: String, profileName: String) {
        if (!adConfig.verifyPublicTick) return
        lifecycleScope.launch {
            runOnUiThread {
                binding.tvCommentVerifyStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.yt_amber))
                binding.tvCommentVerifyStatus.text = "Checking Public..."
            }
            delay(8500L)
            val isPublic = CommentVisibilityVerifier.isCommentPubliclyVisible(videoId, commentText)
            runOnUiThread {
                if (isPublic) {
                    binding.tvCommentVerifyStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.yt_green))
                    binding.tvCommentVerifyStatus.text = "✓ Publicly Visible"
                } else {
                    binding.tvCommentVerifyStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.yt_amber))
                    binding.tvCommentVerifyStatus.text = "⏳ Held / Not Public"
                }
                val badgeJs = AdBlockEngine.buildCommentBadgeScript(commentText, isPublic)
                getCurrentWebView()?.evaluateJavascript(badgeJs, null)
                NotificationHelper.notifyCommentPublishedStatus(this@MainActivity, profileName, isPublic, commentText)
            }
        }
    }

    override fun onRequestVideoDownload(videoId: String, videoTitle: String, directStreamUrl: String) {
        runOnUiThread {
            Toast.makeText(this, "Preparing ${prefs.downloadQuality} MP4 download...", Toast.LENGTH_SHORT).show()
        }
        lifecycleScope.launch {
            val res = VideoDownloadManager.downloadVideoToLocalStorage(
                this@MainActivity,
                videoId,
                videoTitle,
                prefs.downloadQuality,
                directStreamUrl
            )
            runOnUiThread {
                Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onVideoPlaybackState(isPlaying: Boolean, title: String) {
        isVideoCurrentlyPlaying = isPlaying
        if (title.isNotBlank()) currentVideoTitle = title
        if (isPlaying && adConfig.backgroundPlay) {
            BackgroundAudioService.start(this, currentVideoTitle)
        }
    }
}
