package com.example.danmuapiapp.data.service

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.OverlayConfig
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
    const val KEY_ROOT_MODE = "root_mode"
    const val KEY_FILMLY_CLOCK_ENABLED = "overlay_filmly_clock_enabled"
    const val RUNTIME_PREF_GROUP = "runtime"
    const val MIN_SUPPORTED_API_VERSION = 101
    const val API_102_VERSION = 102
    val TARGET_PACKAGES = setOf("com.fongmi.android.tv", "com.github.tvbox.osc")
    val NATIVE_HOST_PACKAGES = OverlayConfig.nativeHosts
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
            val remote = service.getRemotePreferences(VideoShellInjectionRemoteConfig.PREF_GROUP)
            val prefs = OverlayPreferences.prefs(context)
            val enabled = RuntimeModePrefs.get(context) == RunMode.Root &&
                prefs.getBoolean(OverlayPreferences.LSPOSED_ENABLED_KEY, false)
            val scope = runCatching { service.scope.toSet() }.getOrDefault(emptySet())
            val edit = remote.edit()
                .putBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, enabled)
                .putBoolean(VideoShellInjectionRemoteConfig.KEY_FILMLY_CLOCK_ENABLED,
                    enabled && FILMLY in scope && RuntimeModePrefs.get(context) == RunMode.Root)
                .putBoolean(VideoShellInjectionRemoteConfig.KEY_ROOT_MODE, RuntimeModePrefs.get(context) == RunMode.Root)
            OverlayDisplaySetting.entries.forEach { setting ->
                edit.putInt(setting.key, prefs.getInt(setting.key, setting.default))
            }
            check(edit.commit())
        }.onFailure { android.util.Log.w("PlayerOverlay", "无法同步影视壳悬浮弹幕名单", it) }
    }

    fun publishToPreferences(context: Context, remotePrefs: SharedPreferences): Boolean {
        val access = RuntimeApiAccessResolver.resolve(
            context = context,
            prefs = context.getSharedPreferences(
                VideoShellInjectionRemoteConfig.RUNTIME_PREF_GROUP,
                Context.MODE_PRIVATE
            ),
            defaultPort = DEFAULT_CORE_PORT
        )
        return remotePrefs.edit()
            .putInt(VideoShellInjectionRemoteConfig.KEY_CORE_PORT, access.port)
            .putString(VideoShellInjectionRemoteConfig.KEY_CORE_TOKEN, access.runtimeToken)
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
