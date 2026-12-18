package com.example.danmuapiapp.ui.screen.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.example.danmuapiapp.ui.component.AppDialog
import kotlinx.coroutines.launch

private val assFonts = listOf("Microsoft YaHei", "SimHei", "SimSun", "PingFang SC",
    "Noto Sans CJK SC", "Source Han Sans SC", "WenQuanYi Micro Hei", "Arial")

@Composable
internal fun AssExportSettingsDialog(onDismiss: () -> Unit, vm: DownloadSettingsViewModel = hiltViewModel()) {
    var original by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var values by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (original == null) vm.readAssSettings().onSuccess { env ->
            values = ArrayList(AssExportField.entries.map { it.readValue(env) })
            original = ArrayList(values)
        }.onFailure { error = it.message ?: "读取核心配置失败" }
    }
    AppDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text("ASS 字幕样式") },
        supportingText = { Text("保存到本机核心，使用该核心的 ASS 导出共用这些设置。") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (original == null && error == null) LinearProgressIndicator()
                if (original != null) AssExportField.entries.forEachIndexed { index, field ->
                    val value = values[index]
                    val valid = field.accepts(value)
                    if (field == AssExportField.ASS_RESOLUTION) {
                        Text(field.label, style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            assResolutions.forEach { resolution ->
                                FilterChip(selected = value == resolution, enabled = !saving,
                                    onClick = { values = ArrayList(values).apply { set(index, resolution) } },
                                    label = { Text(if (resolution == "4k") "4K" else resolution) })
                            }
                        }
                        Text(if (valid) "字号、描边、间距和留白按 1080p 设置，导出时随分辨率等比缩放。"
                            else "当前分辨率不受支持，请重新选择。",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                        return@forEachIndexed
                    }
                    OutlinedTextField(value = value, onValueChange = {
                        values = ArrayList(values).apply { set(index, it) }
                    }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving,
                        label = { Text(field.label) }, isError = !valid,
                        supportingText = { Text(field.range?.let { "${it.first}–${it.last} · 默认 ${field.default}" } ?: "可输入播放器已安装的字体名称") },
                        keyboardOptions = KeyboardOptions(keyboardType = if (field.range == null) KeyboardType.Text else KeyboardType.Decimal))
                    if (field == AssExportField.ASS_FONT_NAME) Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        assFonts.forEach { font -> FilterChip(selected = value == font, enabled = !saving,
                            onClick = { values = ArrayList(values).apply { set(index, font) } }, label = { Text(font) }) }
                    }
                }
                if (original != null) TextButton(enabled = !saving, onClick = {
                    values = ArrayList(AssExportField.entries.map { it.default })
                }) { Text("恢复默认值") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(enabled = original != null && !saving && values != original &&
                AssExportField.entries.all { it.accepts(values[it.ordinal]) }, onClick = {
                val changed = AssExportField.entries.filter { values[it.ordinal] != original?.get(it.ordinal) }
                    .associateWith { values[it.ordinal] }
                saving = true
                scope.launch {
                    vm.saveAssSettings(changed).onSuccess { onDismiss() }
                        .onFailure { error = it.message ?: "保存核心配置失败" }
                    saving = false
                }
            }) { Text(if (saving) "保存中" else "保存") }
        }, dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") } })
}
