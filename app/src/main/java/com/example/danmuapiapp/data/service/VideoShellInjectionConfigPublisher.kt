package com.example.danmuapiapp.data.service

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.OverlayConfig
import com.example.danmuapiapp.data.overlay.OverlayEnvironment
import com.example.danmuapiapp.data.overlay.OverlayWorkMode
import com.example.danmuapiapp.data.overlay.FILMLY
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.data.util.RuntimeApiAccessResolver
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet

internal object VideoShellInjectionRemoteConfig {
    const val PREF_GROUP = "app_danmu_injection"
    const val KEY_INJECTION_ENABLED = "injection_enabled"
    const val KEY_AUTO_PUSH_ENABLED = "auto_push_enabled"
    const val KEY_CORE_PORT = "core_port"
    const val KEY_CORE_TOKEN = "core_token"
    const val KEY_OVERLAY_ENABLED = "overlay_enabled"
    const val KEY_OVERLAY_WORK_MODE = "overlay_work_mode"
    const val KEY_ROOT_MODE = "root_mode"
    const val KEY_FILMLY_CLOCK_ENABLED = "overlay_filmly_clock_enabled"
    const val RUNTIME_PREF_GROUP = "runtime"
    const val MIN_SUPPORTED_API_VERSION = 101
    const val API_102_VERSION = 102
    val TARGET_PACKAGES = setOf("com.fongmi.android.tv", "com.github.tvbox.osc")
    val NATIVE_HOST_PACKAGES = OverlayConfig.nativeHosts

    fun scopedPlayers(scope: Set<String>, modulePackage: String) =
        scope - NATIVE_HOST_PACKAGES - setOf(modulePackage, "android", "com.android.systemui")
}

/**
 * App-lifetime libxposed service registry. The injected UI needs runtime access
 * before the settings page is ever opened, so registration cannot live in Compose.
 */
internal object VideoShellXposedServiceRegistry {
    @Volatile
    private var registered = false
    @Volatile
    private var appContext: Context? = null
    private val services = CopyOnWriteArraySet<XposedService>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun start(context: Context) {
        appContext = context.applicationContext
        ensureRegistered()
    }

    fun currentService(): XposedService? {
        ensureRegistered()
        return selectBestService()
    }

    fun addListener(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        ensureRegistered()
        if (selectBestService() != null) runCatching { listener() }
        return { listeners.remove(listener) }
    }

    private fun ensureRegistered() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || registered) return
        synchronized(this) {
            if (registered) return
            registered = true
            runCatching {
                XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                    override fun onServiceBind(service: XposedService) {
                        services.add(service)
                        appContext?.let(VideoShellInjectionConfigPublisher::publishAsync)
                        notifyListeners()
                    }

                    override fun onServiceDied(service: XposedService) {
                        services.remove(service)
                        notifyListeners()
                    }
                })
            }.onFailure {
                registered = false
            }
        }
    }

    private fun selectBestService(): XposedService? {
        return services.maxByOrNull(::serviceScore)
    }

    private fun serviceScore(service: XposedService): Int {
        var score = 0
        val apiVersion = runCatching { service.apiVersion }.getOrDefault(-1)
        if (apiVersion >= VideoShellInjectionRemoteConfig.MIN_SUPPORTED_API_VERSION) {
            score += 1_000 + apiVersion.coerceAtMost(999)
        } else if (apiVersion > 0) {
            score += apiVersion
        }
        val scopeReady = runCatching { service.scope.isNotEmpty() }.getOrDefault(false)
        if (scopeReady) score += 200
        if (VideoShellInjectionConfigPublisher.canPublish(service, apiVersion, scopeReady)) score += 50
        return score
    }

    private fun notifyListeners() {
        listeners.forEach { listener -> runCatching { listener() } }
    }
}

internal object VideoShellInjectionConfigPublisher {
    private const val DEFAULT_CORE_PORT = 9321
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(context: Context) {
        val appContext = context.applicationContext
        VideoShellXposedServiceRegistry.start(appContext)
        publishAsync(appContext)
    }

