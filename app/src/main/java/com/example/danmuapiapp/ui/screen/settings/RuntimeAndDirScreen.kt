package com.example.danmuapiapp.ui.screen.settings

import com.example.danmuapiapp.data.service.ShizukuAccess
import com.example.danmuapiapp.data.service.NodeRecoveryHistory
import com.example.danmuapiapp.ui.component.AppToast


import com.example.danmuapiapp.ui.component.AppDialog
import com.example.danmuapiapp.ui.component.AppDialogStyle
import com.example.danmuapiapp.ui.component.AppDialogTone

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.danmuapiapp.data.service.NodeKeepAlivePrefs
import com.example.danmuapiapp.data.service.NormalModeRuntimeProfiles
import com.example.danmuapiapp.domain.model.KeepAliveHeartbeatMode
import com.example.danmuapiapp.domain.model.NormalModeStabilityMode
import com.example.danmuapiapp.domain.model.NormalNotificationBehavior
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.domain.model.ServiceStatus
import com.example.danmuapiapp.ui.screen.home.NormalModeKeepAliveGuideNavigator
import com.example.danmuapiapp.ui.component.SettingsDivider
import com.example.danmuapiapp.ui.component.SettingsGroup
import com.example.danmuapiapp.ui.component.SettingsItem
import com.example.danmuapiapp.ui.component.SettingsValueItem
import com.example.danmuapiapp.ui.component.SettingsPageHeader
import androidx.compose.ui.graphics.Color
import com.example.danmuapiapp.ui.component.SettingsSwitchItem
import com.example.danmuapiapp.ui.component.liquid.AppGlassAssistChip
import com.example.danmuapiapp.ui.component.liquid.AppGlassButton

