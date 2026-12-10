package com.example.danmuapiapp.ui.screen.settings

import com.example.danmuapiapp.ui.component.AppToast


import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.danmuapiapp.data.service.VideoShellInjectionConfigPublisher
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig
import com.example.danmuapiapp.data.service.VideoShellXposedServiceRegistry
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.util.RuntimeApiAccessResolver
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.ui.component.SettingsDivider
import com.example.danmuapiapp.ui.component.SettingsGroup
import com.example.danmuapiapp.ui.component.SettingsItem
import com.example.danmuapiapp.ui.component.SettingsPageHeader
import com.example.danmuapiapp.ui.component.SettingsSwitchItem
import com.example.danmuapiapp.ui.component.OverlayDisplayControls
import com.example.danmuapiapp.ui.component.liquid.AppGlassAssistChip
import com.example.danmuapiapp.ui.component.liquid.AppGlassButton
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REMOTE_PREF_GROUP = VideoShellInjectionRemoteConfig.PREF_GROUP
private const val KEY_INJECTION_ENABLED = VideoShellInjectionRemoteConfig.KEY_INJECTION_ENABLED
private const val KEY_AUTO_PUSH_ENABLED = VideoShellInjectionRemoteConfig.KEY_AUTO_PUSH_ENABLED
private const val KEY_CORE_PORT = VideoShellInjectionRemoteConfig.KEY_CORE_PORT
private const val KEY_CORE_TOKEN = VideoShellInjectionRemoteConfig.KEY_CORE_TOKEN
private const val RUNTIME_PREF_GROUP = VideoShellInjectionRemoteConfig.RUNTIME_PREF_GROUP
private const val MIN_SUPPORTED_API_VERSION = VideoShellInjectionRemoteConfig.MIN_SUPPORTED_API_VERSION
private const val API_102_VERSION = VideoShellInjectionRemoteConfig.API_102_VERSION
private val TARGET_PACKAGES = VideoShellInjectionRemoteConfig.TARGET_PACKAGES
private val NATIVE_HOST_PACKAGES = VideoShellInjectionRemoteConfig.NATIVE_HOST_PACKAGES

private data class VideoShellInjectionState(
    val loading: Boolean = true,
    val serviceConnected: Boolean = false,
    val apiVersion: Int? = null,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val scopePackages: Set<String> = emptySet(),
    val playerPackages: List<Pair<String, String>> = emptyList(),
    val remotePreferencesAvailable: Boolean = false,
    val remotePreferencesError: String = "",
    val api102FeaturesAvailable: Boolean = false,
    val api102FeatureMessage: String = "",
    val injectionEnabled: Boolean = false,
    val autoPushEnabled: Boolean = false,
    val overlayEnabled: Boolean = false,
    val message: String = "正在检查 LSPosed Service"
) {
    val apiSupported: Boolean get() = (apiVersion ?: 0) >= MIN_SUPPORTED_API_VERSION
    val scopeReady: Boolean get() = scopePackages.any { it in TARGET_PACKAGES }
    val environmentReady: Boolean get() = serviceConnected && apiSupported && scopeReady && remotePreferencesAvailable
}

