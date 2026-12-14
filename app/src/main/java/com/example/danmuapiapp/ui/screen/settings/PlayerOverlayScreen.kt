package com.example.danmuapiapp.ui.screen.settings

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.danmuapiapp.data.overlay.OverlayConfig
import com.example.danmuapiapp.data.overlay.OverlayDisplaySettings
import com.example.danmuapiapp.data.overlay.OverlayMode
import com.example.danmuapiapp.data.overlay.OverlayPermissions
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.overlay.OverlayStatus
import com.example.danmuapiapp.data.overlay.OverlayWorkMode
import com.example.danmuapiapp.data.overlay.RootOverlayAuthorization
import com.example.danmuapiapp.data.repository.runCatchingCancellable
import com.example.danmuapiapp.data.service.VideoShellInjectionConfigPublisher
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig as Remote
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.ui.component.OverlayDisplayControls
import com.example.danmuapiapp.ui.component.SettingsDivider
import com.example.danmuapiapp.ui.component.SettingsGroup
import com.example.danmuapiapp.ui.component.SettingsItem
import com.example.danmuapiapp.ui.component.SettingsSwitchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class OverlaySettings(
    val mode: OverlayWorkMode,
    val environment: PlaybackEnvironment,
    val config: OverlayConfig,
    val permissions: OverlayPermissions,
    val players: Map<String, String>,
    val display: OverlayDisplaySettings,
    val lsposedEnabled: Boolean,
    val syncIssue: String?
) {
    val enabled get() = if (mode.usesSystemWindow) config.enabled && permissions.ready else lsposedEnabled
    val needsPlayer get() = players.isEmpty() && (mode == OverlayWorkMode.Lsposed || config.mode == OverlayMode.Whitelist)
}

private fun readOverlaySettings(context: Context): OverlaySettings {
    val environment = readPlaybackEnvironment(context)
    val resolved = OverlayPreferences.resolveMode(context, environment.overlay)
    val config = OverlayPreferences.read(context)
    val sync = runCatchingCancellable {
        VideoShellInjectionConfigPublisher.changeOverlay(context, resolved, environment.overlay, refreshing = true)
    }
    val mode = if (sync.isSuccess) resolved else OverlayPreferences.workMode(context)
    val packages = if (mode.usesSystemWindow) config.activeList
        else Remote.scopedPlayers(environment.packages, context.packageName)
    if (mode.usesSystemWindow) OverlayStatus.reconnectIfNeeded(context)
    return OverlaySettings(
        mode, environment, config, OverlayPermissions.read(context),
        packages.associateWith { playerLabel(context, it) }.entries.sortedBy { it.value }.associate { it.toPair() },
        OverlayPreferences.displaySettings(context),
        OverlayPreferences.isLsposedEnabled(context) && packages.isNotEmpty() && sync.isSuccess,
        sync.exceptionOrNull()?.let { "LSPosed 同步失败，请检查模块后刷新" }
    )
}

private fun changeMode(context: Context, target: OverlayWorkMode, enabled: Boolean? = null) {
    val environment = readPlaybackEnvironment(context)
    when (target) {
        OverlayWorkMode.Root -> if (enabled != false) {
            val result = RootOverlayAuthorization.grant(context)
            check(result.ready) { result.message }
        }
        OverlayWorkMode.Lsposed -> {
            environment.issue?.let { error(it) }
            if (enabled != false) {
                check(Remote.scopedPlayers(environment.packages, context.packageName).isNotEmpty()) {
                    "请在 LSPosed 作用域中勾选播放器后重试"
                }
            }
        }
        OverlayWorkMode.Normal -> if (enabled == true) {
            check(OverlayPermissions.read(context).ready) { "请先完成系统授权" }
        }
    }
    VideoShellInjectionConfigPublisher.changeOverlay(context, target, environment.overlay,
        lsposedEnabled = enabled.takeIf { target == OverlayWorkMode.Lsposed })
    if (target.usesSystemWindow && enabled != null) {
        val saved = OverlayPreferences.save(context, OverlayPreferences.read(context).copy(enabled = enabled))
        check(saved.enabled == enabled) { "系统权限已变化，请重新检查" }
    }
}

