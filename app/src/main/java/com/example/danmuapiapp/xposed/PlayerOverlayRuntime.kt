package com.example.danmuapiapp.xposed

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.danmuapiapp.data.overlay.EpisodeQuery
import com.example.danmuapiapp.data.overlay.FILMLY
import com.example.danmuapiapp.data.overlay.FILMLY_PLAYER_ACTIVITY
import com.example.danmuapiapp.data.overlay.ManualDanmuTimeline
import com.example.danmuapiapp.data.overlay.OverlayChoice
import com.example.danmuapiapp.data.overlay.OverlayComment
import com.example.danmuapiapp.data.overlay.OverlayComments
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.overlay.OverlayStyle
import com.example.danmuapiapp.data.overlay.PlayerDanmuView
import com.example.danmuapiapp.data.overlay.VideoClock
import com.example.danmuapiapp.data.overlay.adoptsTitle
import com.example.danmuapiapp.data.repository.runCatchingCancellable
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

internal object PlayerOverlayRuntime {
    private val main = Handler(Looper.getMainLooper())
    private val instances = WeakHashMap<Activity, PlayerOverlayInstance>()
    private var currentTargetActivity = java.lang.ref.WeakReference<Activity>(null)
    private var filmlyActivity = java.lang.ref.WeakReference<Activity>(null)
    @Volatile private var mediaTitle = ""
    @Volatile private var mediaPosition = 0L
    @Volatile private var mediaUpdatedAt = 0L
    @Volatile private var mediaSpeed = 1f
    @Volatile private var mediaAvailable = false
    @Volatile private var mediaPaused = false
    @Volatile private var filmlyHooksActive = false
    @Volatile private var filmlyPlayerVisible = false
    @Volatile private var filmlyClockSessionId = 0
    @Volatile private var filmlyClockUpdatedAt = 0L
    @Volatile private var targetStopped = false
    @Volatile private var playerAdapterUpdatedAt = 0L
    @Volatile private var activePlayerAdapterId = 0
    private val sessionTitles = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val sessionPlaybacks = java.util.concurrent.ConcurrentHashMap<Int, SessionPlayback>()
    @Volatile private var activeSessionId = 0

    private data class SessionPlayback(
        val position: Long,
        val updatedAt: Long,
        val speed: Float,
        val available: Boolean,
        val paused: Boolean
    )

    @JvmStatic
    fun onMediaMetadata(session: MediaSession?, title: String?) {
        if (targetStopped) return
        val normalized = title?.trim().orEmpty()
        val id = session?.let(System::identityHashCode) ?: 0
        if (normalized.isBlank()) {
            sessionTitles.remove(id)
            if (id != 0 && activeSessionId == id) {
                mediaTitle = ""
                main.post { instances.values.toList().forEach(PlayerOverlayInstance::refresh) }
            }
            return
        }
        sessionTitles[id] = normalized
        if (filmlyHooksActive && !filmlyPlayerVisible) return
        if (playerAdapterUpdatedAt != 0L &&
            SystemClock.elapsedRealtime() - playerAdapterUpdatedAt in 0..1_500) return
        if (id == 0 || activeSessionId == 0 || activeSessionId == id) {
            mediaTitle = normalized
            activeSessionId = id
        }
        main.post { instances.values.toList().forEach(PlayerOverlayInstance::refresh) }
        val playback = sessionPlaybacks[id]
        if (session != null && playback != null) {
            updatePlaybackState(session, playback.position, playback.updatedAt, playback.speed, playback.available,
                fromFilmlyClock = false, paused = playback.paused)
        }
    }

    @JvmStatic
    fun onPlaybackState(session: MediaSession?, position: Long, updatedAt: Long, speed: Float, available: Boolean, paused: Boolean) {
        if (targetStopped) return
        val id = session?.let(System::identityHashCode) ?: 0
        if (id != 0) sessionPlaybacks[id] = SessionPlayback(position, updatedAt, speed, available, paused)
        updatePlaybackState(session, position, updatedAt, speed, available, fromFilmlyClock = false, paused = paused)
    }

