package com.example.danmuapiapp.ui.screen.apitest

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DanmuDetailedStats(bundle: DanmuBundleStats, data: DanmuListIndex) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(DanmuDimension.Placement) }
    ApiCard {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ApiLabel("详细统计")
            Spacer(Modifier.weight(1f))
            ApiHint("全片 · ${data.entries.size} 条")
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                if (expanded) "收起" else "展开", Modifier.size(20.dp))
        }
        if (!expanded) return@ApiCard
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (dimension in DanmuDimension.entries) {
                FilterChip(selected == dimension, onClick = { selected = dimension },
                    label = { Text(dimension.label, fontSize = 12.sp) })
            }
        }
        key(selected) {
            val dimension = selected
            val result by produceState<List<Pair<String, Int>>?>(null, data, bundle) {
                value = null
                value = withContext(Dispatchers.Default) { danmuDistribution(dimension, data, bundle) }
            }
            val rows = result
            when {
                rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                rows.isEmpty() -> ApiHint("本次弹幕没有可统计的${dimension.label}信息")
                else -> {
                    if (dimension == DanmuDimension.Source || dimension == DanmuDimension.Tag) {
                        ApiHint("同一条弹幕可以计入多个${dimension.label}")
                    }
                    val peak = rows.first().second
                    for ((name, count) in rows) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (dimension == DanmuDimension.Color) {
                                val rgb = name.removePrefix("#").toLongOrNull(16) ?: 0xffffffL
                                Box(Modifier.size(13.dp).background(Color(0xff000000L or rgb), CircleShape)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                                Spacer(Modifier.width(6.dp))
                            }
                            val label = if (dimension == DanmuDimension.Source) detailSourceName(name) else name
                            Text(label, Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            Text("$count 条", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        LinearProgressIndicator(progress = { count.toFloat() / peak },
                            modifier = Modifier.fillMaxWidth().height(4.dp))
                    }
                    if (rows.size == 10) ApiHint("按数量排序，最多显示前 10 项")
                }
            }
        }
    }
}
