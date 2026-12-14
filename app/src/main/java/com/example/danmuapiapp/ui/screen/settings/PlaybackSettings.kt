package com.example.danmuapiapp.ui.screen.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.danmuapiapp.data.overlay.OverlayEnvironment
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig as Remote
import com.example.danmuapiapp.data.service.VideoShellXposedServiceRegistry
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.ui.component.AppDialog
import com.example.danmuapiapp.ui.component.AppDialogStyle
import com.example.danmuapiapp.ui.component.SettingsPageHeader
import com.example.danmuapiapp.ui.component.liquid.AppGlassButton
import com.example.danmuapiapp.ui.component.liquid.AppGlassIconButton
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.launch

internal data class PlaybackEnvironment(
    val runMode: RunMode,
    val issue: String? = null,
    val framework: String = "",
    val packages: Set<String> = emptySet(),
    val remote: SharedPreferences? = null
) {
    val overlay get() = OverlayEnvironment(runMode, remote != null)
    val shells get() = packages.intersect(Remote.TARGET_PACKAGES)
    val shellIssue get() = when {
        runMode != RunMode.Root -> "请先将应用运行模式切换到 Root"
        issue != null -> issue
        shells.isEmpty() -> "请在 LSPosed 作用域勾选 FongMi 或 TVBox"
        else -> null
    }
}

internal fun readPlaybackEnvironment(context: Context): PlaybackEnvironment {
    val mode = RuntimeModePrefs.get(context)
    fun unavailable(message: String) = PlaybackEnvironment(mode, issue = message)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return unavailable("LSPosed 需要 Android 8.0 或更高版本")
    val service = VideoShellXposedServiceRegistry.currentService()
        ?: return unavailable("请在 LSPosed 中启用弹幕API 模块并重启本应用")
    return runCatching {
        val api = service.apiVersion
        if (api < Remote.MIN_SUPPORTED_API_VERSION) return unavailable("LSPosed 需要 API ${Remote.MIN_SUPPORTED_API_VERSION} 或更高版本")
        if (service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L) {
            return unavailable("当前框架不支持远程配置")
        }
        val name = runCatching { service.frameworkName }.getOrNull().orEmpty().ifBlank { "LSPosed" }
        val version = runCatching { service.frameworkVersion }.getOrNull().orEmpty()
        PlaybackEnvironment(
            runMode = mode,
            framework = "$name $version · API $api",
            packages = service.scope.toSet(),
            remote = service.getRemotePreferences(Remote.PREF_GROUP)
        )
    }.getOrElse { unavailable("无法读取 LSPosed 配置，请检查模块后刷新") }
}

internal class PlaybackRefresh {
    var revision by mutableIntStateOf(0)
        private set
    fun request() { revision++ }
}

internal data class PlaybackPrompt(
    val title: String,
    val message: String,
    val confirmLabel: String = "知道了",
    val onConfirm: (() -> Unit)? = null
) {
    companion object {
        fun rootRequired(onOpenRunMode: () -> Unit) = PlaybackPrompt(
            "请先切换到 Root 模式",
            "应用当前使用普通模式。请前往「运行模式」选择 Root，并允许应用获取 Root 权限。",
            "前往设置", onOpenRunMode
        )
    }
}

@Composable
internal fun PlaybackPromptDialog(prompt: PlaybackPrompt?, onDismiss: () -> Unit) {
    if (prompt == null) return
    AppDialog(
        onDismissRequest = onDismiss,
        style = AppDialogStyle.Confirm,
        title = { Text(prompt.title) },
        text = { Text(prompt.message) },
        confirmButton = {
            AppGlassButton(onClick = {
                onDismiss()
                prompt.onConfirm?.invoke()
            }) { Text(prompt.confirmLabel) }
        },
        dismissButton = if (prompt.onConfirm == null) null else ({
            TextButton(onClick = onDismiss) { Text("取消") }
        })
    )
}

@Composable
internal fun rememberPlaybackRefresh(): PlaybackRefresh {
    val refresh = remember { PlaybackRefresh() }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh.request() }
    DisposableEffect(refresh) {
        val remove = VideoShellXposedServiceRegistry.addListener { scope.launch { refresh.request() } }
        onDispose { remove() }
    }
    return refresh
}

@Composable
internal fun PlaybackSettingsPage(
    title: String,
    subtitle: String,
    busy: Boolean,
    onBack: () -> Unit,
    refresh: PlaybackRefresh,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsPageHeader(title, subtitle, onBack) {
            AppGlassIconButton(onClick = refresh::request, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Refresh, "重新检查", Modifier.size(20.dp))
            }
        }
        content()
    }
}