    @JvmStatic
    fun onPlayerSample(
        player: Any,
        title: String?,
        position: Long,
        updatedAt: Long,
        speed: Float,
        available: Boolean,
        hasMedia: Boolean,
        paused: Boolean
    ) {
        if (targetStopped || (filmlyHooksActive && !filmlyPlayerVisible)) return
        val normalizedTitle = title?.trim().orEmpty()
        if (!hasMedia) {
            val playerId = System.identityHashCode(player)
            if (activePlayerAdapterId != playerId) return
            activePlayerAdapterId = 0
            clearPlaybackState()
            main.post { instances.values.toList().forEach(PlayerOverlayInstance::refresh) }
            return
        }
        val playerId = System.identityHashCode(player)
        if (available || normalizedTitle.isNotBlank() || activePlayerAdapterId == 0) {
            activePlayerAdapterId = playerId
        } else if (activePlayerAdapterId != playerId) {
            return
        }
        if (normalizedTitle.isNotBlank()) mediaTitle = normalizedTitle
        mediaPosition = position
        mediaUpdatedAt = updatedAt.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        mediaSpeed = speed.takeIf { it.isFinite() }?.coerceIn(0f, 8f) ?: 0f
        mediaAvailable = available
        mediaPaused = paused
        activeSessionId = 0
        playerAdapterUpdatedAt = SystemClock.elapsedRealtime()
        main.post { instances.values.toList().forEach(PlayerOverlayInstance::refresh) }
    }

    private fun updatePlaybackState(
        session: MediaSession?, position: Long, updatedAt: Long, speed: Float, available: Boolean,
        fromFilmlyClock: Boolean, paused: Boolean = false
    ) {
        if (targetStopped) return
        if (filmlyHooksActive && !filmlyPlayerVisible) return
        val id = session?.let(System::identityHashCode) ?: 0
        val title = sessionTitles[id].orEmpty()
        val now = SystemClock.elapsedRealtime()
        if (!fromFilmlyClock && playerAdapterUpdatedAt != 0L &&
            now - playerAdapterUpdatedAt in 0..1_500) return
        if (id != 0) {
            if (available && activeSessionId != 0 && activeSessionId != id &&
                (title.isBlank() || mediaTitle.isNotBlank())) return
            if (!available && activeSessionId != id && !(paused && activeSessionId == 0)) return
            if (!fromFilmlyClock && available && filmlyClockSessionId == id &&
                now - filmlyClockUpdatedAt in 0..1_500) return
            if (fromFilmlyClock) {
                filmlyClockSessionId = id
                filmlyClockUpdatedAt = updatedAt
            } else if (!available && filmlyClockSessionId == id) {
                filmlyClockSessionId = 0
                filmlyClockUpdatedAt = 0L
            }
            activeSessionId = if (available) id else 0
        }
        if (available || title.isNotBlank()) mediaTitle = title
        mediaPosition = position
        mediaUpdatedAt = updatedAt.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        mediaSpeed = speed.takeIf { it.isFinite() }?.coerceIn(0f, 8f) ?: 0f
        mediaAvailable = available
        mediaPaused = paused
        main.post { instances.values.toList().forEach(PlayerOverlayInstance::refresh) }
    }

    @JvmStatic
    fun onFilmlyClock(session: MediaSession, position: Long, updatedAt: Long, speed: Float) {
        updatePlaybackState(session, position, updatedAt, speed, available = true, fromFilmlyClock = true)
    }

    @JvmStatic
    fun prepareActivity(activity: Activity, packageName: String) {
        val previousActivity = currentTargetActivity.get()
        currentTargetActivity = java.lang.ref.WeakReference(activity)
        targetStopped = false
        if (packageName != FILMLY) {
            if (previousActivity != null && previousActivity !== activity) {
                instances.values.toList().forEach {
                    it.pause()
                    it.clearMatch()
                }
                clearPlaybackState(clearSessionTitles = true)
            }
            return
        }
        filmlyHooksActive = true
        val isPlayer = activity.javaClass.name == FILMLY_PLAYER_ACTIVITY
        filmlyPlayerVisible = isPlayer
        val current = filmlyActivity.get()
        if (current !== activity || !isPlayer) {
            instances.values.toList().forEach {
                it.pause()
                it.clearMatch()
            }
            clearPlaybackState(clearSessionTitles = true)
        }
        filmlyActivity = java.lang.ref.WeakReference(activity)
    }

