package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.DanmuFilePreview
import com.example.danmuapiapp.domain.model.DanmuPreviewItem
import java.io.InputStream
import java.io.PushbackInputStream

private val overrideTags = Regex("""\{[^}]*\}""")
private val assColor = Regex("""\\1?c&H([0-9a-fA-F]{6})""")

internal fun hasAssHeader(prefix: ByteArray): Boolean {
    val charset = when {
        prefix.size >= 2 && prefix[0] == 0xff.toByte() && prefix[1] == 0xfe.toByte() -> Charsets.UTF_16LE
        prefix.size >= 2 && prefix[0] == 0xfe.toByte() && prefix[1] == 0xff.toByte() -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    return prefix.toString(charset).removePrefix("\uFEFF").trimStart().startsWith("[Script Info]", ignoreCase = true)
}

internal fun parseAssPreview(
    input: InputStream, fileName: String, relativePath: String, bytes: Long, limit: Int
): DanmuFilePreview {
    val stream = PushbackInputStream(input.buffered(), 2)
    val first = stream.read()
    val second = stream.read()
    val charset = when {
        first == 0xff && second == 0xfe -> Charsets.UTF_16LE
        first == 0xfe && second == 0xff -> Charsets.UTF_16BE
        else -> {
            if (second >= 0) stream.unread(second)
            if (first >= 0) stream.unread(first)
            Charsets.UTF_8
        }
    }
    var count = 0
    var hasEvents = false
    val items = mutableListOf<DanmuPreviewItem>()
    stream.bufferedReader(charset).forEachLine { raw ->
        val line = raw.trim().removePrefix("\uFEFF")
        if (line.equals("[Events]", true)) hasEvents = true
        if (!line.startsWith("Dialogue:", true)) return@forEachLine
        count++
        if (items.size >= limit) return@forEachLine
        val fields = line.substringAfter(':').split(',', limit = 10)
        if (fields.size < 10) return@forEachLine
        val seconds = assTimeSeconds(fields[1])
        val styled = fields.last()
        val bgr = assColor.find(styled)?.groupValues?.get(1)
        val rgb = bgr?.let { (it.takeLast(2) + it.substring(2, 4) + it.take(2)).toInt(16).toString() }.orEmpty()
        val text = styled.replace(overrideTags, "").replace("\\N", "\n").replace("\\n", "\n").trim()
        items += DanmuPreviewItem(count, seconds, "1", rgb, text = text)
    }
    return DanmuFilePreview(format = DanmuDownloadFormat.Ass, fileName = fileName,
        relativePath = relativePath, bytes = bytes, count = count, previewLimit = limit,
        truncated = count > items.size, items = items,
        parseError = if (hasEvents || count > 0) null else "字幕缺少 [Events] 事件段")
}


private fun assTimeSeconds(value: String): Double? {
    val clock = value.trim().split(':')
    if (clock.size != 3) return null
    val hours = clock[0].toIntOrNull() ?: return null
    val minutes = clock[1].toIntOrNull() ?: return null
    val seconds = clock[2].toDoubleOrNull() ?: return null
    return hours * 3600.0 + minutes * 60 + seconds
}
