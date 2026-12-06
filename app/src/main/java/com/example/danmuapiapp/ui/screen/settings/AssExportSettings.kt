package com.example.danmuapiapp.ui.screen.settings

import com.example.danmuapiapp.data.util.DotEnvCodec

internal enum class AssExportField(val label: String, val default: String, val range: IntRange? = null) {
    ASS_FONT_NAME("字体名称", "Microsoft YaHei"),
    ASS_FONT_SIZE("字号", "40", 12..96),
    ASS_OPACITY("不透明度（%）", "100", 0..100),
    ASS_DISPLAY_AREA("显示区域高度（%）", "40", 10..100),
    ASS_SCROLL_DURATION("滚动弹幕时长（秒）", "10", 1..30),
    ASS_STATIC_DURATION("顶部和底部弹幕时长（秒）", "5", 1..30);

    fun accepts(raw: String): Boolean {
        val value = raw.trim()
        val bounds = range ?: return value.isNotEmpty() && value.none { it == ',' || it.isISOControl() }
        val number = value.toDoubleOrNull() ?: return false
        return number >= bounds.first && number <= bounds.last
    }
}

internal fun updateAssSettings(content: String, changes: Map<AssExportField, String>): String {
    if (changes.isEmpty()) return content
    val updates = changes.mapKeys { it.key.name }.mapValues { DotEnvCodec.formatValue(it.value.trim()) }
    val remaining = updates.toMutableMap()
    val lines = content.trimEnd('\n', '\r').lines().map { line ->
        val key = line.removePrefix("\uFEFF").substringBefore('=').trim()
        if ('=' !in line) return@map line
        val value = updates[key] ?: return@map line
        remaining.remove(key)
        "$key=$value"
    }.toMutableList()
    if (content.isEmpty()) lines.clear()
    remaining.forEach { (key, value) -> lines.add("$key=$value") }
    return lines.joinToString("\n").trimEnd('\n') + "\n"
}