@Composable
fun VideoShellInjectionSettingsScreen(onBack: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val rootMode = RuntimeModePrefs.get(appContext) == RunMode.Root
    var state by remember { mutableStateOf(VideoShellInjectionState()) }
    var saving by remember { mutableStateOf(false) }
    var display by remember { mutableStateOf(OverlayPreferences.displaySettings(appContext)) }

    fun refresh() {
        scope.launch {
            state = state.copy(loading = true, message = "正在读取官方 libxposed Service…")
            state = withContext(Dispatchers.IO) { loadVideoShellInjectionState(appContext) }
        }
    }

    LaunchedEffect(Unit) {
        refresh()
    }

    DisposableEffect(Unit) {
        val removeListener = VideoShellXposedServiceRegistry.addListener {
            scope.launch {
                state = state.copy(loading = true, message = "LSPosed Service 状态变化，正在刷新…")
                state = withContext(Dispatchers.IO) { loadVideoShellInjectionState(appContext) }
            }
        }
        onDispose { removeListener() }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsPageHeader(
                title = "LSPosed 附加功能",
                subtitle = "影视壳注入与播放器悬浮弹幕",
                onBack = onBack
            )

            if (!rootMode) {
                SettingsGroup(title = "运行模式") {
                    SettingsItem(
                        title = "需要 Root 模式",
                        subtitle = "影视壳注入和播放器悬浮弹幕仅在 Root 模式下开放",
                        icon = Icons.Rounded.PowerSettingsNew
                    )
                }
                return@Column
            }

            SettingsGroup(title = "状态") {
                SettingsItem(
                    title = "LSPosed Service",
                    subtitle = stateStatusSubtitle(state),
                    icon = Icons.Rounded.PowerSettingsNew,
                    trailing = {
                        StatusChip(
                            when {
                                state.loading -> "检查中"
                                state.environmentReady -> "可用"
                                state.serviceConnected -> "受限"
                                else -> "未连接"
                            }
                        )
                    }
                )
                SettingsDivider()
                SettingsItem(
                    title = "LSPosed API",
                    subtitle = when {
                        state.loading -> "正在读取官方 getApiVersion()"
                        !state.serviceConnected -> "未收到 LSPosed Service，无法确认 API"
                        state.apiSupported -> "官方 Service 返回 API ${state.apiVersion}：${state.frameworkName.ifBlank { "Xposed" }} ${state.frameworkVersion}"
                        else -> "当前 API ${state.apiVersion ?: "未知"}，最低需要 API $MIN_SUPPORTED_API_VERSION"
                    },
                    icon = Icons.Rounded.Movie,
                    trailing = {
                        StatusChip(
                            when {
                                state.loading -> "检查中"
                                state.apiSupported -> "API ${state.apiVersion}"
                                state.serviceConnected -> "API ${state.apiVersion ?: "?"}"
                                else -> "未激活"
                            }
                        )
                    }
                )
                SettingsDivider()
                SettingsItem(
                    title = "作用域 / Remote Preferences",
                    subtitle = scopeStatusSubtitle(state),
                    icon = Icons.Rounded.Search,
                    trailing = {
                        StatusChip(
                            when {
                                state.loading -> "检查中"
                                !state.serviceConnected -> "未连接"
                                state.scopePackages.isEmpty() -> "未勾选"
                                state.remotePreferencesAvailable -> "配置可用"
                                else -> "配置不可用"
                            }
                        )
                    }
                )
                SettingsDivider()
                SettingsItem(
                    title = "API 102 扩展能力",
                    subtitle = api102StatusSubtitle(state),
                    icon = Icons.Rounded.Autorenew,
                    trailing = {
                        StatusChip(
                            when {
                                state.loading -> "检查中"
                                !state.serviceConnected -> "未连接"
                                (state.apiVersion ?: 0) < API_102_VERSION -> "101 兼容"
                                state.api102FeaturesAvailable -> "102 可用"
                                else -> "受限"
                            }
                        )
                    }
                )
            }

            SettingsGroup(title = "开关") {
                val canControlInjection = state.environmentReady && !state.loading && !saving
                val injectionChecked = state.environmentReady && state.injectionEnabled
                val autoChecked = injectionChecked && state.autoPushEnabled
                val missingEnvironment = missingEnvironmentMessage(state)
                SettingsSwitchItem(
                    title = "启用影视壳播放页注入",
                    subtitle = if (state.environmentReady) {
                        if (injectionChecked) "LSPosed API 101+ / 作用域 / Remote Preferences 正常，播放页注入处于开启状态" else "已关闭：播放页不会插入 APP弹幕按钮"
                    } else missingEnvironment,
                    icon = Icons.Rounded.Search,
                    checked = injectionChecked,
                    enabled = canControlInjection,
                    disabledOnClick = {
                        scope.launch { AppToast.show(missingEnvironment) }
                    },
                    onCheckedChange = { checked ->
                        if (!state.environmentReady) {
                            scope.launch { AppToast.show(missingEnvironment) }
                            return@SettingsSwitchItem
                        }
                        saving = true
                        scope.launch {
                            val nextAutoPush = if (checked) state.autoPushEnabled else false
                            val result = withContext(Dispatchers.IO) {
                                saveVideoShellInjectionSwitches(
                                    context = appContext,
                                    injectionEnabled = checked,
                                    autoPushEnabled = nextAutoPush
                                )
                            }
                            saving = false
                            if (result.ok) {
                                state = state.copy(injectionEnabled = checked, autoPushEnabled = nextAutoPush)
                                AppToast.show(if (checked) "已开启播放页注入" else "已关闭播放页注入")
                            } else {
                                AppToast.show(result.message)
                                refresh()
                            }
                        }
                    }
                )
                SettingsDivider()
                SettingsSwitchItem(
                    title = "自动推送弹幕",
                    subtitle = when {
                        !state.environmentReady -> missingEnvironment
                        !injectionChecked -> "请先开启播放页注入；注入关闭时自动推送也保持关闭"
                        autoChecked -> "进入播放页后会自动匹配并在播放态推送"
                        else -> "已关闭：仍可点播放页 APP弹幕按钮手动搜索/推送"
                    },
                    icon = Icons.Rounded.Autorenew,
                    checked = autoChecked,
                    enabled = canControlInjection && injectionChecked,
                    disabledOnClick = {
                        scope.launch {
                            AppToast.show(
                                if (!state.environmentReady) missingEnvironment else "请先开启播放页注入"
                            )
                        }
                    },
                    onCheckedChange = { checked ->
                        if (!state.environmentReady || !state.injectionEnabled) {
                            scope.launch {
                                AppToast.show(
                                    if (!state.environmentReady) missingEnvironment else "请先开启播放页注入"
                                )
                            }
                            return@SettingsSwitchItem
                        }
                        saving = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                saveVideoShellInjectionSwitches(
                                    context = appContext,
                                    injectionEnabled = true,
                                    autoPushEnabled = checked
                                )
                            }
                            saving = false
                            if (result.ok) {
                                state = state.copy(autoPushEnabled = checked)
                                AppToast.show(if (checked) "已开启自动推送" else "已关闭自动推送")
                            } else {
                                AppToast.show(result.message)
                                refresh()
                            }
                        }
                    }
                )
            }

            SettingsGroup(title = "播放器悬浮弹幕") {
                Text(
                "用于给不支持弹幕的播放器加载并叠加弹幕。已验证网易爆米花，其他播放器请自行测试。播放器自带弹幕时，建议优先使用自带功能。需要使用此功能的播放器，请先在 LSPosed 作用域中勾选。",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingsSwitchItem(
                    title = "启用播放器内弹幕",
                    subtitle = if (state.overlayEnabled) "在下方作用域播放器中加载并绘制弹幕" else "关闭时不向播放器显示弹幕控件",
                    icon = Icons.Rounded.Subtitles,
                    checked = state.overlayEnabled,
                    enabled = state.serviceConnected && state.apiSupported && state.remotePreferencesAvailable && !saving && !state.loading,
                    disabledOnClick = { scope.launch { AppToast.show("请先启用 LSPosed 并连接 Remote Preferences") } },
                    onCheckedChange = { enabled ->
                        saving = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                saveOverlayEnabled(appContext, enabled)
                            }
                            saving = false
                            if (result.ok) {
                                state = state.copy(overlayEnabled = enabled)
                                AppToast.show(if (enabled) "已启用播放器内弹幕" else "已关闭播放器内弹幕")
                            } else {
                                AppToast.show(result.message)
                                refresh()
                            }
                        }
                    }
                )
                SettingsDivider()
                if (state.playerPackages.isEmpty()) {
                    SettingsItem(
                        title = "尚未勾选播放器",
                        subtitle = "在 LSPosed 的模块作用域中选择播放器应用后，这里会显示应用名称和包名",
                        icon = Icons.Rounded.Search
                    )
                } else {
                    state.playerPackages.forEachIndexed { index, (packageName, label) ->
                        if (index > 0) SettingsDivider()
                        SettingsItem(
                            title = label,
                            subtitle = packageName,
                            icon = Icons.Rounded.Subtitles,
                            trailing = { StatusChip("作用域") }
                        )
                    }
                }
                SettingsDivider()
                Text(
                    "全局显示参数",
                    modifier = Modifier.padding(start = 16.dp, top = 10.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OverlayDisplayControls(display) { setting, direction ->
                    OverlayPreferences.adjustDisplay(appContext, null, setting, direction)
                    display = OverlayPreferences.displaySettings(appContext)
                    VideoShellInjectionConfigPublisher.publishOverlayAsync(appContext)
                }
            }

            if (state.loading || saving) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                    Text(
                        text = if (saving) "正在保存…" else "正在检查…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AppGlassButton(onClick = { refresh() }, modifier = Modifier.fillMaxWidth()) {
                Text("重新检查")
            }
        }
    }
}