    private fun clearPlaybackState(clearSessionTitles: Boolean = false) {
        mediaTitle = ""
        mediaPosition = 0L
        mediaUpdatedAt = 0L
        mediaSpeed = 0f
        mediaAvailable = false
        mediaPaused = false
        activeSessionId = 0
        filmlyClockSessionId = 0
        filmlyClockUpdatedAt = 0L
        playerAdapterUpdatedAt = 0L
        activePlayerAdapterId = 0
        if (clearSessionTitles) {
            sessionTitles.clear()
            sessionPlaybacks.clear()
        }
    }

    @JvmStatic
    fun attach(
        activity: Activity,
        packageName: String,
        preferences: SharedPreferences?,
        moduleApplicationInfo: ApplicationInfo?
    ) {
        if (preferences == null) return
        main.post {
            if (packageName == FILMLY && activity.javaClass.name != FILMLY_PLAYER_ACTIVITY) {
                if (filmlyActivity.get() !== activity) {
                    instances.values.toList().forEach(PlayerOverlayInstance::pause)
                    clearPlaybackState()
                    filmlyActivity = java.lang.ref.WeakReference(activity)
                }
                instances.remove(activity)?.dispose()
                return@post
            }
            if (!isLsposedOverlayMode(preferences) ||
                !preferences.getBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, false)) {
                instances.remove(activity)?.dispose()
                return@post
            }
            if (activity.window?.decorView == null) return@post
            if (activity.isFinishing || activity.isDestroyed) return@post
            val existing = instances[activity]
            if (existing != null) {
                existing.resume()
            } else {
                PlayerOverlayInstance(activity, packageName, preferences, moduleApplicationInfo).also {
                    instances[activity] = it
                    it.resume()
                }
            }
        }
    }

    @JvmStatic
    fun pause(activity: Activity) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            instances[activity]?.pause()
        } else {
            main.post { instances[activity]?.pause() }
        }
        if (activity.packageName == FILMLY && filmlyActivity.get() === activity) {
            filmlyHooksActive = true
            filmlyPlayerVisible = false
            clearPlaybackState()
        }
    }

    @JvmStatic
    fun stop(activity: Activity) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            instances[activity]?.let {
                it.pause()
                it.clearMatch()
            }
        } else {
            main.post {
                instances[activity]?.let {
                    it.pause()
                    it.clearMatch()
                }
            }
        }
        if (activity.packageName == FILMLY && filmlyActivity.get() === activity) {
            filmlyPlayerVisible = false
            clearPlaybackState()
        } else if (currentTargetActivity.get() === activity) {
            currentTargetActivity.clear()
            targetStopped = true
            clearPlaybackState(clearSessionTitles = true)
        }
    }

    @JvmStatic
    fun detach(activity: Activity) {
        main.post {
            instances.remove(activity)?.dispose()
            if (filmlyActivity.get() === activity) {
                filmlyActivity.clear()
                filmlyHooksActive = true
                filmlyPlayerVisible = false
                clearPlaybackState(clearSessionTitles = true)
            }
            if (currentTargetActivity.get() === activity) {
                currentTargetActivity.clear()
                targetStopped = true
                clearPlaybackState(clearSessionTitles = true)
            }
        }
    }

    internal fun playbackSnapshot(): PlayerPlaybackSnapshot = PlayerPlaybackSnapshot(
        mediaTitle, mediaPosition, mediaUpdatedAt, mediaSpeed, mediaAvailable, mediaPaused
    )
}

internal data class PlayerPlaybackSnapshot(
    val title: String,
    val position: Long,
    val updatedAt: Long,
    val speed: Float,
    val available: Boolean,
    val paused: Boolean = false
) {
    val reportedSpeed get() = if (paused) 0f else speed.takeIf { available }
    val clock get() = reportedSpeed?.takeIf { position >= 0 && (!paused || position > 0) }
        ?.let { VideoClock(position, updatedAt, it) }
}

// Present the module's shared core settings under the names used by the local runtime reader.
internal class OverlayRuntimePreferences(private val remote: SharedPreferences) : SharedPreferences by remote {
    private fun remoteKey(key: String?) = when (key) {
        "port" -> VideoShellInjectionRemoteConfig.KEY_CORE_PORT
        "token" -> VideoShellInjectionRemoteConfig.KEY_CORE_TOKEN
        else -> key
    }

    override fun contains(key: String?) = remote.contains(remoteKey(key))
    override fun getInt(key: String?, defValue: Int) = remote.getInt(remoteKey(key), defValue)
    override fun getString(key: String?, defValue: String?) = remote.getString(remoteKey(key), defValue)
}

