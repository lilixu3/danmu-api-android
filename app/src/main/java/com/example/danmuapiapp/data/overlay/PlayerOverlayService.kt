package com.example.danmuapiapp.data.overlay

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.View
import android.graphics.Point
import com.example.danmuapiapp.data.repository.runCatchingCancellable
import com.example.danmuapiapp.data.util.AppAppearancePrefs
import com.example.danmuapiapp.domain.model.NightModePreference
import com.example.danmuapiapp.xposed.OverlayPanelState
import com.example.danmuapiapp.xposed.PlayerOverlayControls
import kotlinx.coroutines.*

class PlayerOverlayService : NotificationListenerService(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var polling: Job? = null
    private var loading: Job? = null
    private var matchTracker = OverlayMatchTracker()
    private var current: EpisodeQuery? = null
    private var cached: Pair<EpisodeQuery, OverlayEpisode>? = null
    private var retryAt = 0L
    private var retryDelay = 2000L
    private var lastClockAt = 0L
    private var layer: PlayerDanmuView? = null
    private lateinit var windowContext: Context
    private lateinit var windows: WindowManager

    private var controls: PlayerOverlayControls? = null
    private val visit = OverlayVisit()
    private var controlsEligible = false
    private var buttonVisibility = OverlayButtonVisibility()
    private var mode = OverlayMode.Whitelist
    private var videoActive = false
    private var announcedLoading: EpisodeQuery? = null
    private var announcedSuccess: EpisodeQuery? = null
    private var display = OverlayDisplaySettings()
    private var selected: OverlayChoice? = null
    private var manualTimeline: ManualDanmuTimeline? = null
    private var offsetMs = 0
    private var lastClock: VideoClock? = null
    private var panelStatus = "等待播放器开始播放"

    private fun refreshControls() {
        if (!controlsEligible || visit.controlsHidden) return
        val pkg = visit.pkg ?: return
        controls?.update(
            OverlayPanelState(panelStatus, display, offsetMs, appUsesDarkTheme(), pkg, current?.takeIf { it.pkg == pkg },
                selected, manualTimeline?.localClock),
            videoActive,
            showButton = buttonVisibility.shows(mode, pkg)
        )
    }

    private fun appUsesDarkTheme(): Boolean = when (AppAppearancePrefs.readNightMode(
        getSharedPreferences(AppAppearancePrefs.PREFS_UI_LEGACY, MODE_PRIVATE)
    )) {
        NightModePreference.Dark -> true
        NightModePreference.Light -> false
        NightModePreference.FollowSystem -> resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }

    private fun selectEpisode(panel: OverlayPanelState, choice: OverlayChoice?): Boolean {
        if (!controlsEligible || visit.controlsHidden || visit.pkg != panel.pkg || panel.query != current ||
            !buttonVisibility.shows(mode, panel.pkg) || !OverlayPreferences.read(this).allows(panel.pkg)) return false
        if (choice == selected && cached?.first == current && cached != null && manualTimeline != null) return true
        val key = current ?: EpisodeQuery(panel.pkg, "")
        if (key.title.isNotEmpty()) OverlayPreferences.saveChoice(this, key, choice)
        else offsetMs = 0
        loading?.cancel()
        loading = null
        cached = null
        removeWindow()
        current = key.takeIf { it.title.isNotEmpty() || choice != null }
        selected = choice
        manualTimeline = choice?.let { ManualDanmuTimeline() }
        lastClock = null
        announcedLoading = null
        announcedSuccess = null
        retryAt = 0
        retryDelay = 2000
        panelStatus = if (current == null) "等待播放器提供剧名" else "准备加载弹幕"
        if (choice != null) load(key, choice)
        refreshControls()
        return true
    }

    private fun announce(key: EpisodeQuery, success: Boolean, message: String) {
        if (!controlsEligible || (!videoActive && manualTimeline == null) || visit.controlsHidden || visit.pkg != key.pkg) return
        if (success) {
            if (announcedSuccess == key) return
            announcedSuccess = key
        } else {
            if (announcedLoading == key) return
            announcedLoading = key
        }
        refreshControls()
        controls?.announce(message, success)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        OverlayStatus.connected.value = true
        windowContext = if (Build.VERSION.SDK_INT >= 30) {
            val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
        windows = windowContext.getSystemService(WindowManager::class.java)
        controls?.dismiss()
        controls = PlayerOverlayControls(windowContext, windows,
            changeDisplay = { pkg, setting, direction ->
                if (visit.pkg == pkg && controlsEligible) OverlayPreferences.adjustDisplay(this, pkg, setting, direction)
            },
            resetDisplay = { pkg ->
                if (visit.pkg == pkg && controlsEligible) OverlayPreferences.resetPlayerDisplay(this, pkg)
            },
            changeOffset = { ms -> current?.let {
                if (it.title.isNotBlank()) OverlayPreferences.saveOffset(this, it, ms) else offsetMs = ms
            } },
            changeClock = { clock ->
                if (manualTimeline?.localClock?.speed == clock.speed) layer?.visibility = View.INVISIBLE
                manualTimeline?.adjust(clock)
                refreshControls()
            },
            hideForVisit = {
                visit.hideControls()
                controls?.dismiss()
            },
            match = ::selectEpisode)
        OverlayPreferences.prefs(this).registerOnSharedPreferenceChangeListener(this)
        restart()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (key == OverlayPreferences.HIDDEN_BUTTONS_KEY || key == OverlayPreferences.BLACKLIST_BUTTON_KEY) {
            buttonVisibility = OverlayPreferences.buttonVisibility(this)
            refreshControls()
            return
        }
        if (key?.startsWith("match/") == true || key?.startsWith("name/") == true) return
        if (key?.startsWith("style.") == true || key?.startsWith("offset/") == true) {
            display = OverlayPreferences.displaySettings(this, visit.pkg)
            current?.takeIf { it.title.isNotBlank() }?.let { offsetMs = OverlayPreferences.offset(this, it) }
            val data = cached?.takeIf { it.first == current }?.second
            lastClock?.let { clock ->
                if (data != null && current?.pkg == visit.pkg) {
                    layer?.takeIf { it.visibility == View.VISIBLE }
                        ?.show(data.comments, clock, display.style, display.offsetMs + offsetMs)
                }
            }
            refreshControls()
        } else restart()
    }

    private fun restart() {
        stopPolling()
        val config = OverlayPreferences.read(this)
        if (!OverlayPreferences.workMode(this).usesSystemWindow || !config.canWatch) return
        buttonVisibility = OverlayPreferences.buttonVisibility(this)
        mode = config.mode
        polling = scope.launch {
            val reader = OverlayPlaybackReader(this@PlayerOverlayService)
            while (isActive) {
                val sample = withContext(Dispatchers.IO) {
                    runCatchingCancellable {
                        if (OverlayPermissions.read(this@PlayerOverlayService).ready) {
                            reader.read(config)
                        } else OverlaySample(status = "悬浮弹幕等待系统授权")
                    }.getOrElse { OverlaySample(status = "读取播放状态失败（${it.javaClass.simpleName}），正在重试") }
                }
                updateVisit(sample, config.mode)
                val pkg = sample.pkg
                val rateSource = sample.rateSource
                if (pkg != null && rateSource != null) {
                    OverlayStatus.lastRateSync.value = OverlayRateSync(pkg, rateSource)
                }
                update(sample)
                refreshControls()
                val interval = when {
                    sample.pkg == FILMLY && sample.hasMedia -> 150
                    sample.pkg != null -> 350
                    else -> 600
                }
                delay(interval.toLong())
            }
        }
    }

    private fun updateVisit(sample: OverlaySample, mode: OverlayMode) {
        val previousPackage = visit.pkg
        if (visit.observe(sample.pkg, sample.betweenActivities, sample.visitId)) {
            if (visit.pkg != previousPackage) display = OverlayPreferences.displaySettings(this, visit.pkg)
            if (current?.title.isNullOrEmpty() || manualTimeline != null) {
                manualTimeline = null
                if (current != null) {
                    current = null
                    selected = null
                    cached = null
                    loading?.cancel()
                    loading = null
                    offsetMs = 0
                    lastClock = null
                    removeWindow()
                }
            }
            controls?.dismiss()
            announcedLoading = null
            announcedSuccess = null
            panelStatus = "等待播放器开始播放"
        }
        videoActive = sample.videoActive
        controlsEligible = sample.pkg != null && (mode == OverlayMode.Whitelist || sample.hasMedia || manualTimeline != null)
        if (!controlsEligible) controls?.dismiss()
    }

    private fun update(sample: OverlaySample) {
        val now = SystemClock.elapsedRealtime()
        // Keep the pending match through brief gaps within this player. Recreating
        // a MediaSession does not change what the title matcher would request.
        val key = matchTracker.select(current, sample, now)
        if (key != null && current?.adoptsTitle(key) == true && manualTimeline != null) {
            // A late title identifies the same manual request, including while it is downloading.
            OverlayPreferences.saveChoice(this, key, selected)
            cached?.let { cached = key to it.second }
            if (announcedLoading == current) announcedLoading = key
            if (announcedSuccess == current) announcedSuccess = key
            current = key
            offsetMs = OverlayPreferences.offset(this, key)
        } else if (key != current) {
            loading?.cancel()
            loading = null
            removeWindow()
            manualTimeline = null
            selected = key?.let { OverlayPreferences.choice(this, it) }
            current = key
            offsetMs = key?.let { OverlayPreferences.offset(this, it) } ?: 0
            lastClock = null
            announcedLoading = null
            announcedSuccess = null
            retryAt = 0
            retryDelay = 2000
            lastClockAt = 0
        }
        if (sample.status.isNotEmpty() && manualTimeline == null) {
            panelStatus = sample.status
            OverlayStatus.lastResult.value = sample.status
        }
        if (key == null) return
        if (sample.pkg != key.pkg || (sample.query != null && sample.query != key && !key.adoptsTitle(sample.query))) {
            layer?.visibility = View.INVISIBLE
            return
        }
        val episode = cached?.takeIf { it.first == key }?.second
        val clock = if (episode != null && manualTimeline != null) {
            manualTimeline?.sync(sample.clock.takeIf { sample.videoActive }, now, sample.reportedSpeed)
        } else sample.clock
        if (clock != null) {
            lastClockAt = now
            lastClock = clock
        } else if (now - lastClockAt > 1500) layer?.visibility = View.INVISIBLE

        if (!videoActive && manualTimeline == null) layer?.visibility = View.INVISIBLE
        if (episode != null) {
            if (clock != null && (videoActive || manualTimeline != null)) {
                panelStatus = "${episode.label} · ${episode.comments.size} 条弹幕"
                OverlayStatus.lastResult.value = panelStatus
                val detail = if (manualTimeline?.localClock != null) "手动计时，可在面板校准" else episode.label
                announce(key, true, "已加载 ${episode.comments.size} 条弹幕 · $detail")
                showWindow(episode.comments, clock)
            }
            return
        }
        val choice = selected
        if ((!videoActive || sample.query == null) && choice == null) return
        if (loading?.isActive == true || now < retryAt) return
        load(key, choice)
    }

    private fun load(key: EpisodeQuery, choice: OverlayChoice?) {
        val label = choice?.label ?: key.title
        panelStatus = "正在加载弹幕 · $label"
        OverlayStatus.lastResult.value = panelStatus
        announce(key, false, panelStatus)
        loading = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatchingCancellable {
                    OverlayComments.load(this@PlayerOverlayService, key.title, choice).also {
                        check(it.comments.isNotEmpty()) { "已找到剧集，弹幕源暂未返回弹幕" }
                    }
                }
            }
            val target = current ?: return@launch
            if ((target != key && !key.adoptsTitle(target)) || selected != choice ||
                !OverlayPreferences.read(this@PlayerOverlayService).allows(key.pkg)) return@launch
            result.onSuccess {
                cached = target to it
                panelStatus = "${it.label} · ${it.comments.size} 条弹幕"
                OverlayStatus.lastResult.value = panelStatus
                if (manualTimeline == null) announce(target, true, "已加载 ${it.comments.size} 条弹幕 · ${it.label}")
            }.onFailure {
                retryAt = SystemClock.elapsedRealtime() + retryDelay
                val reason = if (it is java.io.IOException) "无法读取本地弹幕 API" else it.message ?: "加载失败"
                panelStatus = "$label · $reason，${retryDelay / 1000} 秒后重试"
                OverlayStatus.lastResult.value = panelStatus
                refreshControls()
                retryDelay = (retryDelay * 2).coerceAtMost(30_000)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun showWindow(comments: List<OverlayComment>, clock: VideoClock) {
        var view = layer
        if (view == null) {
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else WindowManager.LayoutParams.TYPE_PHONE
            val height = if (Build.VERSION.SDK_INT >= 30) windows.maximumWindowMetrics.bounds.height()
                else Point().also { windows.defaultDisplay.getRealSize(it) }.y
            val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, height / 2, type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP
                if (Build.VERSION.SDK_INT >= 30) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    fitInsetsTypes = 0
                } else if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    alpha = getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
                }
            }
            view = PlayerDanmuView(windowContext)
            if (Build.VERSION.SDK_INT < 30) {
                view.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
            if (runCatching { windows.addView(view, params) }.isFailure) {
                OverlayStatus.lastResult.value = "悬浮窗创建失败，请检查显示在其他应用上层权限"
                return
            }
            layer = view
        }
        view.show(comments, clock, display.style, display.offsetMs + offsetMs)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controls?.dismiss()
        removeWindow()
    }

    private fun removeWindow() {
        layer?.let { runCatching { windows.removeViewImmediate(it) } }
        layer = null
    }

    private fun stopPolling() {
        polling?.cancel()
        loading?.cancel()
        polling = null
        OverlayStatus.lastRateSync.value = null
        loading = null
        current = null
        selected = null
        manualTimeline = null
        offsetMs = 0
        matchTracker = OverlayMatchTracker()
        controlsEligible = false
        controls?.dismiss()
        visit.observe(null, false)
        lastClock = null
        announcedLoading = null
        announcedSuccess = null
        cached = null
        retryAt = 0
        removeWindow()
    }

    override fun onListenerDisconnected() {
        OverlayStatus.connected.value = false
        OverlayPreferences.prefs(this).unregisterOnSharedPreferenceChangeListener(this)
        stopPolling()
        super.onListenerDisconnected()
        OverlayStatus.reconnectIfNeeded(this)
    }

    override fun onDestroy() {
        OverlayStatus.connected.value = false
        OverlayPreferences.prefs(this).unregisterOnSharedPreferenceChangeListener(this)
        stopPolling()
        scope.cancel()
        super.onDestroy()
    }
}
