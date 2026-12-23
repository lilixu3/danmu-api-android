package com.example.danmuapiapp.ui.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.danmuapiapp.domain.model.CoreDependencyRepairRequest
import com.example.danmuapiapp.domain.model.CoreDependencyRepairOrigin
import com.example.danmuapiapp.ui.component.liquid.AppGlassButton
import com.example.danmuapiapp.ui.component.liquid.AppGlassDangerButton

@Composable
fun CoreDependencyRepairHost(
    request: CoreDependencyRepairRequest?,
    showRequiredPrompt: Boolean,
    showRepairDialog: Boolean,
    onOpenRepair: () -> Unit,
    onDismissRequiredPrompt: () -> Unit,
    onOnlineRepair: () -> Unit,
    onRepairFromArchive: (String) -> Unit,
    onCancelMutation: () -> Unit,
    onDismissRepairDialog: () -> Unit
) {
    val archiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { onRepairFromArchive(it.toString()) }
    }
    request ?: return
    if (request.missingDependencies.isEmpty()) return

    if (showRequiredPrompt) {
        CoreDependencyRequiredDialog(
            request = request,
            onRepair = onOpenRepair,
            onDismiss = onDismissRequiredPrompt
        )
    }
    if (showRepairDialog) {
        CoreDependencyRepairDialog(
            request = request,
            onOnlineRepair = onOnlineRepair,
            onImportArchive = {
                archiveLauncher.launch(
                    arrayOf(
                        "application/zip",
                        "application/octet-stream",
                        "application/x-zip-compressed",
                        "*/*"
                    )
                )
            },
            onCancelMutation = onCancelMutation,
            onDismiss = onDismissRepairDialog
        )
    }
}

@Composable
fun CoreDependencyRequiredDialog(
    request: CoreDependencyRepairRequest,
    onRepair: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        style = AppDialogStyle.Confirm,
        tone = AppDialogTone.Warning,
        icon = { Icon(Icons.Rounded.WarningAmber, contentDescription = null) },
        title = {
            Text(
                when (request.origin) {
                    CoreDependencyRepairOrigin.WorkDirectory -> "当前目录需要补充依赖"
                    CoreDependencyRepairOrigin.RuntimeStart -> "启动前需要修复依赖"
                    CoreDependencyRepairOrigin.CoreMutation -> "${request.actionLabel}需要补充依赖"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when (request.origin) {
                        CoreDependencyRepairOrigin.WorkDirectory ->
                            "当前工作目录中的核心依赖不完整。修复并校验通过后，将继续使用这个目录。"
                        CoreDependencyRepairOrigin.RuntimeStart ->
                            "当前核心依赖不完整。修复并校验通过后，将继续启动服务。"
                        CoreDependencyRepairOrigin.CoreMutation ->
                            "候选核心尚未替换正式核心。修复并校验通过后，将自动继续${request.actionLabel}。"
                    }
                )
                Text(
                    "缺失依赖",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    request.missingDependencies.joinToString("\n") { "• $it" },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {
            AppGlassButton(onClick = onRepair, tint = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Rounded.Build, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("修复依赖")
            }
        },
        dismissButton = { AppGlassButton(onClick = onDismiss) { Text("稍后") } }
    )
}

@Composable
fun CoreDependencyRepairDialog(
    request: CoreDependencyRepairRequest,
    onOnlineRepair: () -> Unit,
    onImportArchive: () -> Unit,
    onCancelMutation: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        style = AppDialogStyle.Selection,
        tone = AppDialogTone.Info,
        icon = { Icon(Icons.Rounded.Build, contentDescription = null) },
        title = { Text("修复运行时依赖") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when (request.origin) {
                        CoreDependencyRepairOrigin.WorkDirectory,
                        CoreDependencyRepairOrigin.RuntimeStart ->
                            "请选择依赖来源。只修复当前核心的本地依赖，不会改动 App 公共 node_modules。"
                        CoreDependencyRepairOrigin.CoreMutation ->
                            "请选择依赖来源。仅修复当前候选核心，不会改动 App 公共 node_modules。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AppGlassButton(
                    onClick = onOnlineRepair,
                    enabled = request.onlineRepairSupported,
                    modifier = Modifier.fillMaxWidth(),
                    tint = MaterialTheme.colorScheme.primary
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("在线修复")
                }
                if (request.onlineRepairSupported) {
                    Text(
                        "优先使用签名公共包，未覆盖时从 npm 官方源补齐核心新增或缺失的依赖。校验和试载通过后生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "自定义核心没有固定签名依赖通道，请导入本地依赖包。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AppGlassButton(
                    onClick = onImportArchive,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.FolderZip, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("导入本地 ZIP")
                }
                Text(
                    "ZIP 文件名可以任意，并可包含一层或两层外目录。" +
                        "本地文件由用户选择，App 会拒绝路径越界、原生模块、安装脚本和不完整依赖闭包。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AppGlassDangerButton(
                    onClick = onCancelMutation,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when (request.origin) {
                            CoreDependencyRepairOrigin.WorkDirectory,
                            CoreDependencyRepairOrigin.RuntimeStart -> "取消修复"
                            CoreDependencyRepairOrigin.CoreMutation -> "取消此次${request.actionLabel}"
                        }
                    )
                }
            }
        },
        dismissButton = { AppGlassButton(onClick = onDismiss) { Text("稍后") } }
    )
}
