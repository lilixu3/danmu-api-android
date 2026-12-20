package com.example.danmuapiapp.ui.screen.apitest

import com.example.danmuapiapp.ui.component.AppDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.danmuapiapp.domain.model.DanmuDownloadFormat

@Composable
internal fun ApiTestExportDialog(insight: DanmuInsight, formats: List<DanmuDownloadFormat>, exporting: Boolean, onDismiss: () -> Unit,
    onExport: (DanmuDownloadFormat) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(DanmuDownloadFormat.Json.value) }
    val groups = remember(formats) { ApiTestExportCatalog.groupsFor(formats) }
    val effective = formats.firstOrNull { it.value == selected } ?: formats.firstOrNull()
    AppDialog(onDismissRequest = onDismiss, scrollContent = false, title = { Text("导出弹幕") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            ApiHint(insight.episodeTitle.ifBlank { insight.animeTitle })
            groups.forEach { (group, options) ->
                Text(group.label, Modifier.padding(top = 12.dp, bottom = 6.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                options.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(effective == option.format, { selected = option.format.value })
                        Column {
                            Text(option.displayName, fontSize = 12.sp)
                            ApiHint(option.format.value)
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { effective?.let(onExport) },
        enabled = !exporting && effective != null) { Text("导出并保存") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