@Composable
private fun StatusChip(text: String) {
    AppGlassAssistChip(
        onClick = {},
        label = { Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) }
    )
}

private fun loadVideoShellInjectionState(context: android.content.Context): VideoShellInjectionState {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        return VideoShellInjectionState(
            loading = false,
            message = "libxposed Service 需要 Android 8.0 及以上"
        )
    }
    val service = VideoShellXposedServiceRegistry.currentService()
        ?: return VideoShellInjectionState(
            loading = false,
            message = "未收到 LSPosed Service：请确认模块已在 LSPosed 启用，并重启本 App"
        )
    return try {
        val apiVersion = service.apiVersion
        val frameworkName = runCatching { service.frameworkName }.getOrDefault("")
        val frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault("")
        val scopePackages = runCatching { service.scope.toSet() }.getOrDefault(emptySet())
        val playerPackages = scopePackages.asSequence()
            .filter { it !in NATIVE_HOST_PACKAGES && it != context.packageName }
            .map { packageName ->
                val label = runCatching {
                    @Suppress("DEPRECATION")
                    val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                    context.packageManager.getApplicationLabel(appInfo).toString()
                }.getOrDefault(packageName)
                packageName to label
            }
            .sortedBy { it.second.lowercase() }
            .toList()
        val apiSupported = apiVersion >= MIN_SUPPORTED_API_VERSION
        val scopeReady = scopePackages.any { it in TARGET_PACKAGES }
        val remotePreferencesCapable = hasRemotePreferencesCapability(service)
        val remotePrefsResult = if (apiSupported && remotePreferencesCapable) {
            runCatching { service.getRemotePreferences(REMOTE_PREF_GROUP) }
        } else null
        val remotePrefs = remotePrefsResult?.getOrNull()
        val remotePrefsError = when {
            apiSupported && scopeReady && !remotePreferencesCapable -> "框架未声明 Remote Preferences 能力"
            else -> remotePrefsResult?.exceptionOrNull()?.message.orEmpty()
        }
        val api102Probe = probeApi102Features(service, apiVersion)
        val injectionEnabled: Boolean
        val autoPushEnabled: Boolean
        val overlayEnabled: Boolean
        if (apiSupported && scopeReady && remotePrefs != null) {
            syncRuntimeAccessToRemotePreferences(context, remotePrefs)
            injectionEnabled = remotePrefs.getBoolean(KEY_INJECTION_ENABLED, true)
            autoPushEnabled = if (injectionEnabled) {
                remotePrefs.getBoolean(KEY_AUTO_PUSH_ENABLED, true)
            } else false
        } else {
            injectionEnabled = false
            autoPushEnabled = false
        }
        overlayEnabled = remotePrefs?.getBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, false) ?: false
        VideoShellInjectionState(
            loading = false,
            serviceConnected = true,
            apiVersion = apiVersion,
            frameworkName = frameworkName,
            frameworkVersion = frameworkVersion,
            scopePackages = scopePackages,
            playerPackages = playerPackages,
            remotePreferencesAvailable = remotePrefs != null,
            remotePreferencesError = remotePrefsError,
            api102FeaturesAvailable = api102Probe.available,
            api102FeatureMessage = api102Probe.message,
            injectionEnabled = injectionEnabled,
            autoPushEnabled = autoPushEnabled,
            overlayEnabled = overlayEnabled,
            message = when {
                !apiSupported -> "当前 LSPosed API $apiVersion，低于最低 API $MIN_SUPPORTED_API_VERSION"
                !scopeReady -> "LSPosed 作用域未勾选推荐影视壳"
                remotePrefs == null -> remotePreferencesUnavailableText(remotePrefsError)
                else -> "LSPosed API $apiVersion、作用域和 Remote Preferences 正常"
            }
        )
    } catch (throwable: Throwable) {
        VideoShellInjectionState(
            loading = false,
            serviceConnected = true,
            message = throwable.message ?: "读取 LSPosed Service 失败"
        )
    }
}

