package com.example.danmuapiapp.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.OverlayDisplaySettings

@Composable
internal fun OverlayDisplayControls(
    settings: OverlayDisplaySettings,
    onAdjust: (OverlayDisplaySetting, Int) -> Unit
) {
    for (setting in OverlayDisplaySetting.entries) {
        val value = settings[setting]
        val (label, detail) = when (setting) {
            OverlayDisplaySetting.Size -> "弹幕字号" to "$value dp"
            OverlayDisplaySetting.Speed -> "滚动速度" to "${value / 4f}×"
            OverlayDisplaySetting.Rows -> "显示行数" to if (value == 0) "自动" else "$value 行"
            OverlayDisplaySetting.Weight -> "字体粗细" to when (value) {
                in 200..300 -> "细"
                400 -> "标准"
                500 -> "中等"
                else -> "粗"
            }
            OverlayDisplaySetting.Offset -> "弹幕时间轴" to overlayOffsetLabel(value)
        }
        if (setting != OverlayDisplaySetting.Size) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        OverlayTuningRow(label, detail, value > setting.range.first, value < setting.range.last) {
            onAdjust(setting, it)
        }
    }
}

internal fun overlayOffsetLabel(offsetMs: Int): String = when {
    offsetMs > 0 -> "提前 ${offsetMs / 1000f}s"
    offsetMs < 0 -> "延后 ${-offsetMs / 1000f}s"
    else -> "同步"
}

@Composable
internal fun OverlayTuningRow(
    label: String,
    value: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    change: (Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { change(-1) }, enabled = canDecrease) { Icon(Icons.Rounded.Remove, "减少$label") }
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        IconButton(onClick = { change(1) }, enabled = canIncrease) { Icon(Icons.Rounded.Add, "增加$label") }
    }
}
