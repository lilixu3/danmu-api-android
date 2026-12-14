package com.example.danmuapiapp.ui.screen.settings

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.danmuapiapp.data.repository.runCatchingCancellable
import com.example.danmuapiapp.data.service.VideoShellInjectionConfigPublisher
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig as Remote
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.ui.component.SettingsDivider
import com.example.danmuapiapp.ui.component.SettingsGroup
import com.example.danmuapiapp.ui.component.SettingsItem
import com.example.danmuapiapp.ui.component.SettingsSwitchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ShellSettings(
    val environment: PlaybackEnvironment,
    val injection: Boolean = false,
    val autoPush: Boolean = false
)

private fun readShellSettings(context: Context): ShellSettings {
    val environment = readPlaybackEnvironment(context)
    val prefs = environment.remote
    if (environment.shellIssue != null || prefs == null) return ShellSettings(environment)
    return runCatching {
        check(VideoShellInjectionConfigPublisher.publishToPreferences(context, prefs))
        val enabled = prefs.getBoolean(Remote.KEY_INJECTION_ENABLED, true)
        ShellSettings(environment, enabled, enabled && prefs.getBoolean(Remote.KEY_AUTO_PUSH_ENABLED, true))
    }.getOrElse { ShellSettings(environment.copy(issue = "同步弹幕服务配置失败，请刷新重试")) }
}

@Composable
fun VideoShellInjectionSettingsScreen(onBack: () -> Unit, onOpenRunMode: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val refresh = rememberPlaybackRefresh()
    var settings by remember { mutableStateOf<ShellSettings?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<PlaybackPrompt?>(null) }
    LaunchedEffect(refresh.revision, saving) {
        if (saving) return@LaunchedEffect
        loading = true
        settings = withContext(Dispatchers.IO) { readShellSettings(context) }
        loading = false
    }

    fun save(injection: Boolean, autoPush: Boolean) {
        if (saving || loading) return
        saving = true
        scope.launch {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    val environment = readPlaybackEnvironment(context)
                    environment.shellIssue?.let { error(it) }
                    val remote = checkNotNull(environment.remote)
                    check(remote.edit().putBoolean(Remote.KEY_INJECTION_ENABLED, injection)
                        .putBoolean(Remote.KEY_AUTO_PUSH_ENABLED, injection && autoPush).commit()) {
                        "保存失败，请检查 LSPosed 连接"
                    }
                }
            }.onFailure { prompt = PlaybackPrompt("保存注入设置失败", it.message ?: "请检查 LSPosed 连接后重试") }
            saving = false
            refresh.request()
        }
    }

    PlaybackPromptDialog(prompt) { prompt = null }
    PlaybackSettingsPage("影视壳注入", "FongMi / TVBox 播放页", loading || saving, onBack, refresh) {
        val state = settings ?: return@PlaybackSettingsPage
        val environment = state.environment
        val issue = environment.shellIssue
        val needsRoot = environment.runMode != RunMode.Root
        fun showRequirement() {
            if (loading || saving) return
            prompt = when {
                needsRoot -> PlaybackPrompt.rootRequired(onOpenRunMode)
                issue != null -> PlaybackPrompt("影视壳注入未就绪", issue)
                else -> PlaybackPrompt("请先启用影视壳注入", "开启影视壳注入后，即可设置自动推送弹幕。")
            }
        }
        SettingsGroup {
            SettingsItem(
                title = when {
                    needsRoot -> "切换运行模式"
                    environment.issue != null -> "LSPosed 未就绪"
                    issue != null -> "尚未选择影视壳"
                    else -> "LSPosed 已就绪"
                },
                subtitle = issue ?: environment.framework,
                icon = when {
                    needsRoot -> Icons.Rounded.PowerSettingsNew
                    issue != null -> Icons.Rounded.Info
                    else -> Icons.Rounded.CheckCircle
                },
                onClick = if (needsRoot) onOpenRunMode else null
            )
        }
        SettingsGroup(title = "播放页") {
            SettingsSwitchItem(
                title = "启用影视壳注入",
                subtitle = "显示「APP弹幕」搜索按钮",
                icon = Icons.Rounded.Subtitles,
                checked = state.injection,
                enabled = issue == null && !loading && !saving,
                disabledOnClick = ::showRequirement,
                onCheckedChange = { save(it, state.autoPush) }
            )
            SettingsDivider()
            SettingsSwitchItem(
                title = "自动推送弹幕",
                subtitle = if (state.injection) "播放时自动匹配并推送" else "开启注入后可用",
                icon = Icons.Rounded.Autorenew,
                checked = state.autoPush,
                enabled = state.injection && !loading && !saving,
                disabledOnClick = ::showRequirement,
                onCheckedChange = { save(true, it) }
            )
        }
        if (!needsRoot && environment.shells.isNotEmpty()) {
            SettingsGroup(title = "已选影视壳") {
                environment.shells.sorted().forEachIndexed { index, pkg ->
                    if (index > 0) SettingsDivider()
                    SettingsItem(if (pkg == "com.fongmi.android.tv") "FongMi" else "TVBox",
                        subtitle = pkg, icon = Icons.Rounded.Movie)
                }
            }
        }
    }
}