private class RemotePreferencesContext(
    base: Context,
    private val remotePreferences: SharedPreferences
) : ContextWrapper(base) {
    private val runtime = OverlayRuntimePreferences(remotePreferences)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        if (name == VideoShellInjectionRemoteConfig.RUNTIME_PREF_GROUP) runtime else super.getSharedPreferences(name, mode)

    fun syncOverlayDisplayDefaults() {
        val localPreferences = super.getSharedPreferences("player_danmu_overlay", Context.MODE_PRIVATE)
        val editor = localPreferences.edit()
        OverlayDisplaySetting.entries.forEach { setting ->
            if (remotePreferences.contains(setting.key)) {
                editor.putInt(setting.key, remotePreferences.getInt(setting.key, setting.default))
            }
        }
        editor.apply()
    }
}

private class OverlayPanelContext(base: Context, private val panelResources: Resources) : ContextWrapper(base) {
    override fun getResources(): Resources = panelResources
}

private class PlayerOverlayInstance(
    private val activity: Activity,
    private val packageName: String,
    private val remotePreferences: SharedPreferences,
    private val moduleApplicationInfo: ApplicationInfo?
) {
    private val context = RemotePreferencesContext(activity, remotePreferences)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = activity.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
    private val root = FrameLayout(activity)
    private val danmu = PlayerDanmuView(activity)
    private val button = TextView(activity)
    private val tip = TextView(activity)
    private val buttonPositionPreferences = activity.getSharedPreferences("player_overlay_button_position", Context.MODE_PRIVATE)
    private var panel: Dialog? = null
    private var panelOwner: OverlayPanelOwner? = null
    private var panelRevision by mutableIntStateOf(0)
    private var comments: List<OverlayComment> = emptyList()
    private var matchQuery: EpisodeQuery? = null
    private var selectedChoice: OverlayChoice? = null
    private var manualTimeline: ManualDanmuTimeline? = null
    private var untitledOffset = 0
    private var matchStatus = ""
    private var active = false
    private var hiddenForVisit = false
    private var buttonExpanded = true
    private var buttonIsLeft = buttonPositionPreferences.getBoolean("edge_v2_left/$packageName", false)
    private var buttonVertical = buttonPositionPreferences.getInt(
        "y/$packageName", remotePreferences.getInt("button_y/$packageName", 500)
    ).coerceIn(0, 1000) / 1000f
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var buttonStartX = 0
    private var buttonStartY = 0
    private var dragged = false
    private var rootWindowAttached = false
    private var buttonWindowAttached = false
    private var playbackWasAvailable = false
    private var tipJob: Job? = null
    private var matchJob: Job? = null
    private val remotePreferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED ||
            key == VideoShellInjectionRemoteConfig.KEY_OVERLAY_WORK_MODE) {
            handler.post { refresh() }
        }
    }
    private var navigateBack: () -> Unit = { closePanel() }
    private val dock = Runnable { setButtonExpanded(false) }
    private val repositionButton = Runnable {
        if (active && buttonWindowAttached) {
            runCatching { windowManager.updateViewLayout(button, buttonLayout(buttonExpanded)) }
        }
    }

    private fun dp(value: Int) = (activity.resources.displayMetrics.density * value).roundToInt()

    init {
        remotePreferences.registerOnSharedPreferenceChangeListener(remotePreferencesListener)
        root.clipChildren = false
        root.clipToPadding = false
        root.isFocusable = false
        root.isClickable = false
        root.setOnApplyWindowInsetsListener { _, insets ->
            danmu.dispatchApplyWindowInsets(insets)
            if (buttonWindowAttached) handler.post(repositionButton)
            insets
        }
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                if (buttonWindowAttached) handler.post(repositionButton)
            }
        }
        root.addView(danmu, FrameLayout.LayoutParams(-1, -1))
        setupButton()
        setupTip()
    }

    fun resume() {
        if (activity.isFinishing || activity.isDestroyed) return
        context.syncOverlayDisplayDefaults()
        attachRootWindow()
        if (!rootWindowAttached) return
        active = true
        root.visibility = View.VISIBLE
        refresh()
    }

    private fun attachRootWindow() {
        if (rootWindowAttached) return
        val token = activity.window?.decorView?.windowToken ?: return
        val layout = android.view.WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.token = token
            gravity = Gravity.TOP or Gravity.LEFT
            softInputMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            title = "DanmuPlayerOverlay:$packageName"
        }
        try {
            windowManager.addView(root, layout)
            rootWindowAttached = true
            root.requestApplyInsets()
        } catch (error: Throwable) {
            Log.w("PlayerOverlay", "Cannot attach overlay window for $packageName", error)
        }
    }

    private fun detachRootWindow() {
        detachButtonWindow()
        if (!rootWindowAttached) return
        runCatching { windowManager.removeViewImmediate(root) }
        rootWindowAttached = false
    }

    private fun attachButtonWindow() {
        if (buttonWindowAttached) {
            button.visibility = View.VISIBLE
            return
        }
        val token = activity.window?.decorView?.windowToken ?: return
        try {
            windowManager.addView(button, buttonLayout(buttonExpanded).apply { this.token = token })
            buttonWindowAttached = true
        } catch (error: Throwable) {
            Log.w("PlayerOverlay", "Cannot attach controls for $packageName", error)
        }
    }

    private fun detachButtonWindow() {
        if (!buttonWindowAttached) return
        runCatching { windowManager.removeViewImmediate(button) }
        buttonWindowAttached = false
    }

    fun pause() {
        active = false
        hiddenForVisit = false
        playbackWasAvailable = false
        handler.removeCallbacks(dock)
        if (manualTimeline != null || matchJob?.isActive == true) clearMatch()
        tipJob?.cancel()
        tip.visibility = View.GONE
        closePanel()
        root.visibility = View.GONE
        button.visibility = View.GONE
        detachButtonWindow()
        danmu.visibility = View.GONE
    }

    fun clearMatch() {
        matchJob?.cancel()
        matchJob = null
        matchQuery = null
        matchStatus = ""
        manualTimeline = null
        untitledOffset = 0
        selectedChoice = null
        comments = emptyList()
        danmu.visibility = View.GONE
    }

    fun dispose() {
        active = false
        remotePreferences.unregisterOnSharedPreferenceChangeListener(remotePreferencesListener)
        handler.removeCallbacks(dock)
        tipJob?.cancel()
        matchJob?.cancel()
        scope.cancel()
        closePanel()
        danmu.visibility = View.GONE
        detachRootWindow()
    }

    fun refresh() {
        if (!active || activity.isFinishing || activity.isDestroyed) return
        if (!isLsposedOverlayMode(remotePreferences) ||
            !remotePreferences.getBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, false)) {
            clearMatch()
            tipJob?.cancel()
            tip.visibility = View.GONE
            closePanel()
            root.visibility = View.GONE
            button.visibility = View.GONE
            detachButtonWindow()
            return
        }
        val playback = PlayerOverlayRuntime.playbackSnapshot()
        if (panel != null) panelRevision++
        val query = playback.title.takeIf(String::isNotBlank)?.let { EpisodeQuery(packageName, it) }
        if (manualTimeline != null && query != null && query != matchQuery) {
            if (matchQuery?.adoptsTitle(query) == true) {
                matchQuery = query
                OverlayPreferences.saveChoice(context, query, selectedChoice)
            } else clearMatch()
        }
        val hasVideo = playback.available || manualTimeline != null
        if (!hasVideo) {
            if (matchJob?.isActive == true) clearMatch()
            tipJob?.cancel()
            tip.visibility = View.GONE
            root.visibility = View.VISIBLE
            danmu.visibility = View.GONE
            showButtonIfAllowed(hasVideo = false, playbackStarted = false)
            playbackWasAvailable = false
            return
        }
        root.visibility = View.VISIBLE
        val playbackStarted = !playbackWasAvailable
        playbackWasAvailable = true
        showButtonIfAllowed(hasVideo = true, playbackStarted = playbackStarted)
        if (manualTimeline == null && query != matchQuery) {
            clearMatch()
            if (query != null) load(query, OverlayPreferences.choice(context, query))
        }
        if (comments.isNotEmpty()) {
            val clock = manualTimeline?.sync(playback.clock, SystemClock.elapsedRealtime(), playback.reportedSpeed) ?: playback.clock
            if (clock == null) {
                danmu.visibility = View.GONE
                return
            }
            val style = OverlayPreferences.displaySettings(context, packageName)
            danmu.show(comments, clock, style.style, style.offsetMs + episodeOffset(matchQuery))
        }
    }

    private fun episodeOffset(query: EpisodeQuery?): Int = when {
        query == null -> 0
        query.title.isBlank() -> untitledOffset
        else -> OverlayPreferences.offset(context, query)
    }

    private fun showButtonIfAllowed(hasVideo: Boolean, playbackStarted: Boolean) {
        if (hiddenForVisit || panel != null) return
        val alreadyAttached = buttonWindowAttached
        attachButtonWindow()
        if (hasVideo && playbackStarted && buttonExpanded) {
            handler.removeCallbacks(dock)
            setButtonExpanded(false)
        } else if (!hasVideo && !alreadyAttached && buttonExpanded) {
            scheduleDock(3_000L)
        }
    }

    private fun load(query: EpisodeQuery, choice: OverlayChoice?) {
        matchQuery = query
        selectedChoice = choice
        matchStatus = "正在加载弹幕 · ${choice?.label ?: query.title}"
        showTip(matchStatus, false)
        matchJob?.cancel()
        matchJob = scope.launch {
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    OverlayComments.load(context, query.title, choice).also {
                        check(it.comments.isNotEmpty()) { "已找到剧集，弹幕源暂未返回弹幕" }
                    }
                }
            }
            if (!active || selectedChoice != choice || (query != matchQuery && !query.adoptsTitle(matchQuery))) return@launch
            matchJob = null
            result.onSuccess { episode ->
                comments = episode.comments
                matchStatus = "${episode.label} · ${comments.size} 条弹幕"
                val detail = if (manualTimeline != null && PlayerOverlayRuntime.playbackSnapshot().clock == null)
                    "手动计时，可在面板校准" else episode.label
                showTip("已加载 ${comments.size} 条弹幕 · $detail", true)
            }.onFailure { error ->
                Log.w("PlayerOverlay", "Danmu load failed for $packageName", error)
                comments = emptyList()
                danmu.visibility = View.GONE
                matchStatus = error.message ?: "弹幕加载失败（${error.javaClass.simpleName}）"
                showTip(matchStatus, false)
            }
            refresh()
        }
    }

    private fun setupButton() {
        button.apply {
            text = "弹"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xee345b98.toInt())
                cornerRadius = dp(18).toFloat()
            }
            elevation = dp(5).toFloat()
            contentDescription = "打开播放器弹幕面板"
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        handler.removeCallbacks(dock)
                        dragStartX = event.rawX
                        dragStartY = event.rawY
                        val layout = view.layoutParams as android.view.WindowManager.LayoutParams
                        buttonStartX = buttonLeft(layout)
                        buttonStartY = layout.y
                        dragged = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - dragStartX
                        val dy = event.rawY - dragStartY
                        if (abs(dx) + abs(dy) > dp(8)) dragged = true
                        if (dragged) moveButton(buttonStartX + dx.roundToInt(), buttonStartY + dy.roundToInt())
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragged) dockToNearestEdge() else openPanel()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (dragged) dockToNearestEdge()
                        true
                    }
                    else -> true
                }
            }
        }
    }

    private fun setupTip() {
        tip.apply {
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 2
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = GradientDrawable().apply {
                setColor(0xdd111820.toInt())
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.GONE
        }
    }

    private fun showTip(message: String, success: Boolean) {
        if (!active || panel != null) return
        (tip.parent as? ViewGroup)?.removeView(tip)
        tip.text = message
        root.addView(tip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(92)
            leftMargin = dp(16)
            rightMargin = dp(16)
        })
        tip.visibility = View.VISIBLE
        tip.alpha = 0.94f
        tipJob?.cancel()
        tipJob = scope.launch {
            kotlinx.coroutines.delay(if (success) 3_500 else 2_500)
            tip.animate().alpha(0f).setDuration(180).withEndAction { tip.visibility = View.GONE }.start()
        }
    }

    private fun openPanel() {
        if (panel != null) return
        handler.removeCallbacks(dock)
        button.visibility = View.GONE
        tip.visibility = View.GONE
        val panelContext = runCatching {
            val moduleInfo = requireNotNull(moduleApplicationInfo) {
                "LSPosed 未提供模块应用信息"
            }
            OverlayPanelContext(
                context,
                activity.packageManager.getResourcesForApplication(moduleInfo)
            )
        }.getOrElse {
            Log.e("PlayerOverlay", "Cannot load module resources for player panel in $packageName", it)
            button.visibility = View.VISIBLE
            showTip("无法加载弹幕面板资源", false)
            return
        }
        val owner = OverlayPanelOwner()
        panelOwner = owner
        val dialog = Dialog(activity)
        val window = dialog.window ?: run {
            panelOwner = null
            owner.destroy()
            button.visibility = View.VISIBLE
            return
        }
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        )
        window.setDimAmount(0.20f)
        window.setGravity(Gravity.CENTER)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val decor = window.decorView
        decor.setViewTreeLifecycleOwner(owner)
        decor.setViewTreeSavedStateRegistryOwner(owner)
        val content = ComposeView(panelContext).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val revision = panelRevision
                val playback = PlayerOverlayRuntime.playbackSnapshot()
                val query = matchQuery?.takeIf { manualTimeline != null }
                    ?: playback.title.takeIf(String::isNotBlank)?.let { EpisodeQuery(packageName, it) }
                val display = OverlayPreferences.displaySettings(panelContext, packageName)
                val panelState = OverlayPanelState(
                    info = matchStatus.takeIf { query == matchQuery && it.isNotBlank() }
                        ?: playback.title.ifBlank { "等待播放器开始播放" },
                    display = display,
                    offset = episodeOffset(query),
                    darkTheme = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
                    pkg = packageName,
                    query = query,
                    choice = selectedChoice.takeIf { query == matchQuery },
                    manualClock = manualTimeline?.localClock
                )
                OverlayPanel(
                    state = panelState,
                    maxHeightDp = ((activity.resources.displayMetrics.heightPixels /
                        activity.resources.displayMetrics.density).toInt() - 48).coerceAtLeast(240).coerceAtMost(460),
                    close = ::closePanel,
                    hide = {
                        hiddenForVisit = true
                        button.visibility = View.GONE
                        closePanel()
                    },
                    changeDisplay = { pkg, setting, direction ->
                        OverlayPreferences.adjustDisplay(panelContext, pkg, setting, direction)
                        panelRevision++
                        refresh()
                    },
                    resetDisplay = { pkg ->
                        OverlayPreferences.resetPlayerDisplay(panelContext, pkg)
                        panelRevision++
                        refresh()
                    },
                    changeOffset = { value ->
                        if (query?.title.isNullOrBlank()) untitledOffset = value
                        else OverlayPreferences.saveOffset(panelContext, query, value)
                        panelRevision++
                        refresh()
                    },
                    changeClock = { clock ->
                        if (manualTimeline?.localClock?.speed == clock.speed) danmu.visibility = View.GONE
                        manualTimeline?.adjust(clock)
                        refresh()
                    },
                    match = { _, choice ->
                        clearMatch()
                        query?.takeIf { it.title.isNotBlank() }?.let { OverlayPreferences.saveChoice(panelContext, it, choice) }
                        closePanel()
                        if (choice != null) {
                            manualTimeline = ManualDanmuTimeline()
                            load(query ?: EpisodeQuery(packageName, ""), choice)
                        }
                        refresh()
                        true
                    },
                    onBackChanged = { navigateBack = it }
                )
            }
        }
        val panelRoot = FrameLayout(dialog.context)
        panelRoot.setViewTreeLifecycleOwner(owner)
        panelRoot.setViewTreeSavedStateRegistryOwner(owner)
        panelRoot.setBackgroundColor(Color.TRANSPARENT)
        panelRoot.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val width = (activity.resources.displayMetrics.widthPixels - dp(48))
            .coerceAtMost(dp(520)).coerceAtLeast(1)
        dialog.setContentView(panelRoot)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == android.view.KeyEvent.ACTION_UP) navigateBack()
            true
        }
        dialog.setOnDismissListener { finishPanel(dialog, owner) }
        panel = dialog
        owner.resume()
        dialog.show()
        window.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun closePanel() {
        panel?.dismiss()
    }

    private fun finishPanel(dialog: Dialog, owner: OverlayPanelOwner) {
        if (panel !== dialog) return
        panel = null
        owner.destroy()
        panelOwner = null
        navigateBack = { closePanel() }
        if (!hiddenForVisit && active) {
            attachButtonWindow()
            scheduleDock()
        }
    }

    private fun hideForVisit() {
        hiddenForVisit = true
        button.visibility = View.GONE
        closePanel()
    }

    private fun buttonLayout(expanded: Boolean): android.view.WindowManager.LayoutParams {
        val width = dp(if (expanded) 48 else 10)
        val height = dp(48)
        return android.view.WindowManager.LayoutParams(
            width,
            height,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            token = activity.window?.decorView?.windowToken
            val safe = safeBounds()
            gravity = Gravity.TOP or if (buttonIsLeft) Gravity.LEFT else Gravity.RIGHT
            x = if (buttonIsLeft) safe.first else (root.width - safe.first - safe.third).coerceAtLeast(0)
            y = safe.second + ((safe.fourth - height).coerceAtLeast(0) * buttonVertical).roundToInt()
            title = "DanmuPlayerButton:$packageName"
        }
    }

    private fun safeBounds(): Quad {
        val insets = root.rootWindowInsets
        val left = if (android.os.Build.VERSION.SDK_INT >= 30 && insets != null) {
            insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).left
        } else 0
        val top = if (android.os.Build.VERSION.SDK_INT >= 30 && insets != null) {
            insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
        } else 0
        val right = if (android.os.Build.VERSION.SDK_INT >= 30 && insets != null) {
            insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).right
        } else 0
        val bottom = if (android.os.Build.VERSION.SDK_INT >= 30 && insets != null) {
            insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).bottom
        } else 0
        return Quad(left, top, (root.width - left - right).coerceAtLeast(0), (root.height - top - bottom).coerceAtLeast(0))
    }

    private fun moveButton(x: Int, y: Int) {
        val safe = safeBounds()
        val lp = button.layoutParams as? android.view.WindowManager.LayoutParams ?: return
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.x = x.coerceIn(safe.first, (safe.first + safe.third - lp.width).coerceAtLeast(safe.first))
        lp.y = y.coerceIn(safe.second, (safe.second + safe.fourth - lp.height).coerceAtLeast(safe.second))
        windowManager.updateViewLayout(button, lp)
    }

    private fun dockToNearestEdge() {
        val safe = safeBounds()
        val lp = button.layoutParams as? android.view.WindowManager.LayoutParams ?: return
        val center = buttonLeft(lp) + lp.width / 2
        buttonIsLeft = center < safe.first + safe.third / 2
        buttonVertical = ((lp.y - safe.second).toFloat() / (safe.fourth - lp.height).coerceAtLeast(1)).coerceIn(0f, 1f)
        buttonPositionPreferences.edit()
            .putBoolean("edge_v2_left/$packageName", buttonIsLeft)
            .putInt("y/$packageName", (buttonVertical * 1000).roundToInt())
            .apply()
        setButtonExpanded(false)
    }

    private fun buttonLeft(lp: android.view.WindowManager.LayoutParams): Int {
        val horizontalGravity = lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
        return if (horizontalGravity == Gravity.RIGHT) {
            root.width - lp.width - lp.x
        } else {
            lp.x
        }
    }

    private fun setButtonExpanded(expanded: Boolean) {
        if (panel != null || !buttonWindowAttached) return
        buttonExpanded = expanded
        button.text = if (expanded) "弹幕" else ""
        val lp = buttonLayout(expanded)
        windowManager.updateViewLayout(button, lp)
        button.background = GradientDrawable().apply {
            setColor(0xee345b98.toInt())
            cornerRadius = dp(if (expanded) 18 else 5).toFloat()
        }
        button.contentDescription = if (expanded) "打开播放器弹幕面板" else "打开播放器弹幕面板"
    }

    private fun scheduleDock(delayMs: Long = 2_000L) {
        handler.removeCallbacks(dock)
        if (buttonExpanded && buttonWindowAttached && panel == null) handler.postDelayed(dock, delayMs)
    }

    private data class Quad(val first: Int, val second: Int, val third: Int, val fourth: Int)
}

private fun isLsposedOverlayMode(preferences: SharedPreferences): Boolean =
    preferences.getString(VideoShellInjectionRemoteConfig.KEY_OVERLAY_WORK_MODE, "Lsposed") == "Lsposed"

private class OverlayPanelOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = savedState.savedStateRegistry

    init {
        savedState.performAttach()
        savedState.performRestore(null)
    }

    fun resume() { registry.currentState = Lifecycle.State.RESUMED }
    fun destroy() { registry.currentState = Lifecycle.State.DESTROYED }
}
