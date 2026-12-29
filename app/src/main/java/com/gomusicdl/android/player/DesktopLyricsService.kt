package com.gomusicdl.android.player

import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class LyricsOverlayState {
    DETACHED, STARTING, ATTACHED, FAILED;

    val canRestore: Boolean get() = this == DETACHED
}

/**
 * NetEase Cloud Music–style system floating desktop lyrics overlay.
 * Features:
 * - Floats over home screen & other apps (TYPE_APPLICATION_OVERLAY)
 * - Smooth pixel-accurate horizontal karaoke sweep with dark stroke outline for high legibility
 * - Bilingual translation or next-line preview
 * - Vertical drag positioning with persistence
 * - One-tap toolbar (Prev / Play-Pause / Next / Font- / Font+ / Color / Lock / Close)
 * - Touch-passthrough Lock mode with notification-shade one-tap Unlock
 */
class DesktopLyricsService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    private lateinit var windowManager: WindowManager
    private var powerManager: PowerManager? = null
    private var rootContainer: LinearLayout? = null
    private var controlHeader: LinearLayout? = null
    private var controlBar: LinearLayout? = null
    private val colorButtons = mutableListOf<Pair<Long, TextView>>()
    private var selectedColor: Long? = null
    private var playPauseBtn: TextView? = null
    private var twoLineBtn: TextView? = null
    private var secondaryModeBtn: TextView? = null
    private var lyricsCanvasView: FloatingKaraokeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isControlsVisible = false
    private var isLocked = false
    private var isHiddenInApp = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoHideControlsRunnable = Runnable { setControlsVisible(false) }
    private val attachTimeout = Runnable {
        if (rootContainer?.isAttachedToWindow != true) failOverlay("attach timed out")
    }

    private val overlayPermissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        uiHandler.post {
            if (!Settings.canDrawOverlays(this)) setEnabled(this, enabled = false)
        }
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            uiHandler.post { refreshVisibleOverlay() }
        }
    }

    internal inner class LocalBinder : Binder() {
        fun ensureAttached(showControls: Boolean = false): Boolean =
            activateOverlay(showControls = showControls, unlock = false)

        fun hideTemporarily() {
            this@DesktopLyricsService.hideOverlayTemporarily()
        }
    }

    private val localBinder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder = localBinder

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        powerManager = getSystemService(PowerManager::class.java)
        runCatching {
            getSystemService(AppOpsManager::class.java).startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayPermissionListener,
            )
        }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screenWakeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { notificationManager.cancel(LOCK_NOTIFICATION_ID) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { notificationManager.deleteNotificationChannel(LOCK_CHANNEL_ID) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) {
            setEnabled(this, enabled = false)
            return START_NOT_STICKY
        }
        val unlock = intent?.action == ACTION_UNLOCK
        val showControls = unlock || intent?.getBooleanExtra(EXTRA_SHOW_CONTROLS, false) == true
        return if (activateOverlay(showControls = showControls, unlock = unlock)) {
            START_STICKY
        } else {
            START_NOT_STICKY
        }
    }

    internal fun activateOverlay(showControls: Boolean = false, unlock: Boolean = false): Boolean {
        cancelSyncStartTimeout()
        val app = GoMusicApp.instance
        if (!app.repository.settings.value.desktopLyricsEnabled || !Settings.canDrawOverlays(this)) {
            setEnabled(this, enabled = false)
            return false
        }
        if (unlock) app.repository.updateSettings { it.copy(desktopLyricsLocked = false) }
        // A detached window can leave the service alive. A parent set by WindowManager,
        // even before the first attach callback, means there is already a pending window.
        if (rootContainer?.parent == null) {
            detachOverlayWindow()
            _overlayState.value = LyricsOverlayState.STARTING
            if (!attachOverlayWindow()) return false
        }
        val settings = app.repository.settings.value
        applySettings(settings)
        applyForegroundVisibility()
        applyPlayback(app.playerController.state.value, settings)
        if (showControls && !isHiddenInApp) {
            setControlsVisible(true)
        }
        ensureStateCollector()
        return true
    }

    private fun ensureStateCollector() {
        if (collectJob != null) return
        val app = GoMusicApp.instance
        collectJob = scope.launch {
            combine(app.playerController.state, app.repository.settings) { pb, st -> pb to st }
                .collect { (playback, settings) ->
                    if (!settings.desktopLyricsEnabled) {
                        detachOverlayWindow()
                        stopSelf()
                        return@collect
                    }
                    applySettings(settings)
                    applyPlayback(playback, settings)
                }
        }
    }

    internal fun hideOverlayTemporarily() {
        cancelSyncStartTimeout()
        collectJob?.cancel()
        collectJob = null
        detachOverlayWindow()
        stopSelf()
    }

    internal fun applyForegroundVisibility() {
        val shouldHide = !shouldShowOverlayWindow(appInForeground)
        val root = rootContainer
        val lp = layoutParams
        val changed = isHiddenInApp != shouldHide
        isHiddenInApp = shouldHide
        if (shouldHide) {
            setControlsVisible(false)
        }
        if (root != null && lp != null) {
            val targetVisibility = if (shouldHide) View.GONE else View.VISIBLE
            if (root.visibility != targetVisibility) {
                root.visibility = targetVisibility
            }
            val targetFlags = computeWindowFlags(isLocked, hiddenInApp = shouldHide)
            val targetAlpha = windowAlpha(isLocked, hiddenInApp = shouldHide)
            if (changed || lp.flags != targetFlags || lp.alpha != targetAlpha) {
                lp.flags = targetFlags
                lp.alpha = targetAlpha
                if (root.parent != null) {
                    updateWindowLayout(root, lp)
                }
            }
        }
        if (shouldHide) {
            GoMusicApp.instance.playerController.setDesktopLyricsHighFrequency(false)
        } else if (root?.isAttachedToWindow == true) {
            refreshVisibleOverlay()
        }
    }

    private fun refreshVisibleOverlay() {
        if (rootContainer?.isAttachedToWindow != true || isHiddenInApp) return
        val app = GoMusicApp.instance
        val settings = app.repository.settings.value
        if (!settings.desktopLyricsEnabled) return
        applySettings(settings)
        applyPlayback(app.playerController.state.value, settings)
        app.playerController.setDesktopLyricsHighFrequency(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val root = rootContainer ?: return
        val lp = layoutParams ?: return
        if (root.parent == null) return
        val clampedY = clampOverlayYOffset(
            savedY = GoMusicApp.instance.repository.settings.value.desktopLyricsYOffset,
            viewportHeightPx = viewportHeightPx(),
            overlayHeightPx = root.height.takeIf { it > 0 } ?: dp(100),
            minTopPx = dp(24),
            minBottomMarginPx = dp(24),
        )
        if (lp.y != clampedY) {
            lp.y = clampedY
            updateWindowLayout(root, lp)
        }
        lyricsCanvasView?.requestLayout()
        lyricsCanvasView?.invalidate()
    }

    private fun viewportHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { windowManager.currentWindowMetrics.bounds.height() }
                .getOrNull()
                ?.takeIf { it > 0 }
                ?.let { return it }
        }
        return resources.displayMetrics.heightPixels.coerceAtLeast(dp(320))
    }

    private fun attachOverlayWindow(): Boolean {
        val settings = GoMusicApp.instance.repository.settings.value
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }

        val app = GoMusicApp.instance
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        header.addView(TextView(this).apply {
            text = "桌面歌词"
            setTextColor(0xDDFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val btnSecMode = createToolbarButton("译", "切换第二行内容（译/音/全/下句）") {
            app.repository.updateSettings { st ->
                val nextMode = when (st.desktopLyricsSecondaryMode) {
                    LyricSecondaryMode.TRANSLATION -> LyricSecondaryMode.ROMAJI
                    LyricSecondaryMode.ROMAJI -> LyricSecondaryMode.BOTH
                    LyricSecondaryMode.BOTH -> LyricSecondaryMode.OFF
                    LyricSecondaryMode.OFF -> LyricSecondaryMode.TRANSLATION
                }
                st.copy(
                    desktopLyricsShowTranslation = true,
                    desktopLyricsSecondaryMode = nextMode,
                )
            }
        }
        secondaryModeBtn = btnSecMode
        header.addView(btnSecMode, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(createToolbarButton("×", "关闭桌面歌词") { setEnabled(this, enabled = false) },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        val canvasView = FloatingKaraokeView(this)
        root.addView(canvasView, LinearLayout.LayoutParams(-1, -2))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val playbackRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val appearanceRow = LinearLayout(this).apply { gravity = Gravity.CENTER }

        val btnLock = createToolbarButton("锁定", "锁定桌面歌词") {
            app.repository.updateSettings { it.copy(desktopLyricsLocked = true) }
        }
        val btnPrev = createToolbarButton("⏮︎", "上一首") { app.playerController.playPrevious() }
        val btnPlay = createToolbarButton("▶︎", "播放或暂停") { app.playerController.togglePlayPause() }
        val btnNext = createToolbarButton("⏭︎", "下一首") { app.playerController.playNext() }
        val btnTwoLine = createToolbarButton("双行", "切换歌词双行或单行显示") {
            app.repository.updateSettings { st ->
                st.copy(desktopLyricsShowTranslation = !st.desktopLyricsShowTranslation)
            }
        }
        playPauseBtn = btnPlay
        twoLineBtn = btnTwoLine
        listOf(btnLock, btnPrev, btnPlay, btnNext, btnTwoLine).forEach {
            playbackRow.addView(it, LinearLayout.LayoutParams(0, dp(48), 1f))
        }

        PRESET_COLORS.forEach { (name, color) ->
            val swatch = createToolbarButton("", name) {
                app.repository.updateSettings { it.copy(desktopLyricsColor = color) }
            }
            colorButtons += color to swatch
            val swatchCell = android.widget.FrameLayout(this)
            swatchCell.addView(swatch, android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            // Keep the whole cell tappable, including the space between swatches.
            swatchCell.setOnClickListener { swatch.performClick() }
            appearanceRow.addView(swatchCell, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        fun resizeLyrics(delta: Int) = app.repository.updateSettings {
            it.copy(desktopLyricsFontSizeSp = (it.desktopLyricsFontSizeSp + delta).coerceIn(14, 32))
        }
        appearanceRow.addView(createToolbarButton("T+", "增大歌词字号") { resizeLyrics(2) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        appearanceRow.addView(createToolbarButton("T−", "缩小歌词字号") { resizeLyrics(-2) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        bar.addView(playbackRow, LinearLayout.LayoutParams(-1, -2))
        bar.addView(appearanceRow, LinearLayout.LayoutParams(-1, -2))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        // Touch listener for tap-to-toggle-toolbar & smooth vertical dragging
        var downRawY = 0f
        var startY = 0
        var dragged = false
        canvasView.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    startY = lp.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - downRawY).toInt()
                    if (!dragged && abs(dy) > touchSlop) {
                        dragged = true
                    }
                    if (dragged) {
                        lp.y = clampOverlayYOffset(
                            savedY = startY + dy,
                            viewportHeightPx = viewportHeightPx(),
                            overlayHeightPx = root.height.takeIf { it > 0 } ?: dp(100),
                            minTopPx = dp(24),
                            minBottomMarginPx = dp(24),
                        )
                        updateWindowLayout(root, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) {
                        GoMusicApp.instance.repository.updateSettings { it.copy(desktopLyricsYOffset = lp.y) }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        setControlsVisible(!isControlsVisible)
                    }
                    true
                }
                else -> false
            }
        }

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val hiddenNow = !shouldShowOverlayWindow(appInForeground)
        val initialFlags = computeWindowFlags(settings.desktopLyricsLocked, hiddenInApp = hiddenNow)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            initialFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            alpha = windowAlpha(settings.desktopLyricsLocked, hiddenInApp = hiddenNow)
            x = 0
            y = clampOverlayYOffset(
                savedY = settings.desktopLyricsYOffset,
                viewportHeightPx = viewportHeightPx(),
                overlayHeightPx = dp(100),
                minTopPx = dp(24),
                minBottomMarginPx = dp(24),
            )
        }

        rootContainer = root
        controlBar = bar
        lyricsCanvasView = canvasView
        layoutParams = params
        isLocked = settings.desktopLyricsLocked
        isHiddenInApp = hiddenNow
        root.visibility = if (hiddenNow) View.GONE else View.VISIBLE
        controlHeader = header
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (rootContainer === view) {
                    uiHandler.removeCallbacks(attachTimeout)
                    _overlayState.value = LyricsOverlayState.ATTACHED
                    GoMusicApp.instance.playerController.setDesktopLyricsHighFrequency(!isHiddenInApp)
                    com.gomusicdl.android.data.DiagnosticLogger.info("DesktopLyrics", "Overlay window attached (hiddenInApp=$isHiddenInApp)")
                }
            }

            override fun onViewDetachedFromWindow(view: View) {
                if (rootContainer === view) {
                    _overlayState.value = LyricsOverlayState.DETACHED
                    GoMusicApp.instance.playerController.setDesktopLyricsHighFrequency(false)
                    com.gomusicdl.android.data.DiagnosticLogger.info("DesktopLyrics", "Overlay window detached")
                    uiHandler.post { if (rootContainer === view) detachOverlayWindow() }
                }
            }
        })
        runCatching { windowManager.addView(root, params) }.onFailure {
            failOverlay("addView: ${it.javaClass.simpleName}")
            return false
        }
        if (!root.isAttachedToWindow) uiHandler.postDelayed(attachTimeout, 2_500L)
        updateLockedNotification(settings.desktopLyricsLocked)
        return true
    }

    private fun createToolbarButton(label: String, description: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            contentDescription = description
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setOnClickListener {
                onClick()
                if (isControlsVisible) scheduleAutoHideControls()
            }
        }
    }

    private fun windowAlpha(locked: Boolean, hiddenInApp: Boolean = false): Float = when {
        hiddenInApp -> 0f
        locked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            getSystemService(android.hardware.input.InputManager::class.java).maximumObscuringOpacityForTouch
        else -> 1f
    }

    private fun setControlsVisible(visible: Boolean) {
        isControlsVisible = visible && !isLocked && !isHiddenInApp
        val visibility = if (isControlsVisible) View.VISIBLE else View.GONE
        controlHeader?.visibility = visibility
        controlBar?.visibility = visibility
        rootContainer?.background = if (isControlsVisible) {
            GradientDrawable().apply {
                setColor(0x9920232D.toInt())
                cornerRadius = dp(16).toFloat()
            }
        } else null
        if (isControlsVisible) {
            scheduleAutoHideControls()
        } else {
            uiHandler.removeCallbacks(autoHideControlsRunnable)
        }
    }

    private fun scheduleAutoHideControls() {
        uiHandler.removeCallbacks(autoHideControlsRunnable)
        uiHandler.postDelayed(autoHideControlsRunnable, 6500L)
    }

    private fun applySettings(settings: AppSettings) {
        val root = rootContainer ?: return
        val lp = layoutParams ?: return
        var layoutChanged = false

        if (isLocked != settings.desktopLyricsLocked) {
            isLocked = settings.desktopLyricsLocked
            lp.flags = computeWindowFlags(isLocked, hiddenInApp = isHiddenInApp)
            lp.alpha = windowAlpha(isLocked, hiddenInApp = isHiddenInApp)
            layoutChanged = true
            if (isLocked) setControlsVisible(false)
            updateLockedNotification(isLocked)
        }

        if (abs(lp.y - settings.desktopLyricsYOffset) > dp(2) && !isControlsVisible) {
            val targetY = clampOverlayYOffset(
                savedY = settings.desktopLyricsYOffset,
                viewportHeightPx = viewportHeightPx(),
                overlayHeightPx = root.height.takeIf { it > 0 } ?: dp(100),
                minTopPx = dp(24),
                minBottomMarginPx = dp(24),
            )
            if (lp.y != targetY) {
                lp.y = targetY
                layoutChanged = true
            }
        }

        if (layoutChanged) {
            if (!updateWindowLayout(root, lp)) return
        }

        if (selectedColor != settings.desktopLyricsColor) {
            selectedColor = settings.desktopLyricsColor
            colorButtons.forEach { (color, button) ->
                val selected = color == settings.desktopLyricsColor
                button.isSelected = selected
                button.text = if (selected) "✓" else ""
                button.setTextColor(if (Color.luminance(color.toInt()) > 0.45) Color.BLACK else Color.WHITE)
                button.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color.toInt())
                    if (selected) setStroke(dp(2), Color.WHITE)
                }
            }
        }
        val twoLineEnabled = settings.desktopLyricsShowTranslation
        twoLineBtn?.let { btn ->
            val label = if (twoLineEnabled) "双行" else "单行"
            if (btn.text != label) btn.text = label
        }
        secondaryModeBtn?.let { btn ->
            btn.visibility = if (twoLineEnabled) View.VISIBLE else View.GONE
            val label = when (settings.desktopLyricsSecondaryMode) {
                LyricSecondaryMode.OFF -> "下句"
                LyricSecondaryMode.TRANSLATION -> "译"
                LyricSecondaryMode.ROMAJI -> "音"
                LyricSecondaryMode.BOTH -> "全"
            }
            if (btn.text != label) btn.text = label
        }
        lyricsCanvasView?.updateAppearance(
            fontSizeSp = settings.desktopLyricsFontSizeSp,
            highlightColor = settings.desktopLyricsColor.toInt(),
            highlightMode = settings.lyricHighlightMode,
            showSecondLine = twoLineEnabled,
        )
    }

    private fun updateWindowLayout(root: View, params: WindowManager.LayoutParams): Boolean =
        runCatching { windowManager.updateViewLayout(root, params) }.onFailure {
            failOverlay("updateViewLayout: ${it.javaClass.simpleName}")
        }.isSuccess

    private fun failOverlay(reason: String) {
        Log.w("DesktopLyrics", reason)
        com.gomusicdl.android.data.DiagnosticLogger.warn("DesktopLyrics", "Overlay failed: $reason")
        _overlayState.value = LyricsOverlayState.FAILED
        detachOverlayWindow()
        stopSelf()
    }

    private fun applyPlayback(playback: PlaybackUiState, settings: AppSettings) {
        val playbackGlyph = if (playback.playRequested) "⏸︎" else "▶︎"
        playPauseBtn?.takeIf { it.text != playbackGlyph }?.apply {
            text = playbackGlyph
            contentDescription = if (playback.playRequested) "暂停" else "播放"
        }
        // Avoid pointless off-screen canvas invalidations while display is asleep or hidden in-app.
        if (isHiddenInApp || powerManager?.isInteractive == false) return

        val song = playback.currentSong
        if (song == null) {
            lyricsCanvasView?.updateLyricState(
                activeLine = null,
                fallbackPrimary = "${settings.effectiveAppName} · 暂无播放曲目",
                secondaryText = "点击歌词可拖动位置或展开控制栏",
                positionMs = 0L,
            )
            return
        }

        val lines = playback.lyrics.lines
        val effectivePos = playback.effectiveLyricPositionMs
        val twoLineEnabled = settings.desktopLyricsShowTranslation
        val secMode = settings.desktopLyricsSecondaryMode
        if (lines.isEmpty() || !playback.lyrics.isTimed) {
            val subFallback = when {
                !twoLineEnabled -> ""
                lines.isNotEmpty() && !playback.lyrics.isTimed -> song.artist.ifBlank {
                    if (song.source == MusicSource.PODCAST.id) "节目导读 · 无逐句时间轴" else "纯文本歌词 · 无逐句时间轴"
                }
                else -> song.artist.ifBlank { "暂无同步歌词" }
            }
            lyricsCanvasView?.updateLyricState(
                activeLine = null,
                fallbackPrimary = song.name,
                secondaryText = subFallback,
                positionMs = effectivePos,
            )
            return
        }

        val idx = playback.lyrics.activeLineIndex(effectivePos)
        val activeLine = if (idx in lines.indices) lines[idx] else lines.first()
        val nextLineText = lines.getOrNull(if (idx < 0) 1 else idx + 1)?.text.orEmpty()
        val secondary = resolveDesktopSecondaryLine(
            twoLineEnabled = twoLineEnabled,
            mode = secMode,
            activeLine = activeLine,
            nextLineText = nextLineText,
        )

        lyricsCanvasView?.updateLyricState(
            activeLine = activeLine,
            fallbackPrimary = activeLine.text,
            secondaryText = secondary,
            positionMs = effectivePos,
        )
    }

    /**
     * Lock state lives on the system media card and the overlay toolbar, so no extra ongoing
     * notification is posted; cancelling here also clears one left by old versions.
     */
    private fun updateLockedNotification(locked: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.cancel(LOCK_NOTIFICATION_ID) }
    }

    override fun onDestroy() {
        DiagnosticLogger.info(
            "DesktopLyrics",
            "Service onDestroy (overlayState=${_overlayState.value})",
        )
        if (activeInstance === this) activeInstance = null
        cancelSyncStartTimeout()
        runCatching { unregisterReceiver(screenWakeReceiver) }
        runCatching { getSystemService(AppOpsManager::class.java).stopWatchingMode(overlayPermissionListener) }
        uiHandler.removeCallbacksAndMessages(null)
        collectJob?.cancel()
        scope.cancel()
        GoMusicApp.instance.playerController.setDesktopLyricsHighFrequency(false)
        updateLockedNotification(false)
        detachOverlayWindow()
        super.onDestroy()
    }

    private fun detachOverlayWindow() {
        uiHandler.removeCallbacks(autoHideControlsRunnable)
        uiHandler.removeCallbacks(attachTimeout)
        val oldRoot = rootContainer
        rootContainer = null
        if (_overlayState.value != LyricsOverlayState.FAILED) _overlayState.value = LyricsOverlayState.DETACHED
        GoMusicApp.instance.playerController.setDesktopLyricsHighFrequency(false)
        oldRoot?.takeIf { it.parent != null }?.let { runCatching { windowManager.removeViewImmediate(it) } }
        controlHeader = null
        controlBar = null
        colorButtons.clear()
        playPauseBtn = null
        twoLineBtn = null
        secondaryModeBtn = null
        lyricsCanvasView = null
        layoutParams = null
        selectedColor = null
        isControlsVisible = false
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()

    companion object {
        private const val LOCK_CHANNEL_ID = "go_music_dl_desktop_lyrics"
        private const val LOCK_NOTIFICATION_ID = 4109
        private const val ACTION_UNLOCK = "com.gomusicdl.android.ACTION_UNLOCK_DESKTOP_LYRICS"
        private const val ACTION_CLOSE = "com.gomusicdl.android.ACTION_CLOSE_DESKTOP_LYRICS"
        private const val EXTRA_SHOW_CONTROLS = "show_controls"
        private const val START_SERVICE_WATCHDOG_MS = 3_500L

        private val _overlayState = MutableStateFlow(LyricsOverlayState.DETACHED)
        internal val overlayState = _overlayState.asStateFlow()

        @Volatile
        private var activeInstance: DesktopLyricsService? = null

        @Volatile
        private var appInForeground: Boolean = false

        internal fun shouldShowOverlayWindow(inForeground: Boolean): Boolean = !inForeground

        internal fun computeWindowFlags(locked: Boolean, hiddenInApp: Boolean = false): Int {
            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (locked || hiddenInApp) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            return flags
        }

        fun setAppInForeground(context: Context, inForeground: Boolean) {
            appInForeground = inForeground
            val live = activeInstance
            if (live != null) {
                mainHandler.post { live.applyForegroundVisibility() }
            }
            if (!inForeground) {
                restoreIfRequested(context)
            }
        }

        @Volatile
        internal var backgroundAttachHook: ((showControls: Boolean) -> Boolean)? = null

        @Volatile
        internal var backgroundUnbindHook: (() -> Unit)? = null

        private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
        private val syncStartTimeout = Runnable {
            if (_overlayState.value == LyricsOverlayState.STARTING) {
                DiagnosticLogger.warn("DesktopLyrics", "Overlay start timed out before service attached")
                _overlayState.value = LyricsOverlayState.FAILED
            }
        }

        private fun armSyncStartTimeout() {
            runCatching {
                mainHandler.removeCallbacks(syncStartTimeout)
                mainHandler.postDelayed(syncStartTimeout, START_SERVICE_WATCHDOG_MS)
            }
        }

        private fun cancelSyncStartTimeout() {
            runCatching { mainHandler.removeCallbacks(syncStartTimeout) }
        }

        /**
         * Clamps saved overlay Y coordinate into the visible display viewport so portrait->landscape
         * rotation or foldable screen transitions never push desktop lyrics off-screen.
         */
        internal fun clampOverlayYOffset(
            savedY: Int,
            viewportHeightPx: Int,
            overlayHeightPx: Int,
            minTopPx: Int,
            minBottomMarginPx: Int,
        ): Int {
            val safeMinTop = minTopPx.coerceAtLeast(0)
            val maxY = (viewportHeightPx - overlayHeightPx.coerceAtLeast(0) - minBottomMarginPx.coerceAtLeast(0))
                .coerceAtLeast(safeMinTop)
            return savedY.coerceIn(safeMinTop, maxY)
        }

        internal fun resolveDesktopSecondaryLine(
            twoLineEnabled: Boolean,
            mode: LyricSecondaryMode,
            activeLine: LyricLine,
            nextLineText: String,
        ): String {
            if (!twoLineEnabled) return ""
            return when (mode) {
                LyricSecondaryMode.OFF -> nextLineText
                LyricSecondaryMode.TRANSLATION -> activeLine.translation.ifBlank {
                    activeLine.romaji.ifBlank { nextLineText }
                }
                LyricSecondaryMode.ROMAJI -> activeLine.romaji.ifBlank {
                    activeLine.translation.ifBlank { nextLineText }
                }
                LyricSecondaryMode.BOTH -> when {
                    activeLine.romaji.isNotBlank() && activeLine.translation.isNotBlank() ->
                        "${activeLine.romaji} · ${activeLine.translation}"
                    activeLine.romaji.isNotBlank() -> activeLine.romaji
                    activeLine.translation.isNotBlank() -> activeLine.translation
                    else -> nextLineText
                }
            }
        }

        internal fun restoreIfRequested(context: Context, retryFailed: Boolean = false) {
            val app = context.applicationContext as GoMusicApp
            if ((overlayState.value.canRestore || retryFailed && overlayState.value == LyricsOverlayState.FAILED) &&
                app.repository.settings.value.desktopLyricsEnabled
            ) {
                if (Settings.canDrawOverlays(context)) sync(context, enabled = true)
                else setEnabled(context, enabled = false)
            }
        }

        /** Stops only the running overlay window without altering the user's saved preference. */
        internal fun hideTemporarily(context: Context) {
            sync(context, enabled = false)
        }

        val PRESET_COLORS: List<Pair<String, Long>> = listOf(
            "网易红" to 0xFFEF4444L,
            "晴空蓝" to 0xFF38BDF8L,
            "翡翠绿" to 0xFF22C55EL,
            "琥珀金" to 0xFFFACC15L,
            "魅惑紫" to 0xFFC084FCL,
            "纯净白" to 0xFFFFFFFFL,
        )

        fun setEnabled(
            context: Context,
            enabled: Boolean,
            showControls: Boolean = false,
            resetCardCycle: Boolean = false,
        ): Boolean {
            if (enabled && !Settings.canDrawOverlays(context)) return false
            val repository = (context.applicationContext as GoMusicApp).repository
            when {
                !enabled -> repository.setDesktopLyricsCardStep(DesktopLyricsCardStep.HIDDEN)
                resetCardCycle -> repository.setDesktopLyricsCardStep(DesktopLyricsCardStep.SHOWN)
                else -> repository.updateSettings { it.copy(desktopLyricsEnabled = true) }
            }
            return sync(context, enabled, showControls)
        }

        private fun sync(context: Context, enabled: Boolean, showControls: Boolean = false): Boolean {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, DesktopLyricsService::class.java).putExtra(EXTRA_SHOW_CONTROLS, showControls)
            if (!enabled) {
                cancelSyncStartTimeout()
                activeInstance?.let { svc ->
                    mainHandler.post { svc.hideOverlayTemporarily() }
                }
                backgroundUnbindHook?.invoke()
                val stopped = runCatching { appCtx.stopService(intent) }.getOrDefault(false)
                if (!stopped && _overlayState.value != LyricsOverlayState.ATTACHED) {
                    _overlayState.value = LyricsOverlayState.DETACHED
                }
                return true
            }
            val current = _overlayState.value
            if (current == LyricsOverlayState.STARTING || current == LyricsOverlayState.ATTACHED && !showControls) return true
            if (current != LyricsOverlayState.ATTACHED) {
                _overlayState.value = LyricsOverlayState.STARTING
                armSyncStartTimeout()
            }
            // Fast path 1: service already live in process (avoids background startService restrictions)
            val live = activeInstance
            if (live != null) {
                mainHandler.post { live.activateOverlay(showControls = showControls) }
                return true
            }
            // Fast path 2: bind via foreground MusicPlaybackService (allowed from deep background on Android 12+)
            if (backgroundAttachHook?.invoke(showControls) == true) {
                return true
            }
            // Standard foreground-activity fallback: startService directly
            val started = runCatching { appCtx.startService(intent) != null }.onFailure { err ->
                DiagnosticLogger.warn("DesktopLyrics", "startService blocked/failed: ${err.javaClass.simpleName}: ${err.message.orEmpty()}")
            }.getOrDefault(false)
            if (!started && current != LyricsOverlayState.ATTACHED) {
                cancelSyncStartTimeout()
                _overlayState.value = LyricsOverlayState.FAILED
            }
            return started || current == LyricsOverlayState.ATTACHED
        }
    }
}