@Composable
fun PlayerOverlayScreen(onBack: () -> Unit, onOpenRunMode: () -> Unit) {
    val activityContext = LocalContext.current
    val context = activityContext.applicationContext
    val scope = rememberCoroutineScope()
    val refresh = rememberPlaybackRefresh()
    var settings by remember { mutableStateOf<OverlaySettings?>(null) }
    var loading by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<OverlayWorkMode?>(null) }
    var problem by remember(refresh.revision) { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PlaybackPrompt?>(null) }
    var showStyle by rememberSaveable { mutableStateOf(false) }
    val connected by OverlayStatus.connected.collectAsStateWithLifecycle()
    val busy = loading || pending != null

    LaunchedEffect(refresh.revision, pending) {
        if (pending != null) return@LaunchedEffect
        loading = true
        runCatchingCancellable { withContext(Dispatchers.IO) { readOverlaySettings(context) } }
            .onSuccess { settings = it }
            .onFailure { problem = it.message ?: "读取设置失败，请刷新重试" }
        loading = false
    }

    fun change(target: OverlayWorkMode, enabled: Boolean? = null) {
        if (busy) return
        if (target == OverlayWorkMode.Root && enabled != false && settings?.environment?.runMode != RunMode.Root) {
            prompt = PlaybackPrompt.rootRequired(onOpenRunMode)
            return
        }
        pending = target
        scope.launch {
            runCatchingCancellable { withContext(Dispatchers.IO) { changeMode(context, target, enabled) } }
                .onSuccess { refresh.request() }
                .onFailure {
                    val title = when {
                        enabled == false -> "关闭悬浮窗弹幕失败"
                        enabled == true -> "无法启用悬浮窗弹幕"
                        else -> "无法切换到 ${target.label} 模式"
                    }
                    prompt = PlaybackPrompt(title, it.message ?: "请检查授权后重试")
                }
            pending = null
        }
    }

    PlaybackPromptDialog(prompt) { prompt = null }
    PlaybackSettingsPage("悬浮窗弹幕", "跟随播放器进度显示弹幕", busy, onBack, refresh) {
        val state = settings
        if (state == null) {
            problem?.let { SettingsItem("重试", subtitle = it, icon = Icons.Rounded.Info, onClick = refresh::request) }
            return@PlaybackSettingsPage
        }
        val mode = state.mode
        val normal = mode == OverlayWorkMode.Normal
        val missingPermissions = normal && !state.permissions.ready
        val canEnable = !missingPermissions && !state.needsPlayer
        SettingsGroup(title = "工作方式") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                val modes = OverlayWorkMode.entries
                modes.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = mode == option,
                        onClick = { if (option != mode) change(option) },
                        enabled = !busy,
                        icon = {},
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size)
                    ) { Text(option.label, style = MaterialTheme.typography.labelLarge) }
                }
            }
            val summary = when {
                pending == OverlayWorkMode.Root -> "正在检查 Root 并自动授权…"
                pending != null -> "正在保存…"
                missingPermissions -> "请在下方完成三项长期授权"
                state.needsPlayer -> if (mode.usesSystemWindow) "请先添加播放器" else "请先在 LSPosed 勾选播放器"
                mode == OverlayWorkMode.Lsposed -> "模块已激活 · 在播放器内显示"
                mode == OverlayWorkMode.Root && !state.permissions.ready -> "开启时通过 Root 自动授权"
                state.enabled && !connected -> "正在连接媒体监听服务"
                state.enabled -> "媒体监听已连接"
                mode == OverlayWorkMode.Root -> "通过 Root 自动配置系统权限"
                else -> "系统权限已就绪"
            }
            SettingsSwitchItem("启用悬浮窗弹幕", subtitle = summary, icon = Icons.Rounded.Subtitles,
                checked = state.enabled, enabled = !busy && (state.enabled || canEnable),
                disabledOnClick = {
                    if (!busy) {
                        prompt = when {
                            missingPermissions -> {
                                val missing = state.permissions.missing
                                PlaybackPrompt("请先完成系统授权",
                                    "还需开启${missing.joinToString("、") { it.label }}。", "去授权") {
                                    openOverlayPermission(activityContext, missing.first()) { prompt = it }
                                }
                            }
                            mode == OverlayWorkMode.Lsposed -> PlaybackPrompt("请先勾选播放器",
                                "在 LSPosed 的弹幕API 模块作用域中勾选播放器，然后重新打开播放器。")
                            else -> PlaybackPrompt("请先添加播放器", "在「生效播放器」中添加要显示弹幕的应用。")
                        }
                    }
                },
                onCheckedChange = { change(mode, it) })
            (problem ?: state.syncIssue)?.let { message ->
                Text(message, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        if (normal) OverlayPermissionList(state.permissions) { prompt = it }
        OverlayPlayerList(state.players, state.config.takeIf { mode.usesSystemWindow }) { updated ->
            OverlayPreferences.save(context, updated)
            refresh.request()
        }
        SettingsGroup {
            val display = state.display
            SettingsItem("弹幕样式与时间轴", icon = Icons.Rounded.Tune,
                subtitle = "${display.style.size} dp · ${display.style.speedQuarter / 4f} 倍速",
                onClick = { showStyle = !showStyle },
                trailing = { ExpandIcon(showStyle) })
            if (showStyle) {
                OverlayDisplayControls(display) { setting, direction ->
                    OverlayPreferences.adjustDisplay(context, null, setting, direction)
                    settings = state.copy(display = OverlayPreferences.displaySettings(context))
                    VideoShellInjectionConfigPublisher.publishOverlayAsync(context)
                }
            }
            if (mode.usesSystemWindow && state.enabled) {
                val result by OverlayStatus.lastResult.collectAsStateWithLifecycle()
                val rate by OverlayStatus.lastRateSync.collectAsStateWithLifecycle()
                val sync = rate?.takeIf { connected && state.config.allows(it.pkg) }
                SettingsDivider()
                SettingsItem("播放同步", subtitle = sync?.let { "倍速已同步 · ${it.source.label}" } ?: "等待播放器提供进度",
                    icon = Icons.Rounded.Speed)
                if (result.isNotBlank()) {
                    SettingsDivider()
                    SettingsItem("最近匹配", subtitle = result, icon = Icons.Rounded.Subtitles)
                }
            }
        }
    }
}

@Composable
internal fun ExpandIcon(expanded: Boolean) {
    Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (expanded) "收起" else "展开")
}