private fun stateStatusSubtitle(state: VideoShellInjectionState): String {
    return when {
        state.loading -> "正在等待官方 XposedServiceHelper 回调"
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O -> "当前系统版本低于 libxposed Service 要求"
        !state.serviceConnected -> "未收到 LSPosed Service：模块未启用、LSPosed 未激活，或本 App 需重启"
        !state.apiSupported -> "已连接 Service，但 API 低于 $MIN_SUPPORTED_API_VERSION"
        !state.scopeReady -> "影视壳注入需在 LSPosed 作用域勾选 FongMi / TVBox；播放器弹幕按下方列表生效"
        !state.remotePreferencesAvailable -> "已连接 Service，但 ${remotePreferencesUnavailableText(state.remotePreferencesError)}"
        else -> "官方 Service 已连接，API、作用域与 Remote Preferences 均满足"
    }
}

private fun scopeStatusSubtitle(state: VideoShellInjectionState): String {
    return when {
        state.loading -> "正在读取官方 getScope() 和 Remote Preferences"
        !state.serviceConnected -> "未连接 Service，无法读取作用域和远程配置"
        !state.apiSupported -> "当前 API 低于 $MIN_SUPPORTED_API_VERSION，无法使用本注入所需的现代 Remote Preferences"
        !state.scopeReady -> "影视壳注入需勾选 ${TARGET_PACKAGES.joinToString(" / ")}；播放器悬浮弹幕使用下方已勾选的应用"
        !state.remotePreferencesAvailable -> "作用域已勾选，但 ${remotePreferencesUnavailableText(state.remotePreferencesError)}"
        else -> "已勾选推荐影视壳之一；开关状态来自 LSPosed Remote Preferences"
    }
}

