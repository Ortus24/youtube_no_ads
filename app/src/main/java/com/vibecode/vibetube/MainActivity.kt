package com.vibecode.vibetube

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.util.Rational
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vibecode.vibetube.adblock.AdBlocker
import com.vibecode.vibetube.adblock.VibeScripts
import com.vibecode.vibetube.data.AppPreferences
import com.vibecode.vibetube.databinding.ActivityMainBinding
import com.vibecode.vibetube.databinding.BottomSheetSettingsBinding
import com.vibecode.vibetube.databinding.BottomSheetSleepTimerBinding
import com.vibecode.vibetube.livechat.ChatImageCache
import com.vibecode.vibetube.livechat.LiveChatAdapter
import com.vibecode.vibetube.livechat.LiveChatClient
import com.vibecode.vibetube.livechat.LiveChatMessage
import com.vibecode.vibetube.service.MediaPlaybackService
import com.vibecode.vibetube.ui.VibeWebView
import org.json.JSONObject
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPreferences

    private val uiHandler = Handler(Looper.getMainLooper())
    private var mainScriptHandler: ScriptHandler? = null
    private var behindScriptHandler: ScriptHandler? = null

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var isMinimized: Boolean = false
    private var isMiniDismissed: Boolean = false
    private var behindLoaded: Boolean = false
    private var isLiveChatOpen: Boolean = false
    private var isLiveChatYieldedForOverlay: Boolean = false
    private var isLiveChatStylePanelOpen: Boolean = false
    private var snapshotStyle: String = AppPreferences.STYLE_OVERLAY
    private var snapshotWidthPct: Int = 30
    private var snapshotHeightPct: Int = 64
    private var snapshotOpacityPct: Int = 45
    private var snapshotDockLeft: Boolean = false
    private var snapshotFontSize: Int = 1
    private var snapshotHideInput: Boolean = false
    private var liveChatVideoId: String = ""
    private val knownLiveVideoIds = HashSet<String>()
    private var lastLayoutW: Int = 0
    private var lastLayoutH: Int = 0
    private var liveChatAutoScroll: Boolean = true
    private var liveChatUserDragging: Boolean = false
    private val liveChatQueue = ArrayDeque<LiveChatMessage>()
    private var liveChatDripRunning: Boolean = false
    private lateinit var liveChatAdapter: LiveChatAdapter
    private lateinit var liveChatClient: LiveChatClient
    private var currentMiniScale: Float = 0.533f
    private var normalRootW: Int = 0
    private var normalRootH: Int = 0

    // Native 60-90fps interactive swipe-down-to-miniplayer drag state
    private var canDragVideo: Boolean = false
    private var isDraggingToMini: Boolean = false
    private var dragStartRawX: Float = 0f
    private var dragStartRawY: Float = 0f
    private var dragProgress: Float = 0f

    @Volatile private var isOnWatchRoute: Boolean = false
    @Volatile private var isOnShortsRoute: Boolean = false
    @Volatile private var hasActiveVideo: Boolean = false
    @Volatile private var isVideoPlaying: Boolean = false
    @Volatile private var isEngagementPanelOpen: Boolean = false
    @Volatile private var isEngagementPanelFullscreen: Boolean = false
    @Volatile private var isWebOverlayOpen: Boolean = false
    @Volatile private var currentVideoId: String = ""
    @Volatile private var currentVideoTitle: String = "VibeTube"
    @Volatile private var currentChannelName: String = "YouTube"
    @Volatile private var currentPositionMs: Long = 0L
    @Volatile private var currentDurationMs: Long = 0L
    @Volatile private var lastServiceSyncAt: Long = 0L

    private enum class SleepTimerMode { OFF, END_OF_VIDEO, COUNTDOWN }

    private var sleepTimerMode: SleepTimerMode = SleepTimerMode.OFF
    private var sleepTimerPresetMinutes: Int = 0
    private var sleepTimerEndElapsedMs: Long = 0L
    private var activeSettingsBadge: TextView? = null
    private var activeSleepStatusView: TextView? = null

    private val sleepTimerTicker = object : Runnable {
        override fun run() {
            if (sleepTimerMode != SleepTimerMode.COUNTDOWN) return
            val remainingMs = sleepTimerEndElapsedMs - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) {
                executeSleepShutdown()
            } else {
                syncSleepTimerUi()
                uiHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val hideOverlayFallback = Runnable { hideVideoLoadOverlay() }
    private val hideBehindOverlayFallback = Runnable { hideBehindLoadOverlay() }
    private var videoPulseAnim: ObjectAnimator? = null
    private var behindPulseAnim: ObjectAnimator? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }

    private val mediaControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.getStringExtra(MediaPlaybackService.EXTRA_CONTROL_ACTION) ?: return
            val seekPosMs = intent.getLongExtra(MediaPlaybackService.EXTRA_SEEK_POS_MS, -1L)
            handleMediaControlAction(action, seekPosMs)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, true)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        prefs = AppPreferences(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestNotificationPermissionIfNeeded()
        setupSwipeRefresh()
        setupMainWebView()
        setupBehindWebView()
        setupLiveChatControls()
        installDocumentStartScripts()
        setupMiniplayerControls()
        setupPipLayoutWatcher()
        setupBackNavigation()
        registerMediaControlReceiver()

        val initialUrl = extractYoutubeUrl(intent) ?: YOUTUBE_HOME_URL
        binding.webView.loadUrl(initialUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val incomingUrl = extractYoutubeUrl(intent) ?: return
        val incomingVid = extractVideoId(incomingUrl)
        val activeVid = currentVideoId.ifBlank { extractVideoId(binding.webView.url) ?: "" }
        if (isMinimized && !isMiniDismissed && !incomingVid.isNullOrBlank() && incomingVid == activeVid) {
            expandFromMiniplayer()
            return
        }
        if (isMinimized || isMiniDismissed) {
            restoreMainCardFullScreen(forWatch = incomingUrl.contains("/watch"))
        }
        if (!incomingVid.isNullOrBlank()) currentVideoId = incomingVid
        showVideoLoadOverlay()
        navigateMainWebViewFast(incomingUrl)
    }

    private fun extractVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: ""
            val path = uri.path ?: ""
            when {
                host.contains("youtu.be") -> uri.lastPathSegment?.takeIf { it.isNotBlank() }
                path.startsWith("/watch") -> uri.getQueryParameter("v")?.takeIf { it.isNotBlank() }
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/').takeIf { it.isNotBlank() }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractYoutubeUrl(intent: Intent?): String? {
        val data: Uri = intent?.data ?: return null
        val host = data.host?.lowercase() ?: return null
        return when {
            host.contains("youtu.be") -> {
                val id = data.lastPathSegment ?: return null
                "https://m.youtube.com/watch?v=$id"
            }
            host.contains("youtube.com") -> {
                data.toString()
                    .replace("://www.youtube.com", "://m.youtube.com")
                    .replace("://youtube.com", "://m.youtube.com")
            }
            else -> null
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupSwipeRefresh() {
        binding.swipeRefresh.setColorSchemeColors(Color.parseColor("#FF0033"))
        binding.swipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor("#18181B"))
        binding.swipeRefresh.setOnRefreshListener { binding.webView.reload() }

        binding.behindSwipeRefresh.setColorSchemeColors(Color.parseColor("#FF0033"))
        binding.behindSwipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor("#18181B"))
        binding.behindSwipeRefresh.setOnRefreshListener { binding.behindWebView.reload() }
    }

    private val mobileUserAgent: String by lazy { buildDeviceUserAgent() }
    private val adaptiveSmoothMaxHeight: Int by lazy {
        val dm = resources.displayMetrics
        val shortSide = minOf(dm.widthPixels, dm.heightPixels)
        if (shortSide > 820) 1080 else 720
    }

    private fun buildDeviceUserAgent(): String {
        return try {
            val raw = WebSettings.getDefaultUserAgent(this)
            // Remove WebView "; wv" token and "Version/x.y" so Google sign-in & m.youtube.com
            // treat this device as standard Chrome Mobile with its own real Android version & model.
            raw.replace("; wv)", ")")
                .replace(Regex("Version/\\d+\\.\\d+\\s+"), "")
                .trim()
        } catch (_: Exception) {
            "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: VibeWebView) {
        wv.setBackgroundColor(Color.BLACK)
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        wv.keepAliveInBackground = prefs.backgroundPlayEnabled

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = mobileUserAgent
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        wv.addJavascriptInterface(VibeJsBridge(), "VibeBridge")
    }

    private fun setupMainWebView() {
        val wv = binding.webView
        configureWebView(wv)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (prefs.adBlockEnabled && AdBlocker.isAdRequest(request?.url)) {
                    prefs.incrementBlockedAds(1)
                    return AdBlocker.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host?.lowercase() ?: return false
                if (host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
                    host.endsWith("google.com") || host.endsWith("googleapis.com") || host.endsWith("gstatic.com")
                ) {
                    return false
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val onWatch = url != null && url.contains("/watch")
                val onShorts = url != null && url.contains("/shorts")
                isOnShortsRoute = onShorts
                if (onShorts) {
                    isOnWatchRoute = false
                    binding.swipeRefresh.isEnabled = false
                    if (!isMinimized && !isInPictureInPictureMode) applyWatchHeaderShift(false)
                } else if (onWatch) {
                    isOnWatchRoute = true
                    if (!isMinimized && !isInPictureInPictureMode) applyWatchHeaderShift(true)
                } else {
                    isOnWatchRoute = false
                    if (!isMinimized && !isInPictureInPictureMode) applyWatchHeaderShift(false)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.swipeRefresh.isRefreshing = false
                binding.progressBar.visibility = View.GONE
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view?.evaluateJavascript(
                        VibeScripts.buildDocumentStartScript(
                            prefs,
                            isBehindBrowse = false,
                            maxSmoothHeight = adaptiveSmoothMaxHeight
                        ),
                        null
                    )
                }
                syncSleepTimerUi()
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99 && !isInPictureInPictureMode && !isMinimized) {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.progress = newProgress
                } else {
                    binding.progressBar.visibility = View.GONE
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customFullscreenView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customFullscreenView = view
                customViewCallback = callback
                binding.fullscreenContainer.visibility = View.VISIBLE
                applyWatchHeaderShift(false)
                binding.fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                hideSystemBars()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                binding.rootContainer.post {
                    applyLiveChatLayout()
                    updateFullscreenChatToggleVisibility()
                }
            }

            override fun onHideCustomView() {
                exitCustomFullscreen()
            }
        }

        wv.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            binding.swipeRefresh.isEnabled =
                scrollY == 0 && !isOnWatchRoute && !isOnShortsRoute && !isMinimized && !isInPictureInPictureMode
        }
    }

    private fun setupBehindWebView() {
        val wv = binding.behindWebView
        configureWebView(wv)
        wv.keepAliveInBackground = false // Browse-only feed never plays audio -> let Chromium sleep in background!
        wv.onPause() // Stay completely dormant until user minimizes a video!

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (prefs.adBlockEnabled && AdBlocker.isAdRequest(request?.url)) {
                    prefs.incrementBlockedAds(1)
                    return AdBlocker.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val urlStr = uri.toString()
                if (urlStr.contains("/watch?v=") || urlStr.contains("/shorts")) {
                    runOnUiThread { openVideoFromBehind(urlStr) }
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.behindSwipeRefresh.isRefreshing = false
                hideBehindLoadOverlay()
                // Pause dormant behind feed when not visible so it uses 0% CPU on T606
                if (!isMinimized && !isMiniDismissed && !isDraggingToMini) {
                    binding.behindWebView.onPause()
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 75 && binding.behindLoadOverlay.visibility == View.VISIBLE) {
                    hideBehindLoadOverlay()
                }
            }
        }

        wv.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            binding.behindSwipeRefresh.isEnabled = scrollY == 0 && (isMinimized || isMiniDismissed)
        }
    }

    private fun installDocumentStartScripts() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            mainScriptHandler?.remove()
            mainScriptHandler = null
            behindScriptHandler?.remove()
            behindScriptHandler = null

            val allowedOrigins = setOf(
                "https://m.youtube.com",
                "https://www.youtube.com",
                "https://youtube.com"
            )
            mainScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                binding.webView,
                VibeScripts.buildDocumentStartScript(
                    prefs,
                    isBehindBrowse = false,
                    maxSmoothHeight = adaptiveSmoothMaxHeight
                ),
                allowedOrigins
            )
            behindScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                binding.behindWebView,
                VibeScripts.buildDocumentStartScript(
                    prefs,
                    isBehindBrowse = true,
                    maxSmoothHeight = adaptiveSmoothMaxHeight
                ),
                allowedOrigins
            )
        }
    }

    // =========================================================================
    // SMOOTH SKELETON LOADING OVERLAYS (GPU alpha pulse — zero lag on T606!)
    // =========================================================================

    private fun startPulse(target: View, existing: ObjectAnimator?): ObjectAnimator {
        existing?.cancel()
        return ObjectAnimator.ofFloat(target, View.ALPHA, 1f, 0.45f).apply {
            duration = 680L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun showVideoLoadOverlay() {
        uiHandler.removeCallbacks(hideOverlayFallback)
        val w = if (normalRootW > 0) normalRootW else binding.rootContainer.width
        if (w > 0) {
            val lp = binding.skeletonVideoBox.layoutParams
            val targetH = (w * 9) / 16
            if (lp.height != targetH) {
                lp.height = targetH
                binding.skeletonVideoBox.layoutParams = lp
            }
        }
        binding.videoLoadOverlay.animate().cancel()
        binding.videoLoadOverlay.alpha = 1f
        binding.videoLoadOverlay.visibility = View.VISIBLE
        videoPulseAnim = startPulse(binding.videoSkeletonContent, videoPulseAnim)
        uiHandler.postDelayed(hideOverlayFallback, 900L)
    }

    private fun hideVideoLoadOverlay() {
        uiHandler.removeCallbacks(hideOverlayFallback)
        if (binding.videoLoadOverlay.visibility != View.VISIBLE) return
        binding.videoLoadOverlay.animate()
            .alpha(0f)
            .setDuration(190L)
            .withEndAction {
                videoPulseAnim?.cancel()
                videoPulseAnim = null
                binding.videoSkeletonContent.alpha = 1f
                binding.videoLoadOverlay.visibility = View.GONE
            }
            .start()
    }

    private fun showBehindLoadOverlay() {
        uiHandler.removeCallbacks(hideBehindOverlayFallback)
        binding.behindLoadOverlay.animate().cancel()
        binding.behindLoadOverlay.alpha = 1f
        binding.behindLoadOverlay.visibility = View.VISIBLE
        behindPulseAnim = startPulse(binding.behindSkeletonContent, behindPulseAnim)
        uiHandler.postDelayed(hideBehindOverlayFallback, 1300L)
    }

    private fun hideBehindLoadOverlay() {
        uiHandler.removeCallbacks(hideBehindOverlayFallback)
        if (binding.behindLoadOverlay.visibility != View.VISIBLE) return
        binding.behindLoadOverlay.animate()
            .alpha(0f)
            .setDuration(180L)
            .withEndAction {
                behindPulseAnim?.cancel()
                behindPulseAnim = null
                binding.behindSkeletonContent.alpha = 1f
                binding.behindLoadOverlay.visibility = View.GONE
            }
            .start()
    }

    private fun prewarmBehindFeedIfNeeded() {
        if (behindLoaded || isFinishing || isDestroyed) return
        behindLoaded = true
        binding.behindWebView.onResume()
        binding.behindWebView.loadUrl(YOUTUBE_HOME_URL)
    }

    // =========================================================================
    // NATIVE ZERO-WEBVIEW LIVE CHAT (90fps RecyclerView + InnerTube JSON API!)
    // Opens in ~100–300ms, saves ~100MB RAM, zero video stutter on low-end chips.
    // =========================================================================

    private val liveChatDripRunnable = object : Runnable {
        override fun run() {
            if (!isLiveChatOpen || isLiveChatYieldedForOverlay || liveChatQueue.isEmpty()) {
                liveChatDripRunning = false
                return
            }

            // Emit 1 message per tick (or 2 if burst > 40) so chat flows like a continuous 60-90fps river!
            val burstSize = if (liveChatQueue.size > 40) 2 else 1
            val stepBatch = ArrayList<LiveChatMessage>(burstSize)
            repeat(burstSize) {
                if (liveChatQueue.isNotEmpty()) stepBatch.add(liveChatQueue.removeFirst())
            }
            if (stepBatch.isNotEmpty()) {
                liveChatAdapter.appendMessages(stepBatch)
                if (liveChatAutoScroll && !liveChatUserDragging) {
                    smoothScrollLiveChatToBottom()
                } else {
                    binding.btnLiveChatJump.visibility = View.VISIBLE
                }
            }

            if (liveChatQueue.isNotEmpty()) {
                // Spread remaining queued messages evenly across ~1.4s poll window -> zero freezes, zero teleports!
                val intervalMs = (1450L / liveChatQueue.size.coerceAtLeast(1)).coerceIn(85L, 260L)
                uiHandler.postDelayed(this, intervalMs)
            } else {
                liveChatDripRunning = false
            }
        }
    }

    private fun startLiveChatDripIfNeeded() {
        if (liveChatDripRunning || liveChatQueue.isEmpty() || !isLiveChatOpen || isLiveChatYieldedForOverlay) return
        liveChatDripRunning = true
        uiHandler.post(liveChatDripRunnable)
    }

    private val restoreLiveChatAfterOverlayRunnable = Runnable {
        if (isLiveChatOpen && isLiveChatYieldedForOverlay && !isWebOverlayOpen &&
            !isMinimized && !isInPictureInPictureMode
        ) {
            isLiveChatYieldedForOverlay = false
            // Drain any older queued backlog accumulated while user was in Video Settings
            // so Live Chat returns immediately up-to-date with zero stutter!
            if (liveChatQueue.size > 6) {
                val drainCount = liveChatQueue.size - 5
                val backlog = ArrayList<LiveChatMessage>(drainCount)
                repeat(drainCount) {
                    if (liveChatQueue.isNotEmpty()) backlog.add(liveChatQueue.removeFirst())
                }
                if (backlog.isNotEmpty()) {
                    liveChatAdapter.appendMessages(backlog)
                    if (liveChatAutoScroll && !liveChatUserDragging) {
                        val count = liveChatAdapter.itemCount
                        if (count > 0) binding.rvLiveChat.scrollToPosition(count - 1)
                    } else {
                        binding.btnLiveChatJump.visibility = View.VISIBLE
                    }
                }
            }
            applyLiveChatLayout()
            binding.liveChatPanel.animate().cancel()
            binding.liveChatPanel.alpha = 0f
            binding.liveChatPanel.visibility = View.VISIBLE
            binding.liveChatPanel.animate().alpha(1f).setDuration(130L).start()
            startLiveChatDripIfNeeded()
        }
    }

    private fun handleWebOverlayState(open: Boolean) {
        isWebOverlayOpen = open
        if (open) {
            canDragVideo = false
            uiHandler.removeCallbacks(restoreLiveChatAfterOverlayRunnable)
            if (isLiveChatOpen && !isLiveChatYieldedForOverlay) {
                isLiveChatYieldedForOverlay = true
                hideLiveChatStylePanel()
                hideSoftKeyboard()
                stopLiveChatDrip(clearQueue = false)
                resetVideoSplitMargins()
                binding.liveChatPanel.animate().cancel()
                binding.liveChatPanel.visibility = View.GONE
                binding.landscapeChatControls.visibility = View.GONE
            }
        } else {
            if (isLiveChatOpen && isLiveChatYieldedForOverlay) {
                // Short 280ms grace period avoids flicker when switching Settings -> Quality -> Advanced sheets!
                uiHandler.removeCallbacks(restoreLiveChatAfterOverlayRunnable)
                uiHandler.postDelayed(restoreLiveChatAfterOverlayRunnable, 280L)
            }
        }
    }

    private fun stopLiveChatDrip(clearQueue: Boolean) {
        liveChatDripRunning = false
        uiHandler.removeCallbacks(liveChatDripRunnable)
        if (clearQueue) liveChatQueue.clear()
    }

    private fun smoothScrollLiveChatToBottom() {
        val count = liveChatAdapter.itemCount
        if (count <= 0) return
        val lm = binding.rvLiveChat.layoutManager as? LinearLayoutManager ?: return
        val lastVisible = lm.findLastVisibleItemPosition()
        // If far behind (e.g. jump button), snap directly; if 1-4 rows away, glide smoothly in ~105ms!
        if (lastVisible < count - 5) {
            binding.rvLiveChat.scrollToPosition(count - 1)
        } else {
            val scroller = object : LinearSmoothScroller(this) {
                override fun getVerticalSnapPreference(): Int = SNAP_TO_END
                override fun calculateTimeForScrolling(dx: Int): Int = 105
            }
            scroller.targetPosition = count - 1
            lm.startSmoothScroll(scroller)
        }
    }

    private fun setupLiveChatControls() {
        liveChatAdapter = LiveChatAdapter()
        val lm = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.rvLiveChat.layoutManager = lm
        binding.rvLiveChat.adapter = liveChatAdapter
        binding.rvLiveChat.itemAnimator = null // Zero animation overhead on busy 40K-viewer streams
        binding.rvLiveChat.setHasFixedSize(true)
        binding.rvLiveChat.setItemViewCacheSize(20)

        binding.rvLiveChat.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        liveChatUserDragging = true
                    }
                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (liveChatUserDragging) {
                            liveChatUserDragging = false
                            val atBottom = !rv.canScrollVertically(1)
                            liveChatAutoScroll = atBottom
                            if (atBottom) binding.btnLiveChatJump.visibility = View.GONE
                            else binding.btnLiveChatJump.visibility = View.VISIBLE
                        }
                    }
                }
            }
        })

        binding.btnLiveChatJump.setOnClickListener {
            liveChatAutoScroll = true
            liveChatUserDragging = false
            binding.btnLiveChatJump.visibility = View.GONE
            val count = liveChatAdapter.itemCount
            if (count > 0) binding.rvLiveChat.scrollToPosition(count - 1)
        }

        binding.btnLiveChatClose.setOnClickListener {
            closeLiveChat(unload = false)
        }

        binding.btnLandscapeChatClose.setOnClickListener {
            closeLiveChat(unload = false)
        }

        binding.btnLiveChatStyle.setOnClickListener {
            if (isLiveChatStylePanelOpen) hideLiveChatStylePanel() else showLiveChatStylePanel()
        }

        binding.btnLandscapeChatStyle.setOnClickListener {
            if (isLiveChatStylePanelOpen) hideLiveChatStylePanel() else showLiveChatStylePanel()
        }

        setupLandscapeLiveChatStyleControls()

        fun toggleLiveChatFeedMode() {
            stopLiveChatDrip(clearQueue = true)
            liveChatAdapter.clear()
            liveChatAutoScroll = true
            liveChatUserDragging = false
            binding.btnLiveChatJump.visibility = View.GONE
            liveChatClient.toggleChatMode()
        }

        binding.btnLiveChatMode.setOnClickListener { toggleLiveChatFeedMode() }
        binding.btnChatModeLandscape.setOnClickListener { toggleLiveChatFeedMode() }

        fun submitChat() {
            val txt = binding.etLiveChatInput.text?.toString()?.trim().orEmpty()
            if (txt.isEmpty()) return
            binding.btnLiveChatSend.isEnabled = false
            liveChatClient.sendMessage(txt)
        }

        binding.btnLiveChatSend.setOnClickListener { submitChat() }
        binding.etLiveChatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitChat()
                true
            } else false
        }

        liveChatClient = LiveChatClient(object : LiveChatClient.Listener {
            override fun onStatusChanged(loading: Boolean, statusText: String?) {
                binding.liveChatSpinner.visibility = if (loading) View.VISIBLE else View.GONE
                if (!statusText.isNullOrBlank() && liveChatAdapter.itemCount == 0) {
                    binding.tvLiveChatStatus.text = statusText
                    binding.tvLiveChatStatus.visibility = View.VISIBLE
                } else {
                    binding.tvLiveChatStatus.visibility = View.GONE
                }
            }

            override fun onModeReady(isLiveMode: Boolean, canToggleMode: Boolean, canSend: Boolean, viewerCountText: String) {
                val modeBtnText = getString(
                    if (isLiveMode) R.string.live_chat_mode_live else R.string.live_chat_mode_top
                )
                binding.btnLiveChatMode.visibility = if (canToggleMode) View.VISIBLE else View.GONE
                binding.btnLiveChatMode.text = modeBtnText
                binding.btnChatModeLandscape.visibility = if (canToggleMode) View.VISIBLE else View.GONE
                binding.btnChatModeLandscape.text = modeBtnText
                val modeLabel = getString(if (isLiveMode) R.string.live_chat_sub_live else R.string.live_chat_sub_top)
                binding.tvLiveChatSubtitle.text = if (viewerCountText.isNotBlank()) {
                    "$modeLabel · $viewerCountText đang xem"
                } else {
                    modeLabel
                }
            }

            override fun onMessagesReceived(newMessages: List<LiveChatMessage>, isInitialBatch: Boolean) {
                binding.tvLiveChatStatus.visibility = View.GONE
                binding.liveChatSpinner.visibility = View.GONE
                if (isInitialBatch) {
                    stopLiveChatDrip(clearQueue = true)
                    for (m in newMessages) ChatImageCache.preloadMessage(m)
                    liveChatAdapter.replaceAll(newMessages)
                    liveChatAutoScroll = true
                    liveChatUserDragging = false
                    binding.btnLiveChatJump.visibility = View.GONE
                    val count = liveChatAdapter.itemCount
                    if (count > 0) binding.rvLiveChat.scrollToPosition(count - 1)
                } else {
                    // Queue messages & preload their avatars/emojis in background BEFORE dripping onto screen!
                    for (m in newMessages) {
                        liveChatQueue.addLast(m)
                    }
                    // Keep queue fresh on ultra-busy 40K+ streams (never fall behind real time)
                    while (liveChatQueue.size > 65) {
                        liveChatQueue.removeFirst()
                    }
                    val preloadCount = minOf(liveChatQueue.size, 14)
                    for (i in 0 until preloadCount) {
                        ChatImageCache.preloadMessage(liveChatQueue[i])
                    }
                    startLiveChatDripIfNeeded()
                }
            }

            override fun onSendResult(success: Boolean, errorMessage: String?) {
                binding.btnLiveChatSend.isEnabled = true
                if (success) {
                    binding.etLiveChatInput.setText("")
                    liveChatAutoScroll = true
                    liveChatUserDragging = false
                    binding.btnLiveChatJump.visibility = View.GONE
                } else if (!errorMessage.isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, errorMessage, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun hideSoftKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(binding.etLiveChatInput.windowToken, 0)
            binding.etLiveChatInput.clearFocus()
        } catch (_: Exception) {}
        if (customFullscreenView != null && !isInPictureInPictureMode) {
            hideSystemBars()
        }
    }

    private fun isLandscapeWatchMode(): Boolean {
        if (isInPictureInPictureMode) return false
        if (customFullscreenView != null) return true
        val rootW = binding.rootContainer.width
        val rootH = binding.rootContainer.height
        val isWide = if (rootW > 0 && rootH > 0) rootW > rootH
            else resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return isOnWatchRoute && !isMinimized && !isMiniDismissed && isWide
    }

    private fun activeLiveVideoId(): String {
        val cur = currentVideoId.ifBlank { extractVideoId(binding.webView.url) ?: "" }
        if (cur.isNotBlank() && knownLiveVideoIds.contains(cur)) return cur
        if (liveChatVideoId.isNotBlank() && (cur.isBlank() || cur == liveChatVideoId)) return liveChatVideoId
        return ""
    }

    private fun updateFullscreenChatToggleVisibility() {
        val show = isLandscapeWatchMode() &&
            !isLiveChatOpen &&
            !isMinimized &&
            !isInPictureInPictureMode &&
            activeLiveVideoId().isNotBlank()
        binding.btnFullscreenChatToggle.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun showLiveChatStylePanel() {
        if (!isLandscapeWatchMode()) return
        snapshotStyle = prefs.landscapeChatStyle
        snapshotWidthPct = prefs.landscapeChatWidthPercent
        snapshotHeightPct = prefs.floatingChatHeightPercent
        snapshotOpacityPct = prefs.landscapeChatOpacityPercent
        snapshotDockLeft = prefs.landscapeChatDockLeft
        snapshotFontSize = prefs.landscapeChatFontSize
        snapshotHideInput = prefs.landscapeChatHideInput
        isLiveChatStylePanelOpen = true
        syncLiveChatStylePanelUi()
        binding.liveChatStyleOverlay.visibility = View.VISIBLE
        binding.btnLiveChatStyle.setColorFilter(Color.parseColor("#FF0033"))
        binding.btnLandscapeChatStyle.setColorFilter(Color.parseColor("#FF0033"))
        binding.liveChatResizePill.alpha = 0.72f
    }

    private fun hideLiveChatStylePanel(revert: Boolean = false) {
        if (revert && isLiveChatStylePanelOpen) {
            prefs.landscapeChatStyle = snapshotStyle
            prefs.landscapeChatWidthPercent = snapshotWidthPct
            prefs.floatingChatHeightPercent = snapshotHeightPct
            prefs.landscapeChatOpacityPercent = snapshotOpacityPct
            prefs.landscapeChatDockLeft = snapshotDockLeft
            prefs.landscapeChatFontSize = snapshotFontSize
            prefs.landscapeChatHideInput = snapshotHideInput
            applyLiveChatLayout()
        }
        isLiveChatStylePanelOpen = false
        binding.liveChatStyleOverlay.visibility = View.GONE
        binding.btnLiveChatStyle.setColorFilter(Color.parseColor("#F4F4F5"))
        binding.btnLandscapeChatStyle.setColorFilter(Color.parseColor("#F4F4F5"))
        binding.liveChatResizePill.alpha = 0.22f
    }

    private fun styleChip(tv: TextView, selected: Boolean) {
        tv.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
        tv.setTextColor(if (selected) Color.BLACK else Color.parseColor("#F4F4F5"))
        tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun syncLiveChatStylePanelUi() {
        val style = prefs.landscapeChatStyle
        styleChip(binding.chipStyleOverlay, style == AppPreferences.STYLE_OVERLAY)
        styleChip(binding.chipStyleFloating, style == AppPreferences.STYLE_FLOATING)
        styleChip(binding.chipStyleSplit, style == AppPreferences.STYLE_SPLIT)

        val widthPct = prefs.landscapeChatWidthPercent
        binding.tvChatRatioVal.text = "$widthPct%"
        if (binding.seekChatWidth.progress != widthPct - 22) {
            binding.seekChatWidth.progress = widthPct - 22
        }

        val heightPct = prefs.floatingChatHeightPercent
        binding.tvChatHeightVal.text = "$heightPct%"
        if (binding.seekChatHeight.progress != heightPct - 30) {
            binding.seekChatHeight.progress = heightPct - 30
        }
        binding.rowChatHeight.visibility =
            if (style == AppPreferences.STYLE_FLOATING) View.VISIBLE else View.GONE

        val opacityPct = prefs.landscapeChatOpacityPercent
        binding.tvChatOpacityVal.text = "$opacityPct%"
        if (binding.seekChatOpacity.progress != opacityPct) {
            binding.seekChatOpacity.progress = opacityPct
        }
        binding.rowChatOpacity.visibility =
            if (style == AppPreferences.STYLE_SPLIT) View.GONE else View.VISIBLE

        val fontLevel = prefs.landscapeChatFontSize
        styleChip(binding.chipFontSmall, fontLevel == 0)
        styleChip(binding.chipFontMedium, fontLevel == 1)
        styleChip(binding.chipFontLarge, fontLevel == 2)

        binding.btnChatDockSide.visibility =
            if (style == AppPreferences.STYLE_FLOATING) View.GONE else View.VISIBLE
        binding.btnChatDockSide.text = getString(
            if (prefs.landscapeChatDockLeft) R.string.live_chat_dock_left else R.string.live_chat_dock_right
        )
        binding.btnChatToggleInput.text = getString(
            if (prefs.landscapeChatHideInput) R.string.live_chat_show_input else R.string.live_chat_hide_input
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupLandscapeLiveChatStyleControls() {
        binding.btnStyleConfirm.setOnClickListener {
            hideLiveChatStylePanel(revert = false)
        }
        binding.btnStyleCancel.setOnClickListener {
            hideLiveChatStylePanel(revert = true)
        }
        binding.liveChatStyleOverlay.setOnClickListener {
            hideLiveChatStylePanel(revert = false)
        }

        binding.chipStyleOverlay.setOnClickListener {
            prefs.landscapeChatStyle = AppPreferences.STYLE_OVERLAY
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }
        binding.chipStyleFloating.setOnClickListener {
            prefs.landscapeChatStyle = AppPreferences.STYLE_FLOATING
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }
        binding.chipStyleSplit.setOnClickListener {
            prefs.landscapeChatStyle = AppPreferences.STYLE_SPLIT
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }

        binding.seekChatWidth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (22 + progress).coerceIn(22, 58)
                binding.tvChatRatioVal.text = "$pct%"
                if (fromUser) {
                    prefs.landscapeChatWidthPercent = pct
                    applyLiveChatLayout()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.seekChatHeight.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (30 + progress).coerceIn(30, 92)
                binding.tvChatHeightVal.text = "$pct%"
                if (fromUser) {
                    prefs.floatingChatHeightPercent = pct
                    applyLiveChatLayout()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.seekChatOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = progress.coerceIn(0, 95)
                binding.tvChatOpacityVal.text = "$pct%"
                if (fromUser) {
                    prefs.landscapeChatOpacityPercent = pct
                    applyLiveChatLayout()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.chipFontSmall.setOnClickListener {
            prefs.landscapeChatFontSize = 0
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }
        binding.chipFontMedium.setOnClickListener {
            prefs.landscapeChatFontSize = 1
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }
        binding.chipFontLarge.setOnClickListener {
            prefs.landscapeChatFontSize = 2
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }

        binding.btnChatDockSide.setOnClickListener {
            prefs.landscapeChatDockLeft = !prefs.landscapeChatDockLeft
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }

        binding.btnChatToggleInput.setOnClickListener {
            prefs.landscapeChatHideInput = !prefs.landscapeChatHideInput
            if (prefs.landscapeChatHideInput) hideSoftKeyboard()
            syncLiveChatStylePanelUi()
            applyLiveChatLayout()
        }

        // 4-Corner Free-Form Drag Resize for Floating Window (Nổi tự do — drag any corner to scale W & H!)
        fun bindFloatingCorner(cornerView: View, isLeft: Boolean, isTop: Boolean) {
            var startRawX = 0f
            var startRawY = 0f
            var startLeft = 0f
            var startTop = 0f
            var startRight = 0f
            var startBottom = 0f

            cornerView.setOnTouchListener { v, ev ->
                if (!isLandscapeWatchMode() || !isLiveChatOpen ||
                    prefs.landscapeChatStyle != AppPreferences.STYLE_FLOATING
                ) return@setOnTouchListener false

                val rootW = binding.rootContainer.width
                val rootH = binding.rootContainer.height
                if (rootW <= 0 || rootH <= 0) return@setOnTouchListener false
                val margin = dp(8).toFloat()
                val minW = ((rootW * 22) / 100).coerceAtLeast(dp(165)).toFloat()
                val maxW = ((rootW * 58) / 100).toFloat()
                val minH = ((rootH * 30) / 100).coerceAtLeast(dp(130)).toFloat()
                val maxH = ((rootH * 92) / 100).toFloat().coerceAtMost(rootH - margin * 2f)

                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = ev.rawX
                        startRawY = ev.rawY
                        startLeft = binding.liveChatPanel.translationX
                        startTop = binding.liveChatPanel.translationY
                        startRight = startLeft + binding.liveChatPanel.width
                        startBottom = startTop + binding.liveChatPanel.height
                        v.alpha = 1f
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - startRawX
                        val dy = ev.rawY - startRawY

                        var newLeft = startLeft
                        var newRight = startRight
                        var newTop = startTop
                        var newBottom = startBottom

                        if (isLeft) {
                            newLeft = (startLeft + dx).coerceIn(
                                maxOf(margin, startRight - maxW),
                                startRight - minW
                            )
                        } else {
                            newRight = (startRight + dx).coerceIn(
                                startLeft + minW,
                                minOf(rootW - margin, startLeft + maxW)
                            )
                        }

                        if (isTop) {
                            newTop = (startTop + dy).coerceIn(
                                maxOf(margin, startBottom - maxH),
                                startBottom - minH
                            )
                        } else {
                            newBottom = (startBottom + dy).coerceIn(
                                startTop + minH,
                                minOf(rootH - margin, startTop + maxH)
                            )
                        }

                        val newW = (newRight - newLeft).toInt().coerceAtLeast(dp(165))
                        val newH = (newBottom - newTop).toInt().coerceAtLeast(dp(130))
                        val lp = binding.liveChatPanel.layoutParams as FrameLayout.LayoutParams
                        if (lp.width != newW || lp.height != newH) {
                            lp.width = newW
                            lp.height = newH
                            binding.liveChatPanel.layoutParams = lp
                        }
                        binding.liveChatPanel.translationX = newLeft
                        binding.liveChatPanel.translationY = newTop
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 0.62f
                        val finalW = binding.liveChatPanel.layoutParams.width.coerceAtLeast(dp(165))
                        val finalH = binding.liveChatPanel.layoutParams.height.coerceAtLeast(dp(130))
                        prefs.landscapeChatWidthPercent = ((finalW * 100f) / rootW).toInt().coerceIn(22, 58)
                        prefs.floatingChatHeightPercent = ((finalH * 100f) / rootH).toInt().coerceIn(30, 92)
                        val spanX = (rootW - finalW - margin * 2f).coerceAtLeast(1f)
                        val spanY = (rootH - finalH - margin * 2f).coerceAtLeast(1f)
                        prefs.floatingChatXPercent = ((binding.liveChatPanel.translationX - margin) / spanX).coerceIn(0f, 1f)
                        prefs.floatingChatYPercent = ((binding.liveChatPanel.translationY - margin) / spanY).coerceIn(0f, 1f)
                        if (isLiveChatStylePanelOpen) syncLiveChatStylePanelUi()
                        true
                    }
                    else -> false
                }
            }
        }

        bindFloatingCorner(binding.liveChatCornerTL, isLeft = true, isTop = true)
        bindFloatingCorner(binding.liveChatCornerTR, isLeft = false, isTop = true)
        bindFloatingCorner(binding.liveChatCornerBR, isLeft = false, isTop = false)
        bindFloatingCorner(binding.liveChatCornerBL, isLeft = true, isTop = false)

        // Tactile edge drag-to-resize handle in Landscape Overlay / Split modes
        var resizeStartRawX = 0f
        var resizeStartPct = 30
        binding.liveChatResizeHandle.setOnTouchListener { _, ev ->
            if (!isLandscapeWatchMode() || !isLiveChatOpen) return@setOnTouchListener false
            val rootW = binding.rootContainer.width.coerceAtLeast(1)
            val handleOnRight = prefs.landscapeChatDockLeft
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartRawX = ev.rawX
                    resizeStartPct = prefs.landscapeChatWidthPercent
                    binding.liveChatResizePill.alpha = 0.85f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - resizeStartRawX
                    val signedDx = if (handleOnRight) dx else -dx
                    val deltaPct = ((signedDx / rootW.toFloat()) * 100f).toInt()
                    val newPct = (resizeStartPct + deltaPct).coerceIn(22, 58)
                    if (newPct != prefs.landscapeChatWidthPercent) {
                        prefs.landscapeChatWidthPercent = newPct
                        if (isLiveChatStylePanelOpen) syncLiveChatStylePanelUi()
                        applyLiveChatLayout()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    binding.liveChatResizePill.alpha = if (isLiveChatStylePanelOpen) 0.72f else 0.22f
                    true
                }
                else -> false
            }
        }

        // Draggable Floating Chat header in Landscape Floating mode (place chat in any corner!)
        var floatDownX = 0f
        var floatDownY = 0f
        var floatStartTx = 0f
        var floatStartTy = 0f
        var floatDragging = false
        val dragSlop = dp(8).toFloat()

        binding.liveChatHeader.setOnTouchListener { _, ev ->
            if (!isLandscapeWatchMode() || !isLiveChatOpen ||
                prefs.landscapeChatStyle != AppPreferences.STYLE_FLOATING
            ) return@setOnTouchListener false

            val rootW = binding.rootContainer.width
            val rootH = binding.rootContainer.height
            if (rootW <= 0 || rootH <= 0) return@setOnTouchListener false

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    floatDownX = ev.rawX
                    floatDownY = ev.rawY
                    floatStartTx = binding.liveChatPanel.translationX
                    floatStartTy = binding.liveChatPanel.translationY
                    floatDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - floatDownX
                    val dy = ev.rawY - floatDownY
                    if (!floatDragging && (abs(dx) > dragSlop || abs(dy) > dragSlop)) {
                        floatDragging = true
                    }
                    if (floatDragging) {
                        val margin = dp(8).toFloat()
                        val maxX = (rootW - binding.liveChatPanel.width - margin).coerceAtLeast(margin)
                        val maxY = (rootH - binding.liveChatPanel.height - margin).coerceAtLeast(margin)
                        binding.liveChatPanel.translationX = (floatStartTx + dx).coerceIn(margin, maxX)
                        binding.liveChatPanel.translationY = (floatStartTy + dy).coerceIn(margin, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (floatDragging) {
                        val margin = dp(8).toFloat()
                        val spanX = (rootW - binding.liveChatPanel.width - margin * 2f).coerceAtLeast(1f)
                        val spanY = (rootH - binding.liveChatPanel.height - margin * 2f).coerceAtLeast(1f)
                        prefs.floatingChatXPercent = ((binding.liveChatPanel.translationX - margin) / spanX).coerceIn(0f, 1f)
                        prefs.floatingChatYPercent = ((binding.liveChatPanel.translationY - margin) / spanY).coerceIn(0f, 1f)
                        applyLiveChatLayout()
                    }
                    floatDragging = false
                    true
                }
                else -> false
            }
        }

        // Fullscreen floating chat open pill (tap to open Live Chat, drag vertically to reposition along right edge!)
        var toggleDownY = 0f
        var toggleStartTy = 0f
        var toggleDragging = false
        binding.btnFullscreenChatToggle.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    toggleDownY = ev.rawY
                    toggleStartTy = v.translationY
                    toggleDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.rawY - toggleDownY
                    if (!toggleDragging && abs(dy) > dragSlop) toggleDragging = true
                    if (toggleDragging) {
                        val halfH = (binding.rootContainer.height * 0.36f).coerceAtLeast(dp(60).toFloat())
                        v.translationY = (toggleStartTy + dy).coerceIn(-halfH, halfH)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!toggleDragging) {
                        val vid = activeLiveVideoId()
                        if (vid.isNotBlank()) openLiveChat(vid)
                    }
                    toggleDragging = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    toggleDragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun resetVideoSplitMargins() {
        val fsLp = binding.fullscreenContainer.layoutParams as FrameLayout.LayoutParams
        if (fsLp.leftMargin != 0 || fsLp.rightMargin != 0) {
            fsLp.leftMargin = 0
            fsLp.rightMargin = 0
            binding.fullscreenContainer.layoutParams = fsLp
        }
        if (!isMinimized && !isDraggingToMini && !isInPictureInPictureMode) {
            val mcLp = binding.mainCard.layoutParams as FrameLayout.LayoutParams
            if (mcLp.leftMargin != 0 || mcLp.rightMargin != 0) {
                mcLp.leftMargin = 0
                mcLp.rightMargin = 0
                binding.mainCard.layoutParams = mcLp
            }
        }
    }

    private fun setFloatingCornerHandlesVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        binding.liveChatCornerTL.visibility = v
        binding.liveChatCornerTR.visibility = v
        binding.liveChatCornerBR.visibility = v
        binding.liveChatCornerBL.visibility = v
    }

    private fun applyLiveChatLayout() {
        if (!isLiveChatOpen || isLiveChatYieldedForOverlay || isInPictureInPictureMode) {
            resetVideoSplitMargins()
            binding.landscapeChatControls.visibility = View.GONE
            setFloatingCornerHandlesVisible(false)
            updateFullscreenChatToggleVisibility()
            return
        }

        val rootW = binding.rootContainer.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val rootH = binding.rootContainer.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (rootW <= 0 || rootH <= 0) return

        val landscape = isLandscapeWatchMode()
        updateFullscreenChatToggleVisibility()

        if (!landscape) {
            // PORTRAIT: Classic AMOLED panel docked cleanly below the 16:9 video player
            resetVideoSplitMargins()
            hideLiveChatStylePanel()
            setFloatingCornerHandlesVisible(false)
            binding.landscapeChatControls.visibility = View.GONE
            binding.liveChatHeader.visibility = View.VISIBLE
            binding.liveChatHeaderRow.visibility = View.VISIBLE
            binding.liveChatFloatingDragPill.visibility = View.GONE
            binding.btnLiveChatStyle.visibility = View.GONE
            binding.liveChatPortraitHandle.visibility = View.VISIBLE
            binding.liveChatResizeHandle.visibility = View.GONE
            binding.liveChatInputBar.visibility = View.VISIBLE
            binding.liveChatInputDivider.visibility = View.VISIBLE
            binding.liveChatHeaderDivider.visibility = View.VISIBLE

            binding.liveChatPanel.clipToOutline = false
            binding.liveChatPanel.background = ColorDrawable(Color.BLACK)
            binding.liveChatHeader.setBackgroundColor(Color.parseColor("#0F0F12"))
            binding.liveChatInputBar.setBackgroundColor(Color.parseColor("#0B0B0E"))
            binding.liveChatHeaderDivider.setBackgroundColor(Color.parseColor("#1F1F24"))
            binding.liveChatInputDivider.setBackgroundColor(Color.parseColor("#1F1F24"))
            binding.liveChatPanel.elevation = 0f
            binding.liveChatPanel.translationX = 0f
            binding.liveChatPanel.translationY = 0f

            liveChatAdapter.setDisplayStyle(overlayShadow = false, fontLevel = 1)

            val videoH = (rootW * 9) / 16
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP
            )
            lp.topMargin = videoH
            binding.liveChatPanel.layoutParams = lp
            return
        }

        // LANDSCAPE / FULLSCREEN: Zero bulky "Trò chuyện trực tiếp" header!
        // Only ultra-compact X + Tune pill flushed against the far-right screen edge!
        val style = prefs.landscapeChatStyle
        val widthPct = prefs.landscapeChatWidthPercent
        val opacityPct = prefs.landscapeChatOpacityPercent
        val dockLeft = prefs.landscapeChatDockLeft
        val hideInput = prefs.landscapeChatHideInput
        val maxPct = if (style == AppPreferences.STYLE_SPLIT) 50 else 58
        val chatW = ((rootW * widthPct) / 100).coerceIn(dp(165), (rootW * maxPct) / 100)

        binding.btnLiveChatStyle.visibility = View.GONE
        binding.liveChatPortraitHandle.visibility = View.GONE
        binding.liveChatHeaderRow.visibility = View.GONE
        binding.liveChatHeaderDivider.visibility = View.GONE

        if (style == AppPreferences.STYLE_FLOATING) {
            // Keep ONLY an ultra-slim transparent drag grip at top of the floating box
            binding.liveChatHeader.visibility = View.VISIBLE
            binding.liveChatFloatingDragPill.visibility = View.VISIBLE
            binding.liveChatHeader.setBackgroundColor(Color.TRANSPARENT)
        } else {
            // Completely remove header bar -> chat starts cleanly from the top edge!
            binding.liveChatHeader.visibility = View.GONE
            binding.liveChatFloatingDragPill.visibility = View.GONE
        }

        // Show ONLY X + Tune controls flushed to the right screen margin (especially when chat is on left!)
        binding.landscapeChatControls.visibility = View.VISIBLE

        val isTranslucent = style != AppPreferences.STYLE_SPLIT
        val bgAlpha = if (isTranslucent) ((opacityPct * 255) / 100).coerceIn(0, 245) else 255
        val inputAlpha = if (isTranslucent) (bgAlpha + 26).coerceIn(44, 245) else 255
        val dividerColor = if (isTranslucent) {
            Color.argb(if (opacityPct < 20) 42 else 72, 255, 255, 255)
        } else {
            Color.parseColor("#1F1F24")
        }

        liveChatAdapter.setDisplayStyle(
            overlayShadow = isTranslucent && opacityPct < 78,
            fontLevel = prefs.landscapeChatFontSize
        )

        binding.liveChatInputBar.setBackgroundColor(Color.argb(inputAlpha, 10, 10, 14))
        binding.liveChatInputDivider.setBackgroundColor(dividerColor)
        binding.liveChatInputBar.visibility = if (hideInput) View.GONE else View.VISIBLE
        binding.liveChatInputDivider.visibility = if (hideInput) View.GONE else View.VISIBLE

        when (style) {
            AppPreferences.STYLE_SPLIT -> {
                setFloatingCornerHandlesVisible(false)
                binding.liveChatPanel.clipToOutline = false
                binding.liveChatPanel.background = ColorDrawable(Color.BLACK)
                binding.liveChatPanel.elevation = dp(4).toFloat()
                binding.liveChatPanel.translationX = 0f
                binding.liveChatPanel.translationY = 0f

                val lp = FrameLayout.LayoutParams(
                    chatW,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    if (dockLeft) Gravity.START else Gravity.END
                )
                binding.liveChatPanel.layoutParams = lp

                // Shrink video area cleanly so chat NEVER overlaps video pixels
                if (customFullscreenView != null) {
                    val fsLp = binding.fullscreenContainer.layoutParams as FrameLayout.LayoutParams
                    fsLp.leftMargin = if (dockLeft) chatW else 0
                    fsLp.rightMargin = if (dockLeft) 0 else chatW
                    binding.fullscreenContainer.layoutParams = fsLp
                } else {
                    val mcLp = binding.mainCard.layoutParams as FrameLayout.LayoutParams
                    mcLp.leftMargin = if (dockLeft) chatW else 0
                    mcLp.rightMargin = if (dockLeft) 0 else chatW
                    binding.mainCard.layoutParams = mcLp
                }

                val hLp = binding.liveChatResizeHandle.layoutParams as FrameLayout.LayoutParams
                hLp.gravity = if (dockLeft) Gravity.END else Gravity.START
                binding.liveChatResizeHandle.layoutParams = hLp
                binding.liveChatResizeHandle.visibility = View.VISIBLE
            }

            AppPreferences.STYLE_FLOATING -> {
                resetVideoSplitMargins()
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.argb(bgAlpha, 10, 10, 14))
                    setStroke(dp(1), Color.argb(if (opacityPct < 20) 64 else 48, 255, 255, 255))
                }
                binding.liveChatPanel.background = bg
                binding.liveChatPanel.clipToOutline = true
                binding.liveChatPanel.elevation = dp(10).toFloat()

                val floatH = ((rootH * prefs.floatingChatHeightPercent) / 100)
                    .coerceIn(dp(130), (rootH - dp(16)).coerceAtLeast(dp(130)))
                val lp = FrameLayout.LayoutParams(chatW, floatH, Gravity.TOP or Gravity.START)
                binding.liveChatPanel.layoutParams = lp

                val margin = dp(8).toFloat()
                val spanX = (rootW - chatW - margin * 2f).coerceAtLeast(0f)
                val spanY = (rootH - floatH - margin * 2f).coerceAtLeast(0f)
                val tx = margin + spanX * prefs.floatingChatXPercent
                val ty = margin + spanY * prefs.floatingChatYPercent
                binding.liveChatPanel.translationX = tx
                binding.liveChatPanel.translationY = ty

                binding.liveChatResizeHandle.visibility = View.GONE
                setFloatingCornerHandlesVisible(true)
            }

            else -> {
                // STYLE_OVERLAY: 100% Fullscreen Video + Translucent frosted side overlay (ZERO video area lost!)
                resetVideoSplitMargins()
                setFloatingCornerHandlesVisible(false)
                binding.liveChatPanel.clipToOutline = false
                binding.liveChatPanel.background = ColorDrawable(Color.argb(bgAlpha, 8, 8, 12))
                binding.liveChatPanel.elevation = dp(6).toFloat()
                binding.liveChatPanel.translationX = 0f
                binding.liveChatPanel.translationY = 0f

                val lp = FrameLayout.LayoutParams(
                    chatW,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    if (dockLeft) Gravity.START else Gravity.END
                )
                binding.liveChatPanel.layoutParams = lp

                val hLp = binding.liveChatResizeHandle.layoutParams as FrameLayout.LayoutParams
                hLp.gravity = if (dockLeft) Gravity.END else Gravity.START
                binding.liveChatResizeHandle.layoutParams = hLp
                binding.liveChatResizeHandle.visibility = View.VISIBLE
            }
        }
    }

    private fun openLiveChat(videoId: String) {
        if (videoId.isBlank() || isMinimized || isInPictureInPictureMode) return

        knownLiveVideoIds.add(videoId)
        uiHandler.removeCallbacks(restoreLiveChatAfterOverlayRunnable)
        val sameStream = isLiveChatOpen && liveChatVideoId == videoId
        isLiveChatOpen = true
        isLiveChatYieldedForOverlay = false
        liveChatVideoId = videoId

        if (!sameStream) {
            liveChatAutoScroll = true
            liveChatUserDragging = false
            stopLiveChatDrip(clearQueue = true)
            binding.btnLiveChatJump.visibility = View.GONE
            liveChatAdapter.clear()
            liveChatClient.start(videoId)
        }

        applyLiveChatLayout()
        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setLiveChatOpen(true);", null)
        binding.liveChatPanel.animate().cancel()
        binding.liveChatPanel.alpha = 0f
        binding.liveChatPanel.visibility = View.VISIBLE
        binding.liveChatPanel.animate().alpha(1f).setDuration(140L).start()
    }

    private fun closeLiveChat(unload: Boolean) {
        uiHandler.removeCallbacks(restoreLiveChatAfterOverlayRunnable)
        if (!isLiveChatOpen && !isLiveChatYieldedForOverlay && !unload) {
            resetVideoSplitMargins()
            updateFullscreenChatToggleVisibility()
            return
        }
        isLiveChatOpen = false
        isLiveChatYieldedForOverlay = false
        liveChatUserDragging = false
        hideLiveChatStylePanel()
        hideSoftKeyboard()
        stopLiveChatDrip(clearQueue = true)
        liveChatClient.stop()
        resetVideoSplitMargins()
        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setLiveChatOpen(false);", null)
        binding.liveChatPanel.animate().cancel()
        binding.liveChatPanel.visibility = View.GONE
        binding.landscapeChatControls.visibility = View.GONE
        binding.liveChatSpinner.visibility = View.GONE
        binding.tvLiveChatStatus.visibility = View.GONE
        binding.btnLiveChatJump.visibility = View.GONE
        if (unload) {
            liveChatVideoId = ""
            liveChatAdapter.clear()
        }
        updateFullscreenChatToggleVisibility()
    }

    // =========================================================================
    // NATIVE 60-90FPS INTERACTIVE SWIPE-DOWN DRAG (Matches official YouTube!)
    // =========================================================================

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isOnWatchRoute && !isMinimized && !isInPictureInPictureMode &&
            customFullscreenView == null && !isEngagementPanelFullscreen &&
            !isWebOverlayOpen && !isLandscapeWatchMode()
        ) {
            val rootW = binding.rootContainer.width
            val rootH = binding.rootContainer.height
            if (rootW > 0 && rootH > 0) {
                val videoH = (rootW * 9) / 16
                val loc = IntArray(2)
                binding.rootContainer.getLocationOnScreen(loc)
                val localY = ev.rawY - loc[1]

                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        // Start tracking only when touch begins inside the 16:9 video (excluding bottom 24dp scrubber)
                        canDragVideo = localY >= dp(4) && localY <= (videoH - dp(24))
                        isDraggingToMini = false
                        dragStartRawX = ev.rawX
                        dragStartRawY = ev.rawY
                        dragProgress = 0f
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (canDragVideo) {
                            val dx = ev.rawX - dragStartRawX
                            val dy = ev.rawY - dragStartRawY
                            if (!isDraggingToMini && dy > dp(18) && dy > abs(dx) * 1.25f) {
                                beginInteractiveMinimizeDrag(videoH)
                                // Cancel ongoing WebView touch so YouTube doesn't interpret drag as tap/scroll
                                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                super.dispatchTouchEvent(cancel)
                                cancel.recycle()
                            }
                            if (isDraggingToMini) {
                                val maxDrag = (rootH * 0.52f).coerceAtLeast(dp(220).toFloat())
                                dragProgress = ((dy - dp(18)) / maxDrag).coerceIn(0f, 1f)
                                updateInteractiveDragFrame(rootW, rootH, videoH, dragProgress, dy)
                                return true
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        canDragVideo = false
                        if (isDraggingToMini) {
                            val dy = ev.rawY - dragStartRawY
                            finishInteractiveMinimizeDrag(rootW, rootH, videoH, shouldMinimize = (dragProgress >= 0.20f || dy > dp(80)))
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun beginInteractiveMinimizeDrag(videoH: Int) {
        isDraggingToMini = true
        closeLiveChat(unload = false)
        binding.swipeRefresh.isEnabled = false
        binding.videoLoadOverlay.visibility = View.GONE

        // Reveal pre-warmed synced Home feed underneath
        if (!behindLoaded) prewarmBehindFeedIfNeeded()
        binding.behindWebView.onResume()
        binding.behindSwipeRefresh.alpha = 0.3f
        binding.behindSwipeRefresh.visibility = View.VISIBLE

        // CRITICAL: Lock swipeRefresh to full screen height BEFORE clipping mainCard to videoH!
        // That way binding.webView NEVER resizes by even 1px -> zero video surface drop, zero pause!
        val rootW = binding.rootContainer.width
        val rootH = binding.rootContainer.height
        val swLp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        swLp.width = rootW
        swLp.height = rootH + dp(48)
        swLp.topMargin = -dp(48)
        binding.swipeRefresh.layoutParams = swLp

        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setMiniMode(true);", null)

        val lp = FrameLayout.LayoutParams(rootW, videoH)
        binding.mainCard.layoutParams = lp
        binding.mainCard.pivotX = 0f
        binding.mainCard.pivotY = 0f
        binding.mainCard.radius = dp(14).toFloat()
        binding.mainCard.cardElevation = dp(14).toFloat()
    }

    private fun updateInteractiveDragFrame(rootW: Int, rootH: Int, videoH: Int, p: Float, rawDy: Float) {
        val miniW = dp(192).toFloat()
        val endScale = (miniW / rootW.toFloat()).coerceIn(0.35f, 0.7f)
        val miniH = videoH * endScale
        val curScale = 1f - p * (1f - endScale)

        val endX = rootW - miniW - dp(10)
        val endY = rootH - miniH - dp(60)
        val curX = endX * p
        val fingerFollowY = (rawDy * 0.65f).coerceIn(0f, endY)
        val curY = fingerFollowY * (1f - p) + endY * p

        binding.mainCard.scaleX = curScale
        binding.mainCard.scaleY = curScale
        binding.mainCard.translationX = curX
        binding.mainCard.translationY = curY
        binding.mainCard.radius = (dp(14).toFloat() / curScale) * (0.4f + 0.6f * p)
        binding.behindSwipeRefresh.alpha = 0.35f + 0.65f * p
    }

    private fun finishInteractiveMinimizeDrag(rootW: Int, rootH: Int, videoH: Int, shouldMinimize: Boolean) {
        isDraggingToMini = false
        val miniW = dp(192)
        val endScale = (miniW.toFloat() / rootW.toFloat()).coerceIn(0.35f, 0.7f)
        currentMiniScale = endScale
        val miniH = videoH * endScale
        val endX = (rootW - miniW - dp(10)).toFloat()
        val endY = rootH - miniH - dp(60)

        if (shouldMinimize) {
            binding.behindSwipeRefresh.animate().alpha(1f).setDuration(180L).start()
            binding.mainCard.animate()
                .scaleX(endScale)
                .scaleY(endScale)
                .translationX(endX)
                .translationY(endY)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    commitMinimizedLayout(endScale, endX, endY)
                }
                .start()
        } else {
            // Spring back to full Watch screen seamlessly
            binding.behindSwipeRefresh.animate().alpha(0f).setDuration(150L).start()
            binding.mainCard.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .translationY(0f)
                .setDuration(170L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    restoreExpandedFromCancelledDrag()
                }
                .start()
        }
    }

    private fun restoreExpandedFromCancelledDrag() {
        isDraggingToMini = false
        val swLp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        swLp.width = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.height = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.topMargin = if (isOnWatchRoute) -dp(48) else 0
        binding.swipeRefresh.layoutParams = swLp

        binding.mainCard.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        binding.mainCard.scaleX = 1f
        binding.mainCard.scaleY = 1f
        binding.mainCard.translationX = 0f
        binding.mainCard.translationY = 0f
        binding.mainCard.radius = 0f
        binding.mainCard.cardElevation = 0f
        syncWebViewDisplayModes()
        binding.behindWebView.onPause()
        hideBehindLoadOverlay()
        binding.behindSwipeRefresh.visibility = View.GONE
    }

    private fun commitMinimizedLayout(scale: Float, targetX: Float, targetY: Float) {
        if (isInPictureInPictureMode || isMiniDismissed) return
        isMinimized = true
        binding.behindSwipeRefresh.alpha = 1f
        binding.behindSwipeRefresh.visibility = View.VISIBLE
        binding.behindWebView.onResume()

        // KEEP mainCard at full videoW x videoH and GPU-scaled!
        // Zero WebView resize -> video keeps playing seamlessly with 100% crisp picture!
        binding.mainCard.pivotX = 0f
        binding.mainCard.pivotY = 0f
        binding.mainCard.scaleX = scale
        binding.mainCard.scaleY = scale
        binding.mainCard.translationX = targetX
        binding.mainCard.translationY = targetY
        binding.mainCard.radius = dp(14).toFloat() / scale
        binding.mainCard.cardElevation = dp(12).toFloat()

        binding.miniplayerOverlay.alpha = 0f
        binding.miniplayerOverlay.visibility = View.VISIBLE
        binding.miniplayerOverlay.animate().alpha(1f).setDuration(140L).start()
        syncWebViewDisplayModes()
        updatePipParamsIfSupported()
    }

    // =========================================================================
    // IN-APP FLOATING MINIPLAYER (Smooth bottom-right shrink, zero reload!)
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMiniplayerControls() {
        binding.btnMiniPlayPause.setOnClickListener {
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.togglePlay();", null)
        }
        binding.btnMiniClose.setOnClickListener {
            closeMiniplayer()
        }

        var downRawX = 0f
        var downRawY = 0f
        var startTransX = 0f
        var startTransY = 0f
        var isDragging = false
        val slop = dp(10).toFloat()

        binding.miniplayerOverlay.setOnTouchListener { _, event ->
            if (!isMinimized) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startTransX = binding.mainCard.translationX
                    startTransY = binding.mainCard.translationY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && (abs(dx) > slop || abs(dy) > slop)) isDragging = true
                    if (isDragging) {
                        val visW = binding.mainCard.width * currentMiniScale
                        val visH = binding.mainCard.height * currentMiniScale
                        val maxX = (binding.rootContainer.width - visW - dp(8)).coerceAtLeast(dp(8).toFloat())
                        val maxY = (binding.rootContainer.height - visH - dp(56)).coerceAtLeast(dp(8).toFloat())
                        binding.mainCard.translationX = (startTransX + dx).coerceIn(dp(8).toFloat(), maxX)
                        binding.mainCard.translationY = (startTransY + dy).coerceIn(dp(8).toFloat(), maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) expandFromMiniplayer()
                    true
                }
                else -> false
            }
        }
    }

    private fun minimizeToBottomRight() {
        if (isMinimized || isDraggingToMini || !isOnWatchRoute) return
        val rootW = binding.rootContainer.width
        val rootH = binding.rootContainer.height
        if (rootW <= 0 || rootH <= 0) return
        val videoH = (rootW * 9) / 16
        beginInteractiveMinimizeDrag(videoH)
        finishInteractiveMinimizeDrag(rootW, rootH, videoH, shouldMinimize = true)
    }

    private fun restoreMainCardFullScreen(forWatch: Boolean) {
        isMinimized = false
        isMiniDismissed = false
        isDraggingToMini = false
        canDragVideo = false

        binding.mainCard.animate().cancel()
        binding.miniplayerOverlay.animate().cancel()
        binding.behindSwipeRefresh.animate().cancel()
        binding.miniplayerOverlay.visibility = View.GONE
        binding.webView.onResume()
        binding.webView.resumeTimers()
        syncWebViewDisplayModes(inPipOverride = false)

        val swLp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        swLp.width = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.height = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.topMargin = if (forWatch) -dp(48) else 0
        binding.swipeRefresh.layoutParams = swLp

        binding.mainCard.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        binding.mainCard.alpha = 1f
        binding.mainCard.scaleX = 1f
        binding.mainCard.scaleY = 1f
        binding.mainCard.translationX = 0f
        binding.mainCard.translationY = 0f
        binding.mainCard.radius = 0f
        binding.mainCard.cardElevation = 0f
        binding.mainCard.visibility = View.VISIBLE

        binding.behindWebView.onPause()
        hideBehindLoadOverlay()
        binding.behindSwipeRefresh.visibility = View.GONE
        binding.swipeRefresh.isEnabled = !forWatch && !isOnShortsRoute && binding.webView.scrollY == 0
        updatePipParamsIfSupported()
    }

    private fun expandFromMiniplayer() {
        if (!isMinimized || isMiniDismissed) return
        isMinimized = false
        binding.miniplayerOverlay.animate().cancel()
        binding.miniplayerOverlay.visibility = View.GONE
        binding.behindSwipeRefresh.animate().alpha(0f).setDuration(150L).start()
        binding.mainCard.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .translationY(0f)
            .setDuration(170L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!isInPictureInPictureMode && !isMiniDismissed) {
                    restoreMainCardFullScreen(forWatch = isOnWatchRoute)
                }
            }
            .start()
    }

    private fun closeMiniplayer() {
        if (!isMinimized) return
        isMinimized = false
        isMiniDismissed = true
        isOnWatchRoute = false
        hasActiveVideo = false
        isVideoPlaying = false
        isEngagementPanelOpen = false
        isEngagementPanelFullscreen = false
        isWebOverlayOpen = false
        currentVideoId = ""
        closeLiveChat(unload = true)

        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.stopAndPark();", null)
        binding.miniplayerOverlay.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopBackgroundService()
        updatePipParamsIfSupported()

        // Keep behind Home feed right where the user is scrolling — zero expand, zero reload!
        binding.behindSwipeRefresh.alpha = 1f
        binding.behindSwipeRefresh.visibility = View.VISIBLE
        binding.behindWebView.onResume()
        binding.behindSwipeRefresh.isEnabled = binding.behindWebView.scrollY == 0

        val curScale = binding.mainCard.scaleX
        binding.mainCard.animate()
            .alpha(0f)
            .scaleX(curScale * 0.85f)
            .scaleY(curScale * 0.85f)
            .setDuration(140L)
            .withEndAction {
                if (isMiniDismissed) {
                    binding.mainCard.visibility = View.GONE
                    binding.mainCard.alpha = 1f
                    // Keep warm YouTube SPA parked (video decoder stopped) so next video opens 4x faster!
                    binding.webView.onPause()
                }
            }
            .start()
    }

    private fun navigateMainWebViewFast(url: String) {
        val curUrl = binding.webView.url ?: ""
        val targetIsShorts = url.contains("/shorts")
        val currentIsShorts = curUrl.contains("/shorts") || isOnShortsRoute

        // CRITICAL: Never SPA-transition into or out of /shorts via synthetic <a> clicks!
        // YouTube's Watch (#movie_player) and Shorts (#player-shorts-container) players collide
        // and leave a dead video (src="") when crossed via synthetic SPA clicks.
        // Only use fast SPA switching for Watch -> Watch!
        val canUseSpa = !targetIsShorts && !currentIsShorts && try {
            val curUri = Uri.parse(curUrl)
            val curHost = curUri.host?.lowercase() ?: ""
            val curPath = curUri.path ?: ""
            val nextUri = Uri.parse(url)
            val nextHost = nextUri.host?.lowercase() ?: ""
            val nextPath = nextUri.path ?: ""
            curHost.endsWith("youtube.com") &&
                nextHost.endsWith("youtube.com") &&
                curPath.startsWith("/watch") &&
                nextPath.startsWith("/watch")
        } catch (_: Exception) {
            false
        }

        if (canUseSpa) {
            val nextUri = Uri.parse(url)
            val relPath = buildString {
                append(nextUri.encodedPath ?: "/")
                val q = nextUri.encodedQuery
                if (!q.isNullOrEmpty()) append('?').append(q)
            }
            val quoted = JSONObject.quote(relPath)
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.navigateSpa($quoted)") { result ->
                if (result != "true") {
                    binding.webView.loadUrl(url)
                }
            }
        } else {
            if (curUrl.isNotBlank() && curUrl != "about:blank") {
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.stopAndPark();", null)
            }
            binding.webView.loadUrl(url)
        }
    }

    private fun openShortsClean(url: String) {
        val cleanUrl = if (url.isBlank()) "https://m.youtube.com/shorts" else url
            .replace("://www.youtube.com", "://m.youtube.com")
            .replace("://youtube.com", "://m.youtube.com")
        isOnWatchRoute = false
        isOnShortsRoute = true
        isEngagementPanelOpen = false
        isEngagementPanelFullscreen = false
        isWebOverlayOpen = false
        hasActiveVideo = false
        isVideoPlaying = false
        currentVideoId = ""
        closeLiveChat(unload = true)
        restoreMainCardFullScreen(forWatch = false)
        hideVideoLoadOverlay()
        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.stopAndPark();", null)
        binding.webView.loadUrl(cleanUrl)
    }

    private fun exitShortsCleanly() {
        isOnShortsRoute = false
        isOnWatchRoute = false
        hasActiveVideo = false
        isVideoPlaying = false
        isEngagementPanelOpen = false
        isEngagementPanelFullscreen = false
        isWebOverlayOpen = false
        currentVideoId = ""
        closeLiveChat(unload = true)
        hideVideoLoadOverlay()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopBackgroundService()
        updatePipParamsIfSupported()

        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.stopAndPark();", null)

        if (behindLoaded) {
            // Return INSTANTLY to behindWebView feed right where the user was browsing (zero reload!)
            // and reset main webView to about:blank so no ghost Shorts player can corrupt the next video!
            isMinimized = false
            isMiniDismissed = true
            binding.miniplayerOverlay.visibility = View.GONE
            binding.mainCard.animate().cancel()
            binding.mainCard.visibility = View.GONE
            binding.webView.loadUrl("about:blank")
            binding.webView.onPause()

            val behindUrl = binding.behindWebView.url ?: ""
            if (behindUrl.isBlank() || behindUrl == "about:blank" || behindUrl.contains("/shorts")) {
                binding.behindWebView.loadUrl(YOUTUBE_HOME_URL)
            }
            binding.behindSwipeRefresh.alpha = 1f
            binding.behindSwipeRefresh.visibility = View.VISIBLE
            binding.behindWebView.onResume()
            binding.behindSwipeRefresh.isEnabled = binding.behindWebView.scrollY == 0
        } else {
            // Fresh load of Home avoids YouTube mweb's broken empty-feed bug after history.back() from /shorts
            restoreMainCardFullScreen(forWatch = false)
            binding.webView.loadUrl(YOUTUBE_HOME_URL)
        }
    }

    private fun openVideoFromBehind(url: String) {
        val isShorts = url.contains("/shorts")
        if (isShorts) {
            openShortsClean(url)
            return
        }
        val incomingVid = extractVideoId(url)
        val activeVid = currentVideoId.ifBlank { extractVideoId(binding.webView.url) ?: "" }
        if (isMinimized && !isMiniDismissed && !incomingVid.isNullOrBlank() && incomingVid == activeVid) {
            // Same video already active in miniplayer -> expand smoothly at current timestamp with ZERO reload!
            expandFromMiniplayer()
            return
        }
        isOnWatchRoute = url.contains("/watch")
        isOnShortsRoute = false
        isEngagementPanelOpen = false
        isEngagementPanelFullscreen = false
        isWebOverlayOpen = false
        closeLiveChat(unload = true)
        if (!incomingVid.isNullOrBlank()) currentVideoId = incomingVid
        restoreMainCardFullScreen(forWatch = isOnWatchRoute)
        if (isOnWatchRoute) {
            showVideoLoadOverlay()
        } else {
            hideVideoLoadOverlay()
        }
        navigateMainWebViewFast(url)
    }

    private fun openChannelAndMinimize(url: String) {
        if (url.isBlank()) return
        val cleanUrl = url
            .replace("://www.youtube.com", "://m.youtube.com")
            .replace("://youtube.com", "://m.youtube.com")

        behindLoaded = true
        binding.behindWebView.onResume()
        showBehindLoadOverlay()
        binding.behindWebView.loadUrl(cleanUrl)

        if (!isMinimized && isOnWatchRoute) {
            minimizeToBottomRight()
        } else {
            binding.behindSwipeRefresh.alpha = 1f
            binding.behindSwipeRefresh.visibility = View.VISIBLE
            binding.behindSwipeRefresh.isEnabled = binding.behindWebView.scrollY == 0
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * Hides YouTube's 48px top header on watch pages by shifting the WebView up 48dp natively.
     * YouTube's own layout stays untouched -> title, channel row, comments card and the
     * description/comments panels all render exactly like the official app, flush under the video.
     */
    private fun applyWatchHeaderShift(shift: Boolean) {
        val lp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        val target = if (shift) -dp(48) else 0
        if (lp.topMargin != target) {
            lp.topMargin = target
            binding.swipeRefresh.layoutParams = lp
        }
    }

    // =========================================================================
    // FULLSCREEN & NAVIGATION
    // =========================================================================

    private fun exitCustomFullscreen() {
        customFullscreenView?.let { binding.fullscreenContainer.removeView(it) }
        customFullscreenView = null
        binding.fullscreenContainer.visibility = View.GONE
        resetVideoSplitMargins()
        hideLiveChatStylePanel()
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        if (!isInPictureInPictureMode) {
            showSystemBars()
            if (!isMinimized) applyWatchHeaderShift(isOnWatchRoute)
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        binding.rootContainer.post {
            applyLiveChatLayout()
            updateFullscreenChatToggleVisibility()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.rootContainer.post {
            applyLiveChatLayout()
            updateFullscreenChatToggleVisibility()
        }
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun extractChannelKey(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = try { Uri.parse(url) } catch (_: Exception) { return null }
        val p = (uri.path ?: return null).trimEnd('/')
        return when {
            p.startsWith("/@") -> "/" + p.substring(1).substringBefore('/')
            p.startsWith("/channel/") -> "/channel/" + p.removePrefix("/channel/").substringBefore('/')
            p.startsWith("/c/") -> "/c/" + p.removePrefix("/c/").substringBefore('/')
            p.startsWith("/user/") -> "/user/" + p.removePrefix("/user/").substringBefore('/')
            else -> null
        }
    }

    private fun navigateBackFromHeader(isBehind: Boolean, isChannel: Boolean) {
        val wv = if (isBehind) binding.behindWebView else binding.webView
        val history = wv.copyBackForwardList()
        val curIdx = history.currentIndex
        val curItem = if (curIdx >= 0) history.getItemAtIndex(curIdx) else null
        val curUrl = wv.url ?: curItem?.url
        val curTitle = curItem?.title ?: ""
        val curChannelKey = if (isChannel) extractChannelKey(curUrl) else null

        if (curIdx > 0) {
            var targetIdx = -1
            for (i in (curIdx - 1) downTo 0) {
                val item = history.getItemAtIndex(i) ?: continue
                val itemUrl = item.url ?: continue
                if (itemUrl == "about:blank") continue
                if (isChannel) {
                    val itemChKey = extractChannelKey(itemUrl)
                    if (itemChKey != null) {
                        if (itemChKey == curChannelKey) continue
                        val sameTitle = curTitle.isNotBlank() && item.title == curTitle
                        val isRedirectHop = curChannelKey != null &&
                            curChannelKey.startsWith("/@") &&
                            itemChKey.startsWith("/channel/") &&
                            (sameTitle || i == curIdx - 1)
                        if (isRedirectHop) continue
                    }
                }
                targetIdx = i
                break
            }
            if (targetIdx >= 0) {
                val steps = targetIdx - curIdx
                if (wv.canGoBackOrForward(steps)) {
                    wv.goBackOrForward(steps)
                    return
                }
            }
        }

        if (isBehind) {
            showBehindLoadOverlay()
            binding.behindWebView.loadUrl(YOUTUBE_HOME_URL)
        } else {
            binding.webView.loadUrl(YOUTUBE_HOME_URL)
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isLiveChatStylePanelOpen -> hideLiveChatStylePanel()
                    isOnWatchRoute && !isMinimized && !isMiniDismissed && isWebOverlayOpen -> {
                        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.closeWebOverlay();", null)
                    }
                    isLiveChatOpen -> closeLiveChat(unload = false)
                    customFullscreenView != null -> exitCustomFullscreen()
                    isOnWatchRoute && !isMinimized && !isMiniDismissed && isEngagementPanelOpen -> {
                        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.closeEngagementPanel();", null)
                    }
                    isOnWatchRoute && !isMinimized && !isMiniDismissed -> minimizeToBottomRight()
                    isOnShortsRoute && !isMinimized && !isMiniDismissed -> exitShortsCleanly()
                    (isMinimized || isMiniDismissed) && binding.behindWebView.canGoBack() -> {
                        if (extractChannelKey(binding.behindWebView.url) != null) {
                            navigateBackFromHeader(isBehind = true, isChannel = true)
                        } else {
                            binding.behindWebView.goBack()
                        }
                    }
                    !isMinimized && !isMiniDismissed && binding.webView.canGoBack() -> {
                        val isChan = extractChannelKey(binding.webView.url) != null
                        val list = binding.webView.copyBackForwardList()
                        val prevUrl = if (list.currentIndex > 0) list.getItemAtIndex(list.currentIndex - 1)?.url else null
                        if (isChan || prevUrl == "about:blank") {
                            navigateBackFromHeader(isBehind = false, isChannel = isChan)
                        } else {
                            binding.webView.goBack()
                        }
                    }
                    hasActiveVideo && isVideoPlaying && prefs.autoPipEnabled -> enterFloatingWindow()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    // =========================================================================
    // ANDROID 14 SYSTEM PICTURE-IN-PICTURE (PiP) — GPU-SCALED ZERO-RESIZE
    // =========================================================================

    private fun setupPipLayoutWatcher() {
        binding.rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
            if (isInPictureInPictureMode) {
                if (customFullscreenView == null) {
                    applyPipScaleLayout(w, h)
                }
            } else {
                if (w >= dp(280) && h >= dp(400)) {
                    val widthChanged = normalRootW != w
                    val changed = widthChanged || normalRootH < h
                    normalRootW = w
                    if (widthChanged || h > normalRootH) normalRootH = h
                    if (changed && hasActiveVideo) {
                        updatePipParamsIfSupported()
                    }
                }
                if (w != lastLayoutW || h != lastLayoutH) {
                    lastLayoutW = w
                    lastLayoutH = h
                    binding.rootContainer.post {
                        applyLiveChatLayout()
                        updateFullscreenChatToggleVisibility()
                    }
                }
            }
        }
    }

    private fun syncWebViewDisplayModes(inPipOverride: Boolean? = null) {
        if (isMiniDismissed) return
        val inPip = inPipOverride ?: isInPictureInPictureMode
        val inMini = !inPip && (isMinimized || isDraggingToMini)
        binding.webView.evaluateJavascript(
            "window.__VIBE_CONTROLS__?.setPipMode($inPip);window.__VIBE_CONTROLS__?.setMiniMode($inMini);",
            null
        )
    }

    private fun applyPipScaleLayout(pipW: Int = binding.rootContainer.width, pipH: Int = binding.rootContainer.height) {
        if (customFullscreenView != null) return
        val fullW = if (normalRootW > 0) normalRootW else resources.displayMetrics.widthPixels
        val fullH = if (normalRootH > 0) normalRootH else resources.displayMetrics.heightPixels
        if (fullW <= 0 || fullH <= 0 || pipW <= 0 || pipH <= 0) return

        val videoH = ((fullW * 9) / 16).coerceAtLeast(1)

        isDraggingToMini = false
        canDragVideo = false
        binding.mainCard.animate().cancel()
        binding.miniplayerOverlay.animate().cancel()
        binding.behindSwipeRefresh.animate().cancel()

        binding.progressBar.visibility = View.GONE
        binding.videoLoadOverlay.visibility = View.GONE
        binding.miniplayerOverlay.visibility = View.GONE
        binding.btnFullscreenChatToggle.visibility = View.GONE
        binding.landscapeChatControls.visibility = View.GONE
        closeLiveChat(unload = false)
        binding.behindSwipeRefresh.visibility = View.GONE
        binding.behindWebView.onPause()
        binding.swipeRefresh.isEnabled = false
        binding.swipeRefresh.isRefreshing = false

        // Keep swipeRefresh + webView locked at EXACT full-screen dimensions with -48dp header clip.
        // Zero WebView resize -> video surface NEVER drops, NEVER pauses, ZERO gray box or cropping!
        val swLp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        val targetSwH = fullH + dp(48)
        if (swLp.width != fullW || swLp.height != targetSwH || swLp.topMargin != -dp(48)) {
            swLp.width = fullW
            swLp.height = targetSwH
            swLp.topMargin = -dp(48)
            binding.swipeRefresh.layoutParams = swLp
        }

        val cardLp = binding.mainCard.layoutParams as FrameLayout.LayoutParams
        if (cardLp.width != fullW || cardLp.height != videoH) {
            binding.mainCard.layoutParams = FrameLayout.LayoutParams(fullW, videoH)
        }
        binding.mainCard.visibility = View.VISIBLE
        binding.mainCard.alpha = 1f
        binding.mainCard.pivotX = 0f
        binding.mainCard.pivotY = 0f
        binding.mainCard.scaleX = pipW.toFloat() / fullW.toFloat()
        binding.mainCard.scaleY = pipH.toFloat() / videoH.toFloat()
        binding.mainCard.translationX = 0f
        binding.mainCard.translationY = 0f
        binding.mainCard.radius = 0f
        binding.mainCard.cardElevation = 0f
    }

    private fun restoreLayoutAfterPip() {
        isMinimized = false
        isDraggingToMini = false
        isMiniDismissed = false
        canDragVideo = false

        binding.mainCard.animate().cancel()
        binding.miniplayerOverlay.animate().cancel()
        binding.behindSwipeRefresh.animate().cancel()
        binding.miniplayerOverlay.visibility = View.GONE
        binding.videoLoadOverlay.visibility = View.GONE
        binding.behindSwipeRefresh.visibility = View.GONE
        binding.behindWebView.onPause()

        val swLp = binding.swipeRefresh.layoutParams as FrameLayout.LayoutParams
        swLp.width = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.height = FrameLayout.LayoutParams.MATCH_PARENT
        swLp.topMargin = if (isOnWatchRoute && customFullscreenView == null) -dp(48) else 0
        binding.swipeRefresh.layoutParams = swLp

        binding.mainCard.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        binding.mainCard.visibility = View.VISIBLE
        binding.mainCard.alpha = 1f
        binding.mainCard.scaleX = 1f
        binding.mainCard.scaleY = 1f
        binding.mainCard.translationX = 0f
        binding.mainCard.translationY = 0f
        binding.mainCard.radius = 0f
        binding.mainCard.cardElevation = 0f
        binding.swipeRefresh.isEnabled = binding.webView.scrollY == 0 && !isOnWatchRoute && !isOnShortsRoute

        binding.webView.onResume()
        binding.webView.resumeTimers()
        syncWebViewDisplayModes(inPipOverride = false)
        updatePipParamsIfSupported()
    }

    private fun enterFloatingWindow() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        if (!hasActiveVideo || isInPictureInPictureMode) return

        binding.miniplayerOverlay.visibility = View.GONE
        binding.behindSwipeRefresh.visibility = View.GONE
        binding.videoLoadOverlay.visibility = View.GONE
        binding.swipeRefresh.isEnabled = false
        binding.webView.onResume()
        binding.webView.resumeTimers()
        binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setPipMode(true);", null)

        try {
            enterPictureInPictureMode(buildPipParams())
        } catch (_: Exception) {
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setPipMode(false);", null)
            restoreLayoutAfterPip()
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val actions = listOf(
            createPipAction(R.drawable.ic_rewind_10, getString(R.string.action_rewind), MediaPlaybackService.ACTION_REWIND, 101),
            createPipAction(
                if (isVideoPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (isVideoPlaying) getString(R.string.action_pause) else getString(R.string.action_play),
                MediaPlaybackService.ACTION_TOGGLE_PLAY,
                102
            ),
            createPipAction(R.drawable.ic_forward_10, getString(R.string.action_forward), MediaPlaybackService.ACTION_FORWARD, 103)
        )

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(actions)

        val fullW = if (normalRootW > 0) normalRootW else binding.rootContainer.width
        if (fullW > 0 && customFullscreenView == null && !isMinimized) {
            val loc = IntArray(2)
            binding.rootContainer.getLocationInWindow(loc)
            val videoH = (fullW * 9) / 16
            builder.setSourceRectHint(Rect(loc[0], loc[1], loc[0] + fullW, loc[1] + videoH))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(prefs.autoPipEnabled && isOnWatchRoute && hasActiveVideo && isVideoPlaying)
            builder.setSeamlessResizeEnabled(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setTitle(currentVideoTitle)
            builder.setSubtitle(currentChannelName)
        }
        return builder.build()
    }

    private fun updatePipParamsIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            try { setPictureInPictureParams(buildPipParams()) } catch (_: Exception) {}
        }
    }

    private fun createPipAction(iconRes: Int, title: String, controlAction: String, reqCode: Int): RemoteAction {
        val intent = Intent(MediaPlaybackService.BROADCAST_MEDIA_CONTROL).apply {
            setPackage(packageName)
            putExtra(MediaPlaybackService.EXTRA_CONTROL_ACTION, controlAction)
        }
        val pi = PendingIntent.getBroadcast(
            this, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
    }

    override fun onResume() {
        super.onResume()
        if (!isMiniDismissed) {
            binding.webView.onResume()
            binding.webView.resumeTimers()
            syncWebViewDisplayModes()
            uiHandler.postDelayed({
                if (!isFinishing && !isDestroyed) syncWebViewDisplayModes()
            }, 220L)
        }
        if (isMinimized || isMiniDismissed) {
            binding.behindWebView.onResume()
        }
        if (isLiveChatOpen && liveChatVideoId.isNotBlank()) {
            liveChatClient.start(liveChatVideoId)
            binding.webView.evaluateJavascript(
                "window.__VIBE_CONTROLS__?.setLiveChatOpen(true);window.__VIBE_CONTROLS__?.syncWebOverlayState(true);",
                null
            )
        }
    }

    override fun onPause() {
        super.onPause()
        prefs.flushBlockedAds()
        if (isLiveChatOpen && !isInPictureInPictureMode) {
            stopLiveChatDrip(clearQueue = true)
            liveChatClient.stop()
        }
        if (isInPictureInPictureMode || (prefs.backgroundPlayEnabled && hasActiveVideo)) {
            binding.webView.onResume()
            binding.webView.resumeTimers()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            ChatImageCache.clearMemory()
            if (!isLiveChatOpen && liveChatVideoId.isNotEmpty()) {
                closeLiveChat(unload = true)
            }
            if (isMiniDismissed) {
                binding.webView.loadUrl("about:blank")
            }
            if (!isMinimized && !isMiniDismissed && !isDraggingToMini && behindLoaded) {
                binding.behindWebView.onPause()
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (prefs.autoPipEnabled && isOnWatchRoute && hasActiveVideo && isVideoPlaying && !isInPictureInPictureMode) {
            enterFloatingWindow()
        }
    }

    override fun onPictureInPictureModeChanged(isInPiP: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPiP, newConfig)
        if (isInPiP) {
            binding.webView.onResume()
            binding.webView.resumeTimers()
            applyPipScaleLayout()
            binding.rootContainer.post { if (isInPictureInPictureMode) applyPipScaleLayout() }
            syncWebViewDisplayModes(inPipOverride = true)
            updatePipParamsIfSupported()
            syncBackgroundService(force = true)
        } else {
            restoreLayoutAfterPip()
            uiHandler.postDelayed({
                if (!isFinishing && !isDestroyed && !isInPictureInPictureMode) {
                    syncWebViewDisplayModes(inPipOverride = false)
                }
            }, 250L)
            val dismissedToBackground = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (dismissedToBackground && !prefs.backgroundPlayEnabled) {
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.pause();", null)
            } else if (dismissedToBackground && prefs.backgroundPlayEnabled && hasActiveVideo) {
                binding.webView.onResume()
                binding.webView.resumeTimers()
                syncBackgroundService(force = true)
            }
        }
    }

    // =========================================================================
    // MEDIA CONTROLS & BACKGROUND SERVICE
    // =========================================================================

    private fun registerMediaControlReceiver() {
        val filter = IntentFilter(MediaPlaybackService.BROADCAST_MEDIA_CONTROL)
        ContextCompat.registerReceiver(this, mediaControlReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun handleMediaControlAction(action: String, seekPosMs: Long = -1L) {
        if (action == MediaPlaybackService.ACTION_CLOSE_APP) {
            executeSleepShutdown(showToast = false)
            return
        }
        binding.webView.onResume()
        binding.webView.resumeTimers()
        when (action) {
            MediaPlaybackService.ACTION_PLAY -> binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.play();", null)
            MediaPlaybackService.ACTION_PAUSE -> binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.pause();", null)
            MediaPlaybackService.ACTION_TOGGLE_PLAY -> binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.togglePlay();", null)
            MediaPlaybackService.ACTION_REWIND -> binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.seekBy(-10);", null)
            MediaPlaybackService.ACTION_FORWARD -> binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.seekBy(10);", null)
            MediaPlaybackService.ACTION_SEEK_TO -> if (seekPosMs >= 0L) {
                val sec = seekPosMs / 1000.0
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.seekTo($sec);", null)
            }
        }
    }

    private fun syncBackgroundService(force: Boolean = false) {
        if (!prefs.backgroundPlayEnabled) {
            stopBackgroundService()
            return
        }
        val now = System.currentTimeMillis()
        if (!force && (now - lastServiceSyncAt) < 1200L) return
        lastServiceSyncAt = now

        if (hasActiveVideo && isVideoPlaying) {
            val intent = Intent(this, MediaPlaybackService::class.java).apply {
                action = MediaPlaybackService.ACTION_UPDATE_STATE
                putExtra(MediaPlaybackService.EXTRA_TITLE, currentVideoTitle)
                putExtra(MediaPlaybackService.EXTRA_CHANNEL, currentChannelName)
                putExtra(MediaPlaybackService.EXTRA_IS_PLAYING, true)
                putExtra(MediaPlaybackService.EXTRA_POSITION_MS, currentPositionMs)
                putExtra(MediaPlaybackService.EXTRA_DURATION_MS, currentDurationMs)
            }
            try { ContextCompat.startForegroundService(this, intent) } catch (_: Exception) {}
        } else if (!hasActiveVideo) {
            stopBackgroundService()
        } else {
            val intent = Intent(this, MediaPlaybackService::class.java).apply {
                action = MediaPlaybackService.ACTION_UPDATE_STATE
                putExtra(MediaPlaybackService.EXTRA_TITLE, currentVideoTitle)
                putExtra(MediaPlaybackService.EXTRA_CHANNEL, currentChannelName)
                putExtra(MediaPlaybackService.EXTRA_IS_PLAYING, false)
                putExtra(MediaPlaybackService.EXTRA_POSITION_MS, currentPositionMs)
                putExtra(MediaPlaybackService.EXTRA_DURATION_MS, currentDurationMs)
            }
            try { startService(intent) } catch (_: Exception) {}
        }
    }

    private fun stopBackgroundService() {
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_STOP
        }
        try { startService(intent) } catch (_: Exception) {}
    }

    // =========================================================================
    // SLEEP TIMER (OFF / END OF VIDEO / 15-30-45-60m / CUSTOM HOURS & MINUTES)
    // =========================================================================

    private fun buildSleepAlarmPendingIntent(): PendingIntent {
        val intent = Intent(MediaPlaybackService.BROADCAST_MEDIA_CONTROL).apply {
            setPackage(packageName)
            putExtra(MediaPlaybackService.EXTRA_CONTROL_ACTION, MediaPlaybackService.ACTION_CLOSE_APP)
        }
        return PendingIntent.getBroadcast(
            this,
            909,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelSleepAlarm() {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(buildSleepAlarmPendingIntent())
        } catch (_: Exception) {}
    }

    private fun scheduleSleepAlarm(durationMs: Long) {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val triggerAt = SystemClock.elapsedRealtime() + durationMs
            val pi = buildSleepAlarmPendingIntent()
            am.cancel(pi)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        } catch (_: Exception) {}
    }

    private fun setSleepTimerOff(showToast: Boolean = true) {
        sleepTimerMode = SleepTimerMode.OFF
        sleepTimerPresetMinutes = 0
        sleepTimerEndElapsedMs = 0L
        uiHandler.removeCallbacks(sleepTimerTicker)
        cancelSleepAlarm()
        syncSleepTimerUi()
        if (showToast) Toast.makeText(this, "Đã tắt hẹn giờ", Toast.LENGTH_SHORT).show()
    }

    private fun setSleepTimerEndOfVideo() {
        sleepTimerMode = SleepTimerMode.END_OF_VIDEO
        sleepTimerPresetMinutes = 0
        sleepTimerEndElapsedMs = 0L
        uiHandler.removeCallbacks(sleepTimerTicker)
        cancelSleepAlarm()
        syncSleepTimerUi()
        Toast.makeText(this, "Sẽ tự tắt khi video hiện tại kết thúc", Toast.LENGTH_SHORT).show()
    }

    private fun setSleepTimerMinutes(minutes: Int, presetKey: Int) {
        val safeMinutes = minutes.coerceIn(1, 24 * 60)
        val durationMs = safeMinutes * 60_000L
        sleepTimerMode = SleepTimerMode.COUNTDOWN
        sleepTimerPresetMinutes = presetKey
        sleepTimerEndElapsedMs = SystemClock.elapsedRealtime() + durationMs
        uiHandler.removeCallbacks(sleepTimerTicker)
        scheduleSleepAlarm(durationMs)
        uiHandler.post(sleepTimerTicker)
        syncSleepTimerUi()

        val h = safeMinutes / 60
        val m = safeMinutes % 60
        val label = when {
            h > 0 && m > 0 -> "$h giờ $m phút"
            h > 0 -> "$h tiếng"
            else -> "$m phút"
        }
        Toast.makeText(this, "Đã hẹn tự tắt sau $label", Toast.LENGTH_SHORT).show()
    }

    private fun formatRemainingShort(ms: Long): String {
        val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }

    private fun currentSleepBadgeText(): String {
        return when (sleepTimerMode) {
            SleepTimerMode.OFF -> ""
            SleepTimerMode.END_OF_VIDEO -> "Hết video"
            SleepTimerMode.COUNTDOWN -> {
                val rem = (sleepTimerEndElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                formatRemainingShort(rem)
            }
        }
    }

    private fun currentSleepStatusDetail(): String {
        return when (sleepTimerMode) {
            SleepTimerMode.OFF -> getString(R.string.sleep_timer_off)
            SleepTimerMode.END_OF_VIDEO -> "Đang bật · Tắt khi video hiện tại kết thúc"
            SleepTimerMode.COUNTDOWN -> {
                val rem = (sleepTimerEndElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                "Đang đếm ngược · Tự tắt sau ${formatRemainingShort(rem)}"
            }
        }
    }

    private fun syncSleepTimerUi() {
        val badge = currentSleepBadgeText()
        activeSettingsBadge?.text = badge.ifEmpty { getString(R.string.sleep_opt_off) }
        activeSleepStatusView?.text = currentSleepStatusDetail()

        val endArmed = sleepTimerMode == SleepTimerMode.END_OF_VIDEO
        val escapedBadge = badge.replace("'", "")
        if (!isMiniDismissed) {
            binding.webView.evaluateJavascript(
                "window.__VIBE_CONTROLS__?.setSleepTimerState($endArmed, '$escapedBadge');",
                null
            )
        }
    }

    private fun executeSleepShutdown(showToast: Boolean = true) {
        sleepTimerMode = SleepTimerMode.OFF
        sleepTimerPresetMinutes = 0
        sleepTimerEndElapsedMs = 0L
        uiHandler.removeCallbacks(sleepTimerTicker)
        cancelSleepAlarm()

        hasActiveVideo = false
        isVideoPlaying = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.webView.evaluateJavascript(
            "window.__VIBE_CONTROLS__?.setSleepTimerState(false, '');window.__VIBE_CONTROLS__?.pause();",
            null
        )
        binding.webView.onPause()
        prefs.flushBlockedAds()
        stopBackgroundService()
        if (showToast) {
            Toast.makeText(this, "Hết giờ hẹn — Đang tắt VibeTube", Toast.LENGTH_SHORT).show()
        }
        finishAndRemoveTask()
    }

    private fun showSleepTimerSheet() {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val sheet = BottomSheetSleepTimerBinding.inflate(layoutInflater)
        dialog.setContentView(sheet.root)

        activeSleepStatusView = sheet.tvSleepStatus
        sheet.tvSleepStatus.text = currentSleepStatusDetail()

        fun styleOpt(tv: TextView, baseText: String, selected: Boolean) {
            tv.text = if (selected) "✓  $baseText" else baseText
            tv.setTextColor(if (selected) Color.WHITE else Color.parseColor("#B4B4BC"))
        }

        styleOpt(sheet.optOff, getString(R.string.sleep_opt_off), sleepTimerMode == SleepTimerMode.OFF)
        styleOpt(sheet.optEndOfVideo, getString(R.string.sleep_opt_end_of_video), sleepTimerMode == SleepTimerMode.END_OF_VIDEO)
        styleOpt(sheet.opt15m, getString(R.string.sleep_opt_15m), sleepTimerMode == SleepTimerMode.COUNTDOWN && sleepTimerPresetMinutes == 15)
        styleOpt(sheet.opt30m, getString(R.string.sleep_opt_30m), sleepTimerMode == SleepTimerMode.COUNTDOWN && sleepTimerPresetMinutes == 30)
        styleOpt(sheet.opt45m, getString(R.string.sleep_opt_45m), sleepTimerMode == SleepTimerMode.COUNTDOWN && sleepTimerPresetMinutes == 45)
        styleOpt(sheet.opt60m, getString(R.string.sleep_opt_60m), sleepTimerMode == SleepTimerMode.COUNTDOWN && sleepTimerPresetMinutes == 60)
        styleOpt(sheet.optCustom, getString(R.string.sleep_opt_custom), sleepTimerMode == SleepTimerMode.COUNTDOWN && sleepTimerPresetMinutes == -1)

        sheet.optOff.setOnClickListener { setSleepTimerOff(); dialog.dismiss() }
        sheet.optEndOfVideo.setOnClickListener { setSleepTimerEndOfVideo(); dialog.dismiss() }
        sheet.opt15m.setOnClickListener { setSleepTimerMinutes(15, 15); dialog.dismiss() }
        sheet.opt30m.setOnClickListener { setSleepTimerMinutes(30, 30); dialog.dismiss() }
        sheet.opt45m.setOnClickListener { setSleepTimerMinutes(45, 45); dialog.dismiss() }
        sheet.opt60m.setOnClickListener { setSleepTimerMinutes(60, 60); dialog.dismiss() }
        sheet.optCustom.setOnClickListener {
            dialog.dismiss()
            showCustomSleepTimerDialog()
        }

        dialog.setOnDismissListener {
            if (activeSleepStatusView === sheet.tvSleepStatus) activeSleepStatusView = null
        }
        dialog.show()
    }

    private fun showCustomSleepTimerDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        fun makeInput(hintText: String, defaultVal: String): EditText {
            return EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(3))
                gravity = Gravity.CENTER
                hint = hintText
                setText(defaultVal)
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#71717A"))
                textSize = 18f
                layoutParams = LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }

        fun makeUnit(label: String): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#D4D4D8"))
                textSize = 14f
                setPadding(dp(6), 0, dp(14), 0)
            }
        }

        val etHours = makeInput("0", "0")
        val etMinutes = makeInput("20", "20")

        container.addView(etHours)
        container.addView(makeUnit("giờ"))
        container.addView(etMinutes)
        container.addView(makeUnit("phút"))

        MaterialAlertDialogBuilder(this)
            .setTitle("Hẹn giờ tùy chỉnh")
            .setView(container)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Đặt hẹn giờ") { _, _ ->
                val h = etHours.text.toString().toIntOrNull()?.coerceIn(0, 23) ?: 0
                val m = etMinutes.text.toString().toIntOrNull()?.coerceIn(0, 599) ?: 0
                val totalMin = h * 60 + m
                if (totalMin <= 0) {
                    Toast.makeText(this, "Vui lòng nhập ít nhất 1 phút", Toast.LENGTH_SHORT).show()
                } else {
                    setSleepTimerMinutes(totalMin, -1)
                }
            }
            .show()
    }

    // =========================================================================
    // NATIVE VIDEO SETTINGS SHEET (Floats ON TOP OF Live Chat — never closes chat!)
    // =========================================================================

    private fun showVideoSettingsSheet(stateJson: String) {
        hideSoftKeyboard()
        val state = try { JSONObject(stateJson) } catch (_: Exception) { JSONObject() }
        val curQuality = state.optString("curQuality", "auto")
        val curQualityLabel = state.optString("curQualityLabel", "Tự động").ifBlank { "Tự động" }
        val isAutoQuality = state.optBoolean("isAuto", true)
        val curRate = state.optDouble("curRate", 1.0)
        var loopEnabled = state.optBoolean("loop", false)
        val activeCapCode = state.optString("activeCaptionCode", "")
        val activeCapLabel = state.optString("activeCaptionLabel", "")

        val qualities = ArrayList<Pair<String, String>>()
        val qArr = state.optJSONArray("qualities")
        if (qArr != null) {
            for (i in 0 until qArr.length()) {
                val obj = qArr.optJSONObject(i) ?: continue
                val q = obj.optString("quality", "")
                val lbl = obj.optString("label", q)
                if (q.isNotBlank()) qualities.add(q to lbl)
            }
        }

        val rates = ArrayList<Double>()
        val rArr = state.optJSONArray("rates")
        if (rArr != null) {
            for (i in 0 until rArr.length()) {
                val r = rArr.optDouble(i, Double.NaN)
                if (!r.isNaN() && r > 0.0) rates.add(r)
            }
        }
        if (rates.isEmpty()) rates.addAll(listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0))

        val captions = ArrayList<Triple<String, String, String>>()
        val cArr = state.optJSONArray("captions")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val obj = cArr.optJSONObject(i) ?: continue
                val code = obj.optString("code", "")
                val kind = obj.optString("kind", "")
                val name = obj.optString("name", code)
                if (code.isNotBlank()) captions.add(Triple(code, kind, name))
            }
        }

        fun formatRate(r: Double): String =
            if (abs(r - 1.0) < 0.01) "Chuẩn" else "${if (r % 1.0 == 0.0) r.toInt().toString() else r.toString()}x"

        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val container = createNativeSheetContainer()

        fun addSettingRow(title: String, value: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(14), dp(20), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
            val tvTitle = TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvVal = TextView(this).apply {
                text = value
                setTextColor(Color.parseColor("#A1A1AA"))
                textSize = 13.5f
            }
            row.addView(tvTitle)
            row.addView(tvVal)
            container.addView(row)
        }

        val qualitySummary = if (isAutoQuality) "Tự động ($curQualityLabel)  ›" else "$curQualityLabel  ›"
        addSettingRow("Chất lượng", qualitySummary) {
            dialog.dismiss()
            showVideoQualityPickerSheet(qualities, curQuality, curQualityLabel, isAutoQuality)
        }

        addSettingRow("Tốc độ phát", "${formatRate(curRate)}  ›") {
            dialog.dismiss()
            showVideoSpeedPickerSheet(rates, curRate)
        }

        if (captions.isNotEmpty()) {
            val capSummary = if (activeCapCode.isNotBlank()) "${activeCapLabel.ifBlank { activeCapCode }}  ›" else "Đang tắt  ›"
            addSettingRow("Phụ đề", capSummary) {
                dialog.dismiss()
                showVideoCaptionsPickerSheet(captions, activeCapCode)
            }
        }

        addSettingRow("Vòng lặp video", if (loopEnabled) "Đang bật" else "Đang tắt") {
            loopEnabled = !loopEnabled
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.toggleLoop();", null)
            Toast.makeText(
                this,
                if (loopEnabled) "Đã bật vòng lặp video" else "Đã tắt vòng lặp video",
                Toast.LENGTH_SHORT
            ).show()
            dialog.dismiss()
        }

        val sleepBadge = currentSleepBadgeText().ifEmpty { getString(R.string.sleep_opt_off) }
        addSettingRow("Hẹn giờ tắt ứng dụng", "$sleepBadge  ›") {
            dialog.dismiss()
            showSleepTimerSheet()
        }

        if (isLandscapeWatchMode()) {
            addSettingRow("Tùy chỉnh hiển thị Live Chat", "Mở  ›") {
                dialog.dismiss()
                showLiveChatStylePanel()
            }
        }

        dialog.setContentView(wrapSheetScroll(container))
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener {
            if (customFullscreenView != null && !isInPictureInPictureMode) hideSystemBars()
        }
        dialog.show()
    }

    private fun createNativeSheetContainer(titleText: String? = null): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141418"))
            setPadding(0, dp(10), 0, dp(18))

            // Top drag handle pill
            addView(View(this@MainActivity).apply {
                setBackgroundResource(R.drawable.bg_sheet_handle)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(10)
                }
            })

            if (!titleText.isNullOrBlank()) {
                addView(TextView(this@MainActivity).apply {
                    text = titleText
                    setTextColor(Color.WHITE)
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(dp(20), dp(4), dp(20), dp(10))
                })
                addView(View(this@MainActivity).apply {
                    setBackgroundColor(Color.parseColor("#24242A"))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                })
            }
        }
    }

    private fun wrapSheetScroll(content: View): ScrollView {
        return ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }
    }

    private fun addPickerOptionRow(parent: LinearLayout, label: String, selected: Boolean, onPick: () -> Unit) {
        val tv = TextView(this).apply {
            text = if (selected) "✓   $label" else "      $label"
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#D4D4D8"))
            setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            textSize = 15f
            setPadding(dp(20), dp(13), dp(20), dp(13))
            isClickable = true
            isFocusable = true
            setOnClickListener { onPick() }
        }
        parent.addView(tv)
    }

    private fun showVideoQualityPickerSheet(
        qualities: List<Pair<String, String>>,
        curQuality: String,
        curQualityLabel: String,
        isAuto: Boolean
    ) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val container = createNativeSheetContainer("Chất lượng video")

        addPickerOptionRow(container, "Tự động ($curQualityLabel)", isAuto) {
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setVideoQuality('auto');", null)
            Toast.makeText(this, "Chất lượng: Tự động", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        for ((qKey, qLabel) in qualities) {
            val isSelected = !isAuto && (qKey == curQuality || qLabel == curQualityLabel)
            addPickerOptionRow(container, qLabel, isSelected) {
                val quoted = JSONObject.quote(qKey)
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setVideoQuality($quoted);", null)
                Toast.makeText(this, "Đang chuyển chất lượng: $qLabel", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        dialog.setContentView(wrapSheetScroll(container))
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener {
            if (customFullscreenView != null && !isInPictureInPictureMode) hideSystemBars()
        }
        dialog.show()
    }

    private fun showVideoSpeedPickerSheet(rates: List<Double>, curRate: Double) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val container = createNativeSheetContainer("Tốc độ phát")

        for (r in rates) {
            val label = if (abs(r - 1.0) < 0.01) "Chuẩn" else "${if (r % 1.0 == 0.0) r.toInt().toString() else r.toString()}x"
            addPickerOptionRow(container, label, abs(r - curRate) < 0.02) {
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setPlaybackRate($r);", null)
                Toast.makeText(this, "Tốc độ phát: $label", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        dialog.setContentView(wrapSheetScroll(container))
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener {
            if (customFullscreenView != null && !isInPictureInPictureMode) hideSystemBars()
        }
        dialog.show()
    }

    private fun showVideoCaptionsPickerSheet(captions: List<Triple<String, String, String>>, activeCode: String) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val container = createNativeSheetContainer("Phụ đề")

        addPickerOptionRow(container, "Tắt phụ đề", activeCode.isBlank()) {
            binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setCaptionTrack('', '');", null)
            Toast.makeText(this, "Đã tắt phụ đề", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        for ((code, kind, name) in captions) {
            addPickerOptionRow(container, name, code == activeCode) {
                val qCode = JSONObject.quote(code)
                val qKind = JSONObject.quote(kind)
                binding.webView.evaluateJavascript("window.__VIBE_CONTROLS__?.setCaptionTrack($qCode, $qKind);", null)
                Toast.makeText(this, "Phụ đề: $name", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        dialog.setContentView(wrapSheetScroll(container))
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener {
            if (customFullscreenView != null && !isInPictureInPictureMode) hideSystemBars()
        }
        dialog.show()
    }

    // =========================================================================
    // SETTINGS SHEET
    // =========================================================================

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_VibeTube_BottomSheet)
        val sheet = BottomSheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sheet.root)

        var needsReload = false
        sheet.tvBlockedSummary.text = getString(R.string.settings_blocked_summary, prefs.blockedAdsCount)
        activeSettingsBadge = sheet.tvSleepTimerBadge
        sheet.tvSleepTimerBadge.text = currentSleepBadgeText().ifEmpty { getString(R.string.sleep_opt_off) }
        sheet.rowSleepTimer.setOnClickListener {
            showSleepTimerSheet()
        }
        sheet.switchAdBlock.isChecked = prefs.adBlockEnabled
        sheet.switchT606Smooth.isChecked = prefs.t606SmoothMode
        sheet.switchBgPlay.isChecked = prefs.backgroundPlayEnabled
        sheet.switchAutoPip.isChecked = prefs.autoPipEnabled
        sheet.switchSponsorBlock.isChecked = prefs.sponsorBlockEnabled
        sheet.switchHideShorts.isChecked = prefs.hideShortsEnabled

        sheet.switchAdBlock.setOnCheckedChangeListener { _, checked -> prefs.adBlockEnabled = checked; needsReload = true }
        sheet.switchT606Smooth.setOnCheckedChangeListener { _, checked -> prefs.t606SmoothMode = checked; needsReload = true }
        sheet.switchBgPlay.setOnCheckedChangeListener { _, checked ->
            prefs.backgroundPlayEnabled = checked
            binding.webView.keepAliveInBackground = checked
            syncBackgroundService()
            needsReload = true
        }
        sheet.switchAutoPip.setOnCheckedChangeListener { _, checked -> prefs.autoPipEnabled = checked; updatePipParamsIfSupported() }
        sheet.switchSponsorBlock.setOnCheckedChangeListener { _, checked -> prefs.sponsorBlockEnabled = checked; needsReload = true }
        sheet.switchHideShorts.setOnCheckedChangeListener { _, checked -> prefs.hideShortsEnabled = checked; needsReload = true }
        sheet.btnClearCache.setOnClickListener {
            binding.webView.clearCache(true)
            binding.behindWebView.clearCache(true)
            Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show()
        }

        dialog.setOnDismissListener {
            if (activeSettingsBadge === sheet.tvSleepTimerBadge) activeSettingsBadge = null
            if (needsReload) {
                installDocumentStartScripts()
                if (!isMiniDismissed) binding.webView.reload()
                if (behindLoaded) binding.behindWebView.reload()
            }
        }
        dialog.show()
    }

    // =========================================================================
    // JS BRIDGE
    // =========================================================================

    inner class VibeJsBridge {
        @JavascriptInterface
        fun onAdBlocked(count: Int) {
            if (count > 0) prefs.incrementBlockedAds(count.toLong())
        }

        @JavascriptInterface
        fun onEngagementPanelState(open: Boolean, fullscreen: Boolean) {
            isEngagementPanelOpen = open
            isEngagementPanelFullscreen = fullscreen
            if (fullscreen) {
                canDragVideo = false
            }
        }

        @JavascriptInterface
        fun onWebOverlayState(open: Boolean) {
            runOnUiThread { handleWebOverlayState(open) }
        }

        @JavascriptInterface
        fun onRouteChanged(onWatch: Boolean, onShorts: Boolean, justEnteredWatch: Boolean) {
            isOnWatchRoute = onWatch
            isOnShortsRoute = onShorts
            if (!onWatch || justEnteredWatch) {
                isEngagementPanelOpen = false
                isEngagementPanelFullscreen = false
                isWebOverlayOpen = false
                runOnUiThread { closeLiveChat(unload = true) }
            }
            runOnUiThread {
                binding.swipeRefresh.isEnabled =
                    !onWatch && !onShorts && !isMinimized && binding.webView.scrollY == 0 && !isInPictureInPictureMode
                if (onWatch || onShorts) binding.swipeRefresh.isRefreshing = false
                if (!isMinimized && !isInPictureInPictureMode) applyWatchHeaderShift(onWatch)
                if (justEnteredWatch && !isMinimized) {
                    showVideoLoadOverlay()
                } else if (!onWatch) {
                    hideVideoLoadOverlay()
                }
            }
        }

        @JavascriptInterface
        fun onVideoReady() {
            runOnUiThread {
                hideVideoLoadOverlay()
                syncSleepTimerUi()
                // Lazy pre-warm behind feed ONLY after first real watch video is ready (saves ~40% startup RAM/CPU!)
                if (isOnWatchRoute && !behindLoaded) {
                    uiHandler.postDelayed({ prewarmBehindFeedIfNeeded() }, 1500L)
                }
            }
        }

        @JavascriptInterface
        fun openSleepTimer() {
            runOnUiThread { showSleepTimerSheet() }
        }

        @JavascriptInterface
        fun onVideoEnded() {
            runOnUiThread {
                if (sleepTimerMode == SleepTimerMode.END_OF_VIDEO) {
                    executeSleepShutdown(showToast = true)
                }
            }
        }

        @JavascriptInterface
        fun minimizeVideo() {
            runOnUiThread { minimizeToBottomRight() }
        }

        @JavascriptInterface
        fun openVideoFromBehind(url: String) {
            if (url.isBlank()) return
            runOnUiThread { this@MainActivity.openVideoFromBehind(url) }
        }

        @JavascriptInterface
        fun openShortsClean(url: String) {
            runOnUiThread { this@MainActivity.openShortsClean(url) }
        }

        @JavascriptInterface
        fun exitShorts() {
            runOnUiThread { exitShortsCleanly() }
        }

        @JavascriptInterface
        fun openChannelAndMinimize(url: String) {
            if (url.isBlank()) return
            runOnUiThread { this@MainActivity.openChannelAndMinimize(url) }
        }

        @JavascriptInterface
        fun navigateBack(isBehind: Boolean, isChannel: Boolean) {
            runOnUiThread { navigateBackFromHeader(isBehind, isChannel) }
        }

        @JavascriptInterface
        fun onLiveStreamDetected(videoId: String) {
            if (videoId.isBlank()) return
            knownLiveVideoIds.add(videoId)
            liveChatClient.prefetch(videoId)
            runOnUiThread { updateFullscreenChatToggleVisibility() }
        }

        @JavascriptInterface
        fun openLiveChat(videoId: String) {
            if (videoId.isBlank()) return
            runOnUiThread { this@MainActivity.openLiveChat(videoId) }
        }

        @JavascriptInterface
        fun openVideoSettingsSheet(stateJson: String) {
            runOnUiThread { showVideoSettingsSheet(stateJson) }
        }

        @JavascriptInterface
        fun openSettings() {
            runOnUiThread { showSettingsSheet() }
        }

        @JavascriptInterface
        fun onProgressUpdate(permille: Int, positionMs: Long, durationMs: Long) {
            val clamped = permille.coerceIn(0, 1000)
            currentPositionMs = positionMs.coerceAtLeast(0L)
            if (durationMs > 0L) currentDurationMs = durationMs
            runOnUiThread {
                binding.miniProgressBar.progress = clamped
                if (hasActiveVideo && isVideoPlaying && (isInPictureInPictureMode || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))) {
                    syncBackgroundService(force = false)
                }
            }
        }

        @JavascriptInterface
        fun onVideoStateChanged(
            videoId: String,
            title: String,
            channel: String,
            playing: Boolean,
            hasVideo: Boolean,
            positionMs: Long,
            durationMs: Long
        ) {
            val prevVideoId = currentVideoId
            hasActiveVideo = hasVideo
            isVideoPlaying = playing
            if (hasVideo && videoId.isNotBlank()) currentVideoId = videoId
            else if (!hasVideo) currentVideoId = ""
            if (title.isNotBlank()) currentVideoTitle = title
            if (channel.isNotBlank()) currentChannelName = channel
            currentPositionMs = positionMs.coerceAtLeast(0L)
            if (durationMs > 0L) currentDurationMs = durationMs
            val videoSwitched = hasVideo && videoId.isNotBlank() && prevVideoId.isNotBlank() && videoId != prevVideoId

            runOnUiThread {
                if (videoSwitched) {
                    isEngagementPanelOpen = false
                    isEngagementPanelFullscreen = false
                    isWebOverlayOpen = false
                    if (liveChatVideoId.isNotBlank() && liveChatVideoId != videoId) {
                        closeLiveChat(unload = true)
                    } else {
                        updateFullscreenChatToggleVisibility()
                    }
                }
                binding.btnMiniPlayPause.setImageResource(
                    if (playing) R.drawable.ic_pause else R.drawable.ic_play
                )
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                updatePipParamsIfSupported()
                syncBackgroundService(force = true)
            }
        }
    }

    private fun destroyWebViewSafely(wv: WebView) {
        try {
            wv.stopLoading()
            wv.loadUrl("about:blank")
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.removeAllViews()
            wv.destroy()
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        cancelSleepAlarm()
        prefs.flushBlockedAds()
        uiHandler.removeCallbacksAndMessages(null)
        videoPulseAnim?.cancel()
        behindPulseAnim?.cancel()
        try { unregisterReceiver(mediaControlReceiver) } catch (_: Exception) {}
        stopBackgroundService()
        liveChatClient.destroy()
        destroyWebViewSafely(binding.webView)
        destroyWebViewSafely(binding.behindWebView)
        super.onDestroy()
    }

    companion object {
        private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
    }
}
