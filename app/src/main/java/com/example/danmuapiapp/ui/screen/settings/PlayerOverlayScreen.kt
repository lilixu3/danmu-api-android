package com.example.danmuapiapp.ui.screen.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.danmuapiapp.data.overlay.*
import com.example.danmuapiapp.ui.component.*
import com.example.danmuapiapp.ui.screen.home.NormalModeKeepAliveGuideNavigator

@Composable
fun PlayerOverlayScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var config by remember { mutableStateOf(OverlayPreferences.read(context)) }
    var buttonVisibility by remember { mutableStateOf(OverlayPreferences.buttonVisibility(context)) }
    var display by remember { mutableStateOf(OverlayPreferences.displaySettings(context)) }
    var permissions by remember { mutableStateOf(OverlayPermissions.read(context)) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val connected by OverlayStatus.connected.collectAsStateWithLifecycle()
    val lastResult by OverlayStatus.lastResult.collectAsStateWithLifecycle()
    val rateSync by OverlayStatus.lastRateSync.collectAsStateWithLifecycle()
    var showPermissionDialog by rememberSaveable { mutableStateOf(false) }
    var waitingForAutoStartSettings by rememberSaveable { mutableStateOf(false) }
    var showAutoStartConfirmation by rememberSaveable { mutableStateOf(false) }

    fun save(value: OverlayConfig, playerName: Pair<String, String>? = null, hiddenButtonPackages: Set<String>? = null) {
        config = OverlayPreferences.save(context, value, playerName, hiddenButtonPackages)
        buttonVisibility = OverlayPreferences.buttonVisibility(context)
        if (value.enabled && !config.enabled) {
            permissions = OverlayPermissions.read(context)
            showPermissionDialog = !permissions.ready
        }
    }

    fun requestPermission(permission: OverlayPermission) {
        if (permission != OverlayPermission.AutoStart) {
            openOverlayPermission(context, permission)
            return
        }

        val wasConfirmed = permissions.autoStartConfirmed
        OverlayPreferences.setAutoStartConfirmed(context, false)
        permissions = OverlayPermissions.read(context)
        showPermissionDialog = false
        waitingForAutoStartSettings = NormalModeKeepAliveGuideNavigator.openAutoStartSettings(context)
        if (!waitingForAutoStartSettings) {
            OverlayPreferences.setAutoStartConfirmed(context, wasConfirmed)
            permissions = OverlayPermissions.read(context)
            showPermissionDialog = !permissions.ready
            android.widget.Toast.makeText(context, "未能打开自启动设置，请按页面提示手动开启", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = OverlayPermissions.read(context)
                config = OverlayPreferences.read(context)
                buttonVisibility = OverlayPreferences.buttonVisibility(context)
                display = OverlayPreferences.displaySettings(context)
                if (waitingForAutoStartSettings) {
                    waitingForAutoStartSettings = false
                    showAutoStartConfirmation = true
                }
                if (config.enabled && !permissions.ready) {
                    save(config.copy(enabled = false))
                    showPermissionDialog = !showAutoStartConfirmation
                }
                if (permissions.ready) showPermissionDialog = false
                OverlayStatus.reconnectIfNeeded(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val whitelist = config.mode == OverlayMode.Whitelist
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsPageHeader("播放器悬浮弹幕", "为没有弹幕功能的播放器叠加弹幕", onBack = onBack)
        Text("目前只适配网易爆米花（com.netease.filmlytv）。其他播放器暂不处理；播放器自带弹幕时，建议优先使用自带功能。",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(colors.primaryContainer, colors.tertiaryContainer)),
            RoundedCornerShape(24.dp)).padding(18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Subtitles, null, tint = colors.onPrimaryContainer)
            Column(Modifier.weight(1f)) {
                Text("启用悬浮弹幕", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
                val status = when {
                    !permissions.ready -> "尚缺 ${permissions.missing.size} 项权限"
                    !config.enabled -> "已关闭"
                    !config.canWatch -> "请添加播放器包名"
                    !connected -> "等待系统连接媒体监听服务"
                    config.mode == OverlayMode.Blacklist -> "已开启 · 黑名单模式"
                    else -> "已开启 · 白名单 ${config.packages.size} 个播放器"
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer)
            }
            Switch(
                checked = config.enabled && permissions.ready,
                onCheckedChange = { enabled ->
                    permissions = OverlayPermissions.read(context)
                    if (enabled && !permissions.ready) {
                        if (config.enabled) save(config.copy(enabled = false))
                        showPermissionDialog = true
                    } else {
                        save(config.copy(enabled = enabled))
                    }
                },
                modifier = Modifier.semantics { contentDescription = "启用悬浮弹幕" }
            )
        }
        SettingsGroup(title = "全局弹幕显示") {
            Text(
                "适用于所有悬浮弹幕播放器。可在播放器内单独调整。",
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            OverlayDisplayControls(display) { setting, direction ->
                OverlayPreferences.adjustDisplay(context, pkg = null, setting, direction)
                display = OverlayPreferences.displaySettings(context)
            }
        }
        SettingsGroup(title = "生效范围") {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    OverlayMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(selected = config.mode == mode, onClick = { editing = null; save(config.copy(mode = mode)) },
                            shape = SegmentedButtonDefaults.itemShape(index, OverlayMode.entries.size)) {
                            Text(if (mode == OverlayMode.Whitelist) "白名单" else "黑名单")
                        }
                    }
                }
                Text(if (whitelist) "名单内的播放器播放时自动加载弹幕。可在编辑播放器时设置是否显示悬浮窗按钮。"
                    else "名单外的播放器检测到播放时自动加载弹幕。已适配的影视壳沿用原有弹幕。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (!whitelist) {
                SettingsSwitchItem(
                    title = "显示悬浮窗按钮",
                    subtitle = "在名单外的播放器进入前台并检测到媒体会话时显示",
                    checked = buttonVisibility.showInBlacklist,
                    onCheckedChange = { visible ->
                        OverlayPreferences.setBlacklistButtonVisible(context, visible)
                        buttonVisibility = buttonVisibility.copy(showInBlacklist = visible)
                    }
                )
                SettingsDivider()
            }
            for (pkg in config.activeList.sorted()) {
                val name = remember(pkg, revision) { OverlayPreferences.playerName(context, pkg) }
                SettingsItem(title = name.ifBlank { pkg }, subtitle = pkg.takeIf { name.isNotEmpty() },
                    trailing = if (whitelist) {
                        {
                            Text(if (pkg in buttonVisibility.hiddenPackages) "按钮隐藏" else "按钮显示",
                                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    } else null,
                    icon = Icons.Rounded.Movie, onClick = { editing = pkg })
                SettingsDivider()
            }
            SettingsItem(title = if (whitelist) "添加播放器" else "排除应用", subtitle = "填写播放器名和 Android 包名", icon = Icons.Rounded.Add, onClick = { editing = "" })
        }
        SettingsGroup(title = "系统授权与后台运行") {
            PermissionItem(OverlayPermission.Notifications.label, "读取播放器提供的剧名和播放进度", Icons.Rounded.MusicVideo, permissions.notifications) {
                openOverlayPermission(context, OverlayPermission.Notifications)
            }
            SettingsDivider()
            PermissionItem(OverlayPermission.Usage.label, "确认播放器在前台，切换应用时收起弹幕", Icons.Rounded.Apps, permissions.usage) {
                openOverlayPermission(context, OverlayPermission.Usage)
            }
            SettingsDivider()
            PermissionItem(OverlayPermission.Window.label, "让弹幕显示在视频上方", Icons.Rounded.Layers, permissions.window) {
                requestPermission(OverlayPermission.Window)
            }
            SettingsDivider()
            PermissionItem(
                OverlayPermission.AutoStart.label,
                "防止系统清理后台监听。${NormalModeKeepAliveGuideNavigator.autoStartHint()} 返回后请手动确认，系统无法自动检查。",
                Icons.Rounded.PowerSettingsNew,
                permissions.autoStartConfirmed,
                grantedLabel = "已确认",
                missingLabel = "去设置"
            ) {
                requestPermission(OverlayPermission.AutoStart)
            }
        }
        SettingsGroup(title = "播放同步") {
            val confirmed = rateSync?.takeIf { config.allows(it.pkg) && permissions.ready && connected }
            SettingsItem(
                title = "跟随播放器倍速",
                subtitle = if (confirmed == null) {
                    "普通和 Root 模式均可读取播放器公开的倍速。只读到进度时，弹幕按时间轴同步。"
                } else {
                    val name = OverlayPreferences.playerName(context, confirmed.pkg).ifBlank { confirmed.pkg }
                    "最近确认 · $name · ${confirmed.source.label}"
                },
                icon = Icons.Rounded.Speed,
                trailing = {
                    Text(if (confirmed == null) "待检测" else "√ 已生效",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (confirmed == null) colors.onSurfaceVariant else colors.primary)
                }
            )
            Text("网易爆米花未公开倍速时，可在 LSPosed 中手动将它加入模块作用域，读取播放器内部倍速。",
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        SettingsGroup(title = "最近匹配") {
            SettingsItem(title = lastResult.ifBlank { "暂无匹配记录" },
                subtitle = "启动本地弹幕 API 后播放视频。未播放时按钮先完整显示 3 秒，开始播放时自动贴边。拖动可移动，点击可打开面板。", icon = Icons.Rounded.History)
        }
    }
    if (showPermissionDialog && !permissions.ready) {
        AppDialog(
            onDismissRequest = { showPermissionDialog = false },
            icon = { Icon(Icons.Rounded.Shield, null) },
            title = { Text("请完成授权和后台设置") },
            supportingText = { Text("启用悬浮弹幕需要以下系统授权，并允许应用后台自启动。") },
            text = {
                for (permission in permissions.missing) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(permission.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { requestPermission(permission) }) {
                            Text(if (permission == OverlayPermission.AutoStart) "去设置" else "去授权")
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { showPermissionDialog = false }) { Text("知道了") } }
        )
    }
    if (showAutoStartConfirmation) {
        AppDialog(
            onDismissRequest = { showAutoStartConfirmation = false },
            icon = { Icon(Icons.Rounded.PowerSettingsNew, null) },
            title = { Text("确认后台自启动") },
            supportingText = {
                Text("请在刚打开的系统设置中允许本应用后台自启动，然后返回并确认。Android 没有统一接口读取各厂商的自启动状态。")
            },
            confirmButton = {
                Button(onClick = {
                    OverlayPreferences.setAutoStartConfirmed(context, true)
                    permissions = OverlayPermissions.read(context)
                    showAutoStartConfirmation = false
                    showPermissionDialog = !permissions.ready
                }) { Text("已开启") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAutoStartConfirmation = false
                    requestPermission(OverlayPermission.AutoStart)
                }) { Text("重新打开设置") }
            }
        )
    }
    editing?.let { original ->
        PlayerPackageDialog(original, config.activeList, OverlayPreferences.playerName(context, original),
            whitelist, original !in buttonVisibility.hiddenPackages,
            onDismiss = { editing = null },
            onSave = { pkg, name, showButton ->
                val hidden = if (whitelist) {
                    val kept = buttonVisibility.hiddenPackages - original
                    if (showButton) kept - pkg else kept + pkg
                } else null
                save(config.withList(config.activeList - original + pkg), pkg to name, hidden)
                revision++
                editing = null
            },
            onRemove = { save(config.withList(config.activeList - original)); editing = null })
    }
}

@Composable
private fun PermissionItem(
    title: String,
    detail: String,
    icon: ImageVector,
    granted: Boolean,
    grantedLabel: String = "已授权",
    missingLabel: String = "去授权",
    onClick: () -> Unit
) {
    SettingsItem(title = title, subtitle = detail, icon = icon, onClick = onClick, trailing = {
        Text(if (granted) grantedLabel else missingLabel, style = MaterialTheme.typography.labelMedium,
            color = if (granted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
    })
}

private fun openOverlayPermission(context: Context, permission: OverlayPermission) {
    when (permission) {
        OverlayPermission.Notifications -> openSystemSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        OverlayPermission.Usage -> openSystemSettings(context, Settings.ACTION_USAGE_ACCESS_SETTINGS)
        OverlayPermission.AutoStart -> NormalModeKeepAliveGuideNavigator.openAutoStartSettings(context)
        OverlayPermission.Window -> openSystemSettings(
            context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")
        )
    }
}

private fun openSystemSettings(context: Context, action: String, uri: Uri? = null) {
    val opened = runCatching { context.startActivity(Intent(action, uri)) }.isSuccess
    if (!opened && runCatching { context.startActivity(Intent(action)) }.isFailure) {
        android.widget.Toast.makeText(context, "此设备未提供对应设置入口", android.widget.Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun PlayerPackageDialog(original: String, packages: Set<String>, initialName: String, whitelist: Boolean,
                                initialShowButton: Boolean, onDismiss: () -> Unit,
                                onSave: (String, String, Boolean) -> Unit, onRemove: () -> Unit) {
    var input by rememberSaveable(original) { mutableStateOf(original) }
    var name by rememberSaveable(original) { mutableStateOf(initialName) }
    var showButton by rememberSaveable(original) { mutableStateOf(initialShowButton) }
    val pkg = input.trim()
    val error = when {
        pkg.isBlank() -> null
        !OverlayPreferences.validPackage(pkg) -> "请输入完整包名，例如 org.videolan.vlc"
        pkg != original && pkg in packages -> "该包名已在名单中"
        else -> null
    }
    AppDialog(onDismissRequest = onDismiss, title = { Text(if (!whitelist) "排除应用" else if (original.isEmpty()) "添加播放器" else "编辑播放器") },
        text = {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("播放器名") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("包名") }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), isError = error != null,
                supportingText = { Text(error ?: "例如 org.videolan.vlc") })
            if (whitelist) {
                SettingsSwitchItem(
                    title = "显示悬浮窗按钮",
                    subtitle = "播放器进入前台时显示",
                    checked = showButton,
                    onCheckedChange = { showButton = it }
                )
            }
            if (original.isNotEmpty()) TextButton(onClick = onRemove) { Text("移出名单", color = MaterialTheme.colorScheme.error) }
        }, confirmButton = { Button(onClick = { onSave(pkg, name.trim(), showButton) }, enabled = pkg.isNotEmpty() && error == null && name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