private fun api102StatusSubtitle(state: VideoShellInjectionState): String {
    return when {
        state.loading -> "正在检测 API 102 运行目标 / 热重载扩展"
        !state.serviceConnected -> "未连接 Service，无法检测 API 102 扩展"
        (state.apiVersion ?: 0) < API_102_VERSION -> "当前 API ${state.apiVersion ?: "未知"}：保持 API 101 兼容模式，不调用 102-only 接口"
        else -> state.api102FeatureMessage.ifBlank { "API 102 扩展状态未知" }
    }
}

private fun missingEnvironmentMessage(state: VideoShellInjectionState): String {
    return when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O -> "缺少环境：libxposed Service 需要 Android 8.0+"
        !state.serviceConnected -> "缺少环境：LSPosed Service 未连接，请在 LSPosed 启用模块并重启本 App"
        !state.apiSupported -> "缺少环境：当前 API ${state.apiVersion ?: "未知"}，最低需要 API $MIN_SUPPORTED_API_VERSION"
        !state.scopeReady -> "缺少环境：LSPosed 作用域未勾选 FongMi / TVBox"
        !state.remotePreferencesAvailable -> "缺少环境：${remotePreferencesUnavailableText(state.remotePreferencesError)}"
        else -> "环境可用"
    }
}

private fun remotePreferencesUnavailableText(error: String): String {
    return if (error.isBlank()) {
        "Remote Preferences 不可用"
    } else {
        "Remote Preferences 不可用：$error"
    }
}

private fun saveVideoShellInjectionSwitches(
    context: android.content.Context,
    injectionEnabled: Boolean,
    autoPushEnabled: Boolean
): SaveResult {
    if (RuntimeModePrefs.get(context) != RunMode.Root) {
        return SaveResult(false, "影视壳注入仅在 Root 模式开放")
    }
    val service = VideoShellXposedServiceRegistry.currentService()
        ?: return SaveResult(false, "缺少环境：LSPosed Service 未连接")
    return try {
        val apiVersion = service.apiVersion
        if (apiVersion < MIN_SUPPORTED_API_VERSION) {
            return SaveResult(false, "缺少环境：当前 API $apiVersion，最低需要 API $MIN_SUPPORTED_API_VERSION")
        }
        val scopeReady = service.scope.any { it in TARGET_PACKAGES }
        if (!scopeReady) {
            return SaveResult(false, "缺少环境：LSPosed 作用域未勾选推荐影视壳")
        }
        if (!hasRemotePreferencesCapability(service)) {
            return SaveResult(false, "缺少环境：${remotePreferencesUnavailableText("框架未声明 Remote Preferences 能力")}")
        }
        val remotePrefs = try {
            service.getRemotePreferences(REMOTE_PREF_GROUP)
        } catch (throwable: Throwable) {
            return SaveResult(false, "缺少环境：${remotePreferencesUnavailableText(throwable.message.orEmpty())}")
        }
        val access = resolveRuntimeAccess(context)
        val ok = remotePrefs
            .edit()
            .putBoolean(KEY_INJECTION_ENABLED, injectionEnabled)
            .putBoolean(KEY_AUTO_PUSH_ENABLED, autoPushEnabled && injectionEnabled)
            .putInt(KEY_CORE_PORT, access.port)
            .putString(KEY_CORE_TOKEN, access.runtimeToken)
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_ROOT_MODE, true)
            .commit()
        SaveResult(ok, if (ok) "已保存" else "保存 Remote Preferences 失败")
    } catch (throwable: Throwable) {
        SaveResult(false, throwable.message ?: "保存 Remote Preferences 失败")
    }
}