    fun publishAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch { publishNow(appContext) }
    }

    fun publishOverlayAsync(context: Context) {
        val app = context.applicationContext
        scope.launch { publishOverlay(app) }
    }

    // Scope membership selects target apps. Remote preferences only carry the feature state.
    @Synchronized
    private fun publishOverlay(context: Context) {
        val service = VideoShellXposedServiceRegistry.currentService() ?: return
        runCatching {
            writeOverlay(context, service, OverlayPreferences.workMode(context), OverlayPreferences.isLsposedEnabled(context))
        }.onFailure { android.util.Log.w("PlayerOverlay", "无法同步悬浮窗弹幕设置", it) }
    }

    // Serialize explicit changes with background publishes. A failed remote write keeps the old mode.
    @Synchronized
    fun changeOverlay(
        context: Context,
        mode: OverlayWorkMode,
        environment: OverlayEnvironment,
        lsposedEnabled: Boolean? = null,
        refreshing: Boolean = false
    ) {
        val lsposed = mode == OverlayWorkMode.Lsposed
        val leavingLsposed = OverlayPreferences.workMode(context) == OverlayWorkMode.Lsposed && !lsposed
        if (lsposed || (leavingLsposed && environment.lsposedActive)) {
            val service = VideoShellXposedServiceRegistry.currentService()
            check(environment.lsposedActive && service != null && canPublish(service, scopeReady = true)) {
                "请先在 LSPosed 中激活本模块"
            }
            writeOverlay(context, service, mode, lsposedEnabled ?: OverlayPreferences.isLsposedEnabled(context),
                requirePlayer = lsposed && !refreshing && lsposedEnabled != false, refreshing = refreshing)
        }
        if (lsposedEnabled != null) {
            OverlayPreferences.prefs(context).edit().putBoolean(OverlayPreferences.LSPOSED_ENABLED_KEY, lsposedEnabled).apply()
        }
        OverlayPreferences.storeMode(context, mode, environment)
    }

    private fun writeOverlay(
        context: Context,
        service: XposedService,
        mode: OverlayWorkMode,
        requested: Boolean,
        requirePlayer: Boolean = false,
        refreshing: Boolean = false
    ) {
        val remote = service.getRemotePreferences(VideoShellInjectionRemoteConfig.PREF_GROUP)
        val players = VideoShellInjectionRemoteConfig.scopedPlayers(service.scope.toSet(), context.packageName)
        check(!requirePlayer || players.isNotEmpty()) { "请先在 LSPosed 作用域中勾选播放器" }
        val enabled = mode == OverlayWorkMode.Lsposed && requested && players.isNotEmpty()
        val filmlyClock = enabled && FILMLY in players
        if (refreshing && remote.getString(VideoShellInjectionRemoteConfig.KEY_OVERLAY_WORK_MODE, null) == mode.name &&
            remote.getBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, false) == enabled &&
            remote.getBoolean(VideoShellInjectionRemoteConfig.KEY_FILMLY_CLOCK_ENABLED, false) == filmlyClock) return
        val prefs = OverlayPreferences.prefs(context)
        val edit = remote.edit()
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, enabled)
            .putString(VideoShellInjectionRemoteConfig.KEY_OVERLAY_WORK_MODE, mode.name)
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_FILMLY_CLOCK_ENABLED, filmlyClock)
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_ROOT_MODE, RuntimeModePrefs.get(context) == RunMode.Root)
        if (enabled) edit.putRuntimeAccess(context)
        OverlayDisplaySetting.entries.forEach { setting ->
            edit.putInt(setting.key, prefs.getInt(setting.key, setting.default))
        }
        check(edit.commit()) { "LSPosed 未能保存悬浮窗弹幕设置" }
    }

    private fun SharedPreferences.Editor.putRuntimeAccess(context: Context): SharedPreferences.Editor {
        val access = RuntimeApiAccessResolver.resolve(
            context = context,
            prefs = context.getSharedPreferences(
                VideoShellInjectionRemoteConfig.RUNTIME_PREF_GROUP,
                Context.MODE_PRIVATE
            ),
            defaultPort = DEFAULT_CORE_PORT
        )
        return putInt(VideoShellInjectionRemoteConfig.KEY_CORE_PORT, access.port)
            .putString(VideoShellInjectionRemoteConfig.KEY_CORE_TOKEN, access.runtimeToken)
    }

    fun publishToPreferences(context: Context, remotePrefs: SharedPreferences): Boolean {
        return remotePrefs.edit().putRuntimeAccess(context)
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_ROOT_MODE,
                RuntimeModePrefs.get(context) == RunMode.Root)
            .commit()
    }

    internal fun canPublish(
        service: XposedService,
        apiVersion: Int = runCatching { service.apiVersion }.getOrDefault(-1),
        scopeReady: Boolean = runCatching { service.scope.isNotEmpty() }.getOrDefault(false)
    ): Boolean {
        if (apiVersion < VideoShellInjectionRemoteConfig.MIN_SUPPORTED_API_VERSION || !scopeReady) {
            return false
        }
        return runCatching {
            (service.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
        }.getOrDefault(false)
    }

    private fun publishNow(context: Context): Boolean {
        val service = VideoShellXposedServiceRegistry.currentService() ?: return false
        if (!canPublish(service)) return false
        val remotePrefs = runCatching {
            service.getRemotePreferences(VideoShellInjectionRemoteConfig.PREF_GROUP)
        }.getOrNull() ?: return false
        val published = runCatching { publishToPreferences(context, remotePrefs) }.getOrDefault(false)
        if (published) publishOverlay(context)
        return published
    }
}