/**
 * Custom hardware-accelerated Canvas View rendering NetEase-style stroked karaoke lyrics
 * with pixel-accurate horizontal sweep and automatic panning for long lines.
 */
private class FloatingKaraokeView(context: Context) : View(context) {

    private var activeLine: LyricLine? = null
    private var primaryText: String = runCatching {
        GoMusicApp.instance.repository.settings.value.effectiveAppName
    }.getOrDefault("Go Music")
    private var secondaryText: String = ""
    private var positionMs: Long = 0L

    private var fontSizeSp: Int = 20
    private var highlightColor: Int = 0xFFEF4444.toInt()
    private var highlightMode = LyricHighlightMode.AUTO
    private var showSecondLine: Boolean = true

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = 0xCC0B0E14.toInt()
        typeface = Typeface.DEFAULT_BOLD
    }

    private val baseFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFF8FAFC.toInt()
        typeface = Typeface.DEFAULT_BOLD
    }

    private val highlightFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = highlightColor
        typeface = Typeface.DEFAULT_BOLD
    }

    private val subStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = 0xBA0B0E14.toInt()
        typeface = Typeface.DEFAULT
    }

    private val subFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xE6E2E8F0.toInt()
        typeface = Typeface.DEFAULT
    }

    init {
        applySizes()
    }

    fun updateAppearance(fontSizeSp: Int, highlightColor: Int, highlightMode: LyricHighlightMode, showSecondLine: Boolean) {
        val sizeChanged = this.fontSizeSp != fontSizeSp || this.showSecondLine != showSecondLine
        this.fontSizeSp = fontSizeSp
        this.highlightColor = highlightColor
        this.highlightMode = highlightMode
        this.showSecondLine = showSecondLine
        highlightFillPaint.color = highlightColor
        if (sizeChanged) {
            applySizes()
            requestLayout()
        }
        invalidate()
    }

    fun updateLyricState(
        activeLine: LyricLine?,
        fallbackPrimary: String,
        secondaryText: String,
        positionMs: Long,
    ) {
        val hadSecond = this.secondaryText.isNotBlank()
        val hasSecond = secondaryText.isNotBlank()
        this.activeLine = activeLine
        this.primaryText = fallbackPrimary
        this.secondaryText = secondaryText
        this.positionMs = positionMs
        if (hadSecond != hasSecond) {
            requestLayout()
        }
        invalidate()
    }

    private fun applySizes() {
        val mainPx = sp(fontSizeSp.toFloat())
        val subPx = sp((fontSizeSp - 5).coerceAtLeast(12).toFloat())
        val mainStroke = dp(3.5f)
        val subStroke = dp(2.4f)

        strokePaint.textSize = mainPx
        strokePaint.strokeWidth = mainStroke
        baseFillPaint.textSize = mainPx
        highlightFillPaint.textSize = mainPx

        subStrokePaint.textSize = subPx
        subStrokePaint.strokeWidth = subStroke
        subFillPaint.textSize = subPx
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(resources.displayMetrics.widthPixels - dp(24f).toInt())
        val mainFm = baseFillPaint.fontMetrics
        val mainH = (mainFm.descent - mainFm.ascent)
        val subFm = subFillPaint.fontMetrics
        val subH = if (showSecondLine && secondaryText.isNotBlank()) (subFm.descent - subFm.ascent) + dp(4f) else 0f
        val totalH = (mainH + subH + dp(12f)).toInt().coerceAtLeast(dp(40f).toInt())
        setMeasuredDimension(w, totalH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val text = primaryText.ifBlank { return }
        val viewW = width.toFloat()
        val padH = dp(10f)
        val availW = (viewW - padH * 2f).coerceAtLeast(1f)

        val mainFm = baseFillPaint.fontMetrics
        val mainBaseline = dp(6f) - mainFm.ascent
        val textW = baseFillPaint.measureText(text)

        val karaokeLine = activeLine?.takeIf { highlightMode.effectiveFor(it) == LyricHighlightMode.WORD }
        val sungPx = karaokeLine?.let { computeSungWidthPx(it, textW) } ?: textW

        // Center horizontally when it fits; otherwise smoothly follow the karaoke cursor
        val startX = if (textW <= availW) {
            (viewW - textW) / 2f
        } else {
            val targetScroll = (sungPx - availW * 0.55f).coerceIn(0f, textW - availW)
            padH - targetScroll
        }

        // 1. Draw crisp dark outline for readability on any wallpaper / app background
        canvas.drawText(text, startX, mainBaseline, strokePaint)

        // 2. Draw main line (karaoke left/right sweep or solid highlight)
        if (karaokeLine != null) {
            canvas.drawText(text, startX, mainBaseline, baseFillPaint)
            val clipRight = (startX + sungPx).coerceIn(0f, viewW)
            if (clipRight > startX) {
                canvas.save()
                canvas.clipRect(startX.coerceAtLeast(0f), 0f, clipRight, mainBaseline + mainFm.descent + dp(4f))
                canvas.drawText(text, startX, mainBaseline, highlightFillPaint)
                canvas.restore()
            }
        } else {
            canvas.drawText(text, startX, mainBaseline, highlightFillPaint)
        }

        // 3. Draw translation or next-line preview underneath
        if (showSecondLine && secondaryText.isNotBlank()) {
            val subFm = subFillPaint.fontMetrics
            val subBaseline = mainBaseline + mainFm.descent + dp(4f) - subFm.ascent
            val subW = subFillPaint.measureText(secondaryText)
            val subX = if (subW <= availW) (viewW - subW) / 2f else padH
            canvas.drawText(secondaryText, subX, subBaseline, subStrokePaint)
            canvas.drawText(secondaryText, subX, subBaseline, subFillPaint)
        }
    }

    private fun computeSungWidthPx(line: LyricLine, fullWidth: Float): Float {
        if (line.words.isEmpty()) return fullWidth
        var acc = 0f
        for (w in line.words) {
            val ww = baseFillPaint.measureText(w.text)
            when {
                positionMs >= w.endMs -> acc += ww
                positionMs <= w.startMs -> break
                else -> {
                    val dur = (w.endMs - w.startMs).coerceAtLeast(1L)
                    val frac = ((positionMs - w.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    acc += ww * frac
                    break
                }
            }
        }
        return acc.coerceIn(0f, fullWidth)
    }

    private fun dp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v,
        resources.displayMetrics,
    )

    private fun sp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        v,
        resources.displayMetrics,
    )
}