private fun saveOverlayEnabled(context: android.content.Context, enabled: Boolean): SaveResult {
    if (RuntimeModePrefs.get(context) != RunMode.Root) {
        return SaveResult(false, "播放器悬浮弹幕仅在 Root 模式开放")
    }
    val service = VideoShellXposedServiceRegistry.currentService()
        ?: return SaveResult(false, "LSPosed Service 未连接")
    return try {
        val apiVersion = service.apiVersion
        if (apiVersion < MIN_SUPPORTED_API_VERSION) {
            return SaveResult(false, "当前 LSPosed API $apiVersion 低于最低版本 $MIN_SUPPORTED_API_VERSION")
        }
        if (!hasRemotePreferencesCapability(service)) {
            return SaveResult(false, "框架未提供 Remote Preferences 能力")
        }
        val remotePrefs = service.getRemotePreferences(REMOTE_PREF_GROUP)
        syncRuntimeAccessToRemotePreferences(context, remotePrefs)
        val scopePackages = runCatching { service.scope.toSet() }.getOrDefault(emptySet())
        val effectiveEnabled = enabled
        val committed = remotePrefs.edit()
            .putBoolean(VideoShellInjectionRemoteConfig.KEY_OVERLAY_ENABLED, effectiveEnabled)
            .putBoolean(
                VideoShellInjectionRemoteConfig.KEY_FILMLY_CLOCK_ENABLED,
                effectiveEnabled && com.example.danmuapiapp.data.overlay.FILMLY in scopePackages
            )
            .commit()
        if (!committed) return SaveResult(false, "保存 LSPosed Remote Preferences 失败")
        OverlayPreferences.prefs(context).edit()
            .putBoolean(OverlayPreferences.LSPOSED_ENABLED_KEY, enabled)
            .apply()
        VideoShellInjectionConfigPublisher.publishOverlayAsync(context)
        SaveResult(true, "已保存")
    } catch (throwable: Throwable) {
        SaveResult(false, throwable.message ?: "保存播放器弹幕设置失败")
    }
}

private fun resolveRuntimeAccess(context: android.content.Context) = RuntimeApiAccessResolver.resolve(
    context = context,
    prefs = context.getSharedPreferences(RUNTIME_PREF_GROUP, android.content.Context.MODE_PRIVATE),
    defaultPort = 9321
)

private fun syncRuntimeAccessToRemotePreferences(
    context: android.content.Context,
    remotePrefs: android.content.SharedPreferences
) {
    VideoShellInjectionConfigPublisher.publishToPreferences(context, remotePrefs)
}

private fun hasRemotePreferencesCapability(service: XposedService): Boolean {
    return runCatching {
        (service.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
    }.getOrDefault(false)
}

private fun probeApi102Features(service: XposedService, apiVersion: Int): Api102Probe {
    if (apiVersion < API_102_VERSION) {
        return Api102Probe(false, "当前 API $apiVersion：保持 API 101 兼容模式")
    }
    return runCatching {
        val targets = service.runningTargets
        Api102Probe(
            available = true,
            message = "API 102 扩展可用；当前运行目标 ${targets.size} 个，支持 App 侧运行目标检测/热重载触发"
        )
    }.getOrElse { throwable ->
        Api102Probe(false, "API 102 扩展调用失败：${throwable.message ?: throwable.javaClass.simpleName}")
    }
}

private data class Api102Probe(
    val available: Boolean,
    val message: String
)

private data class SaveResult(
    val ok: Boolean,
    val message: String
)