@Composable
fun RuntimeAndDirScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.runtimeState.collectAsStateWithLifecycle()
    val heartbeatEnabled by viewModel.keepAliveHeartbeatEnabled.collectAsStateWithLifecycle()
    val heartbeatMode by viewModel.keepAliveHeartbeatMode.collectAsStateWithLifecycle()
    val heartbeatIntervalMinutes by viewModel.keepAliveHeartbeatIntervalMinutes.collectAsStateWithLifecycle()
    val normalModeStabilityMode by viewModel.normalModeStabilityMode.collectAsStateWithLifecycle()
    val normalNotificationBehavior by viewModel.normalNotificationBehavior.collectAsStateWithLifecycle()
    val serviceNotificationInfoEnabled by viewModel.serviceNotificationInfoEnabled.collectAsStateWithLifecycle()
    val rootNotificationEnabled by viewModel.rootNotificationEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shizukuStatus by ShizukuAccess.status.collectAsStateWithLifecycle()
    val recoverySummary by NodeRecoveryHistory.summary.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isModeSwitching = state.status == ServiceStatus.Starting ||
        state.status == ServiceStatus.Stopping ||
        viewModel.isRunModeSwitching

    var showEnableRootAutoStartDialog by remember { mutableStateOf(false) }
    var showDisableRootAutoStartDialog by remember { mutableStateOf(false) }
    var showKeepAliveGuideDialog by remember { mutableStateOf(false) }
    var isBatteryWhitelisted by remember {
        mutableStateOf(NormalModeKeepAliveGuideNavigator.isIgnoringBatteryOptimizations(context))
    }
    val keepAliveManufacturer = remember { NormalModeKeepAliveGuideNavigator.manufacturerName() }
    val recentsLockHint = remember { NormalModeKeepAliveGuideNavigator.recentsLockHint() }
    val autoStartHint = remember { NormalModeKeepAliveGuideNavigator.autoStartHint() }
    val heartbeatPresetMinutes = remember { listOf(5, 15, 30, 60, 120) }
    val effectiveSystemIntervalMinutes = heartbeatIntervalMinutes
        .coerceAtLeast(NodeKeepAlivePrefs.HEARTBEAT_INTERVAL_SYSTEM_MIN_MINUTES)
    var heartbeatInput by rememberSaveable(heartbeatIntervalMinutes) {
        mutableStateOf(heartbeatIntervalMinutes.toString())
    }
    val workDirInfo = viewModel.workDirInfo
    val normalRuntimeProfile = remember(
        normalModeStabilityMode,
        workDirInfo.normalBaseDir.absolutePath,
        state.runMode
    ) {
        NormalModeRuntimeProfiles.current(context)
    }

    LaunchedEffect(viewModel.operationMessage) {
        viewModel.operationMessage?.let { message ->
            AppToast.show(message)
            viewModel.dismissMessage()
        }
    }

    LaunchedEffect(state.runMode, state.status) {
        if (state.runMode == RunMode.Shizuku) ShizukuAccess.refresh()
        if (state.runMode == RunMode.Normal) NodeRecoveryHistory.refresh(context)
    }

    LaunchedEffect(state.runMode) {
        viewModel.refreshRuntimeRelatedStates()
        if (state.runMode == RunMode.Normal) {
            isBatteryWhitelisted = NormalModeKeepAliveGuideNavigator.isIgnoringBatteryOptimizations(context)
        }
    }

    DisposableEffect(lifecycleOwner, state.runMode, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (state.runMode == RunMode.Shizuku) ShizukuAccess.refresh()
                viewModel.refreshRuntimeRelatedStates()
                if (state.runMode == RunMode.Normal) {
                    isBatteryWhitelisted = NormalModeKeepAliveGuideNavigator.isIgnoringBatteryOptimizations(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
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
                title = "运行模式",
                subtitle = if (state.runMode == RunMode.Shizuku) "Shizuku 独立服务" else "Shizuku 会以高权限运行核心，请仅使用可信核心",
                onBack = onBack
            )

            SettingsGroup(title = "运行模式") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        RunMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = state.runMode == mode,
                                onClick = {
                                    viewModel.updateRunMode(mode)
                                },
                                enabled = !isModeSwitching,
                                shape = SegmentedButtonDefaults.itemShape(index, RunMode.entries.size)
                            ) {
                                Text(mode.label)
                            }
                        }
                    }
                }
            }

            if (state.runMode == RunMode.Shizuku) {
                SettingsGroup(title = "Shizuku 独立服务") {
                    SettingsValueItem(
                        title = "授权状态",
                        value = shizukuStatus,
                        icon = Icons.Rounded.Verified
                    )
                    Text(
                        text = "服务由 Shizuku 独立运行，划掉应用后可继续提供弹幕。请只使用可信核心。重启设备后需重新启动 Shizuku 和服务。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                return@Column
            }

            if (state.runMode == RunMode.Normal) {
                SettingsGroup(title = "服务守护") {
                    Text(
                        text = recoverySummary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }

            SettingsGroup(title = "开机自启方案") {
                if (state.runMode == RunMode.Normal) {
                    SettingsSwitchItem(
                        title = "开机自启",
                        subtitle = "重启手机后自动启动前台服务",
                        icon = Icons.Rounded.PowerSettingsNew,
                        checked = viewModel.normalBootAutoStartEnabled,
                        onCheckedChange = viewModel::setNormalBootAutoStart
                    )
                    SettingsDivider()
                    SettingsItem(
                        title = "无障碍保活",
                        subtitle = if (viewModel.a11yEnabled) {
                            "已启用，点击可管理"
                        } else {
                            "未启用，点击前往系统设置开启"
                        },
                        icon = Icons.Rounded.AccessibilityNew,
                        onClick = {
                            viewModel.prepareAccessibilitySetup()
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            }.onFailure {
                                viewModel.postMessage("无法打开无障碍设置")
                            }
                        }
                    )
                    SettingsDivider()
                    SettingsSwitchItem(
                        title = "心跳兜底检查（默认关闭）",
                        subtitle = if (heartbeatEnabled) {
                            when (heartbeatMode) {
                                KeepAliveHeartbeatMode.Accessibility -> {
                                    "已开启：无障碍心跳，每 ${heartbeatIntervalMinutes} 分钟检查一次"
                                }
                                KeepAliveHeartbeatMode.System -> {
                                    "约每 ${effectiveSystemIntervalMinutes} 分钟检查，休眠时延后，无需无障碍"
                                }
                            }
                        } else {
                            "未启用额外的心跳检查，保留服务自身的恢复机制"
                        },
                        icon = Icons.Rounded.PowerSettingsNew,
                        checked = heartbeatEnabled,
                        onCheckedChange = { viewModel.setKeepAliveHeartbeatEnabled(it) }
                    )
                    if (heartbeatEnabled) {
                        SettingsDivider(startIndent = 16.dp)
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "心跳模式",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                KeepAliveHeartbeatMode.entries.forEachIndexed { index, mode ->
                                    SegmentedButton(
                                        selected = heartbeatMode == mode,
                                        onClick = { viewModel.setKeepAliveHeartbeatMode(mode) },
                                        shape = SegmentedButtonDefaults.itemShape(
                                            index = index,
                                            count = KeepAliveHeartbeatMode.entries.size
                                        )
                                    ) {
                                        Text(mode.label)
                                    }
                                }
                            }
                            Text(
                                text = if (heartbeatMode == KeepAliveHeartbeatMode.System) {
                                    "系统定时模式会受 Doze 和厂商省电影响，触发时间可能延后。"
                                } else {
                                    "无障碍模式由保活服务内定时触发，适合对恢复速度要求更高的场景。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "心跳间隔（分钟）",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                heartbeatPresetMinutes.forEach { preset ->
                                    AppGlassAssistChip(
                                        onClick = {
                                            heartbeatInput = preset.toString()
                                            viewModel.setKeepAliveHeartbeatIntervalMinutes(preset)
                                        },
                                        label = { Text("$preset") }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = heartbeatInput,
                                onValueChange = { input ->
                                    heartbeatInput = input.filter { it.isDigit() }.take(4)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("自定义分钟") },
                                placeholder = { Text("例如 20") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                AppGlassButton(
                                    onClick = {
                                        val parsed = heartbeatInput.toIntOrNull()
                                        if (parsed == null) {
                                            viewModel.postMessage("请输入有效的心跳分钟数")
                                        } else {
                                            viewModel.setKeepAliveHeartbeatIntervalMinutes(parsed)
                                        }
                                    }
                                ) {
                                    Text("应用间隔")
                                }
                            }
                            if (heartbeatMode == KeepAliveHeartbeatMode.System) {
                                Text(
                                    text = "系统定时模式最小按 ${NodeKeepAlivePrefs.HEARTBEAT_INTERVAL_SYSTEM_MIN_MINUTES} 分钟执行。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        SettingsDivider()
                    } else {
                        SettingsDivider()
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "运行稳定策略",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            NormalModeStabilityMode.entries.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = normalModeStabilityMode == mode,
                                    onClick = { viewModel.setNormalModeStabilityMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = NormalModeStabilityMode.entries.size
                                    )
                                ) {
                                    Text(mode.label)
                                }
                            }
                        }
                        Text(
                            text = normalModeStabilitySummary(normalModeStabilityMode, normalRuntimeProfile),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingsDivider()
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "服务通知行为",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            NormalNotificationBehavior.entries.forEachIndexed { index, behavior ->
                                SegmentedButton(
                                    selected = normalNotificationBehavior == behavior,
                                    onClick = { viewModel.setNormalNotificationBehavior(behavior) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = NormalNotificationBehavior.entries.size
                                    )
                                ) {
                                    Text(behavior.label)
                                }
                            }
                        }
                        Text(
                            text = normalNotificationBehavior.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingsDivider()
                    SettingsItem(
                        title = "保活建议",
                        subtitle = if (isBatteryWhitelisted) {
                            "已放行电池策略，可查看上锁/自启动等可选建议"
                        } else {
                            "建议先设置电池不受限制，再按需配置上锁与自启动"
                        },
                        icon = Icons.Rounded.PowerSettingsNew,
                        onClick = { showKeepAliveGuideDialog = true }
                    )
                } else if (state.runMode == RunMode.Root) {
                    SettingsSwitchItem(
                        title = "开机自启（模块）",
                        subtitle = if (viewModel.rootBootAutoStartEnabled) {
                            "已开启：开机后以 Root 触发一次启动"
                        } else {
                            "关闭：不开机自动启动"
                        },
                        icon = Icons.Rounded.Verified,
                        checked = viewModel.rootBootAutoStartEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) showEnableRootAutoStartDialog = true
                            else showDisableRootAutoStartDialog = true
                        }
                    )
                    if (viewModel.isRootAutoStartOperating) {
                        SettingsDivider(startIndent = 16.dp)
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                text = "正在处理 Root 模块...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            SettingsGroup(title = "服务通知") {
                SettingsSwitchItem(
                    title = "显示接口信息",
                    subtitle = if (serviceNotificationInfoEnabled) {
                        "已开启：通知显示运行状态和接口地址"
                    } else {
                        "关闭：通知仅显示运行状态"
                    },
                    icon = Icons.Rounded.Info,
                    checked = serviceNotificationInfoEnabled,
                    onCheckedChange = { viewModel.setServiceNotificationInfoEnabled(it) }
                )
                if (state.runMode == RunMode.Root) {
                    SettingsDivider()
                    SettingsSwitchItem(
                        title = "Root 模式显示通知",
                        subtitle = if (rootNotificationEnabled) {
                            "已开启：Root 服务运行时显示通知；开启接口信息后显示接口地址"
                        } else {
                            "关闭：Root 模式不在通知栏显示状态"
                        },
                        icon = Icons.Rounded.Notifications,
                        checked = rootNotificationEnabled,
                        onCheckedChange = { viewModel.setRootNotificationEnabled(it) }
                    )
                }
            }
        }
    }

    if (showEnableRootAutoStartDialog) {
        AppDialog(
            onDismissRequest = { showEnableRootAutoStartDialog = false },
            style = AppDialogStyle.Confirm,
            tone = AppDialogTone.Brand,
            title = { Text("开启开机自启") },
            text = {
                Text("将安装 Magisk/KernelSU 模块，开机后以 Root 触发一次启动，不轮询保活，更省电。")
            },
            confirmButton = {
                AppGlassButton(onClick = {
                    showEnableRootAutoStartDialog = false
                    viewModel.enableRootBootAutoStart()
                }) { Text("安装并开启") }
            },
            dismissButton = {
                AppGlassButton(onClick = { showEnableRootAutoStartDialog = false }) { Text("取消") }
            }
        )
    }

    if (showDisableRootAutoStartDialog) {
        AppDialog(
            onDismissRequest = { showDisableRootAutoStartDialog = false },
            style = AppDialogStyle.Selection,
            tone = AppDialogTone.Warning,
            title = { Text("关闭开机自启") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("你可以仅关闭自启（保留模块），或直接卸载模块。")
                    AppGlassButton(onClick = {
                        showDisableRootAutoStartDialog = false
                        viewModel.disableRootBootAutoStart(uninstallModule = true)
                    }) {
                        Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("卸载模块并关闭")
                    }
                }
            },
            confirmButton = {
                AppGlassButton(onClick = {
                    showDisableRootAutoStartDialog = false
                    viewModel.disableRootBootAutoStart(uninstallModule = false)
                }) { Text("仅关闭") }
            },
            dismissButton = {
                AppGlassButton(onClick = { showDisableRootAutoStartDialog = false }) { Text("取消") }
            }
        )
    }

    if (showKeepAliveGuideDialog && state.runMode == RunMode.Normal) {
        AppDialog(
            onDismissRequest = { showKeepAliveGuideDialog = false },
            style = AppDialogStyle.Selection,
            tone = AppDialogTone.Info,
            title = { Text("保活建议") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "当前厂商：$keepAliveManufacturer",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AppGlassButton(
                        onClick = {
                            val opened = NormalModeKeepAliveGuideNavigator.requestIgnoreBatteryOptimization(context) ||
                                NormalModeKeepAliveGuideNavigator.openAppBatterySettings(context)
                            if (!opened) {
                                viewModel.postMessage("无法打开电池设置，请手动进入应用信息将电池改为不受限制")
                            } else {
                                isBatteryWhitelisted =
                                    NormalModeKeepAliveGuideNavigator.isIgnoringBatteryOptimizations(context)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("电池不受限制")
                    }
                    AppGlassButton(
                        onClick = { viewModel.postMessage(recentsLockHint) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("最近任务上锁（可选）")
                    }
                    AppGlassButton(
                        onClick = {
                            val opened = NormalModeKeepAliveGuideNavigator.openAutoStartSettings(context)
                            if (!opened) {
                                viewModel.postMessage("未找到自启动管理页，请在系统设置中手动允许本应用自启动")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("自启动权限（可选）")
                    }
                    AppGlassButton(
                        onClick = {
                            val opened = NormalModeKeepAliveGuideNavigator.openVendorGuide(context)
                            if (!opened) {
                                viewModel.postMessage("无法打开浏览器，请手动访问 dontkillmyapp.com 查看厂商教程")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("查看厂商后台教程")
                    }
                    Text(
                        autoStartHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                AppGlassButton(onClick = { showKeepAliveGuideDialog = false }) { Text("完成") }
            }
        )
    }
}


private fun normalModeStabilitySummary(
    mode: NormalModeStabilityMode,
    profile: com.example.danmuapiapp.data.service.NormalModeRuntimeProfile
): String {
    return when (mode) {
        NormalModeStabilityMode.Auto -> {
            val reasons = listOfNotNull(
                "低内存设备".takeIf { profile.lowRamDevice },
                "共享存储目录".takeIf { profile.slowStorageWorkDir }
            )
            if (profile.conservativeMode) {
                val reasonText = if (reasons.isEmpty()) {
                    "当前环境"
                } else {
                    reasons.joinToString("、")
                }
                "自动模式下当前已启用稳定优先：关闭 worker 和热更新，并降低刷新频率。原因：$reasonText。"
            } else {
                "自动模式下当前保持性能优先：继续使用 worker 和热更新。"
            }
        }
        NormalModeStabilityMode.PreferStability -> {
            "已手动固定为稳定优先：关闭 worker 和热更新，并放宽启动等待时间。"
        }
        NormalModeStabilityMode.PreferPerformance -> {
            "已手动固定为性能优先：即使是低内存设备或共享存储目录，也不会主动降级。"
        }
    }
}
