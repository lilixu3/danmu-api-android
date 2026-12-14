package com.example.danmuapiapp.ui.screen.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.example.danmuapiapp.data.overlay.OverlayConfig
import com.example.danmuapiapp.data.overlay.OverlayMode
import com.example.danmuapiapp.data.overlay.OverlayPermission
import com.example.danmuapiapp.data.overlay.OverlayPermissions
import com.example.danmuapiapp.data.overlay.OverlayPreferences
import com.example.danmuapiapp.data.overlay.PlayerOverlayService
import com.example.danmuapiapp.ui.component.AppDialog
import com.example.danmuapiapp.ui.component.SettingsDivider
import com.example.danmuapiapp.ui.component.SettingsGroup
import com.example.danmuapiapp.ui.component.SettingsItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun OverlayPermissionList(permissions: OverlayPermissions, onPrompt: (PlaybackPrompt) -> Unit) {
    val context = LocalContext.current
    val missing = permissions.missing
    val total = OverlayPermission.entries.size
    var expanded by rememberSaveable(permissions.ready) { mutableStateOf(false) }
    SettingsGroup(title = if (permissions.ready) null else "长期授权 · ${total - missing.size}/$total") {
        if (permissions.ready) {
            SettingsItem("系统权限", subtitle = "三项已授权", icon = Icons.Rounded.Shield,
                onClick = { expanded = !expanded }, trailing = { ExpandIcon(expanded) })
            if (!expanded) return@SettingsGroup
            SettingsDivider()
        }
        OverlayPermission.entries.forEachIndexed { index, permission ->
            if (index > 0) SettingsDivider()
            val (icon, purpose) = when (permission) {
                OverlayPermission.Notifications -> Icons.Rounded.Notifications to "同步播放进度和暂停状态"
                OverlayPermission.Usage -> Icons.Rounded.QueryStats to "识别前台播放器"
                OverlayPermission.Window -> Icons.Rounded.PictureInPictureAlt to "在视频上显示弹幕"
            }
            SettingsItem(permission.label, subtitle = purpose, icon = icon,
                onClick = { openOverlayPermission(context, permission, onPrompt) },
                trailing = {
                    val color = MaterialTheme.colorScheme.primary
                    if (permission in missing) Text("去授权", style = MaterialTheme.typography.labelLarge, color = color)
                    else Icon(Icons.Rounded.CheckCircle, "已授权", tint = color)
                })
        }
    }
}

internal fun openOverlayPermission(context: Context, permission: OverlayPermission, onPrompt: (PlaybackPrompt) -> Unit) {
    val uri = Uri.fromParts("package", context.packageName, null)
    val intents = buildList {
        when (permission) {
            OverlayPermission.Notifications -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    val component = ComponentName(context, PlayerOverlayService::class.java)
                    add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()))
                }
                add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            OverlayPermission.Usage -> {
                add(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, uri))
                add(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            OverlayPermission.Window -> {
                add(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
                add(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
        }
    }
    if (intents.none { runCatching { context.startActivity(it) }.isSuccess }) {
        onPrompt(PlaybackPrompt("无法打开授权页面", "请在系统设置中为弹幕API 开启「${permission.label}」。"))
    }
}

internal fun playerLabel(context: Context, pkg: String): String {
    val manager = context.packageManager
    return OverlayPreferences.playerName(context, pkg).ifBlank {
        runCatching {
            @Suppress("DEPRECATION")
            manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }
}

@Composable
internal fun OverlayPlayerList(
    players: Map<String, String>,
    config: OverlayConfig?,
    onSave: (OverlayConfig) -> Unit
) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val blacklist = config?.mode == OverlayMode.Blacklist
    val title = when {
        config == null -> "LSPosed 作用域"
        blacklist -> "已排除的应用"
        else -> "生效播放器"
    }
    SettingsGroup(title = title) {
        if (config == null && players.isEmpty()) {
            SettingsItem("尚未选择播放器", subtitle = "在 LSPosed 作用域勾选播放器后，重新打开播放器", icon = Icons.Rounded.Movie)
        }
        players.entries.forEachIndexed { index, (pkg, label) ->
            if (index > 0) SettingsDivider()
            SettingsItem(title = label, subtitle = pkg.takeUnless { it == label }, icon = Icons.Rounded.Movie,
                onClick = if (config == null) null else ({ editing = pkg }))
        }
        if (config != null) {
            if (players.isNotEmpty()) SettingsDivider()
            SettingsItem(if (blacklist) "排除应用" else "添加播放器", icon = Icons.Rounded.Add, onClick = { editing = "" })
        }
    }
    val original = editing ?: return
    if (config == null) return
    var input by rememberSaveable(original) { mutableStateOf(original) }
    val pkg = input.trim()
    val error = when {
        pkg.isEmpty() -> null
        !OverlayPreferences.validPackage(pkg) -> "请输入完整应用包名"
        pkg in OverlayConfig.nativeHosts -> "该应用使用影视壳注入"
        pkg == context.packageName -> "不能选择弹幕API 本身"
        pkg != original && pkg in config.activeList -> "该应用已在名单中"
        else -> null
    }
    fun update(list: Set<String>) {
        onSave(config.withList(list))
        editing = null
    }
    AppDialog(
        onDismissRequest = { editing = null },
        title = { Text(when {
            original.isNotEmpty() -> "编辑应用"
            blacklist -> "排除应用"
            else -> "添加播放器"
        }) },
        text = {
            if (original.isEmpty() && !blacklist) {
                var choices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                LaunchedEffect(config.packages) {
                    choices = withContext(Dispatchers.IO) {
                        val intent = Intent(Intent.ACTION_VIEW).setType("video/*")
                        @Suppress("DEPRECATION")
                        runCatching { context.packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
                            .map { it.activityInfo.packageName }.distinct()
                            .filterNot { it in config.packages || it in OverlayConfig.nativeHosts || it == context.packageName }
                            .map { it to playerLabel(context, it) }.sortedBy { it.second }
                    }
                }
                choices.forEach { (id, name) ->
                    SettingsItem(name, subtitle = id, icon = Icons.Rounded.Movie, onClick = { update(config.packages + id) })
                }
            }
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("应用包名") },
                singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                isError = error != null, supportingText = { Text(error ?: "例如 com.netease.filmlytv") })
            if (original.isNotEmpty()) {
                TextButton(onClick = { update(config.activeList - original) }) {
                    Text("移出名单", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = { update(config.activeList - original + pkg) }, enabled = pkg.isNotEmpty() && error == null) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } }
    )
}
