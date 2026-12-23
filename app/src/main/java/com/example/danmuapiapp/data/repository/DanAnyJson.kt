package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.DanmuPreviewItem
import org.json.JSONArray
import org.json.JSONObject

/** The v3 exporters use platform-specific envelopes. A plain DDPlay fallback must fail validation. */
internal data class DanAnyJson(
    val path: String,
    val text: String,
    val time: String,
    val millis: Boolean = false,
    private val alternateArray: String? = null
) {
    val keys = path.split('.').filter(String::isNotEmpty)
    private val rowKeys = listOfNotNull(keys.lastOrNull(), alternateArray)

    fun matchesKey(depth: Int, key: String): Boolean =
        if (depth == keys.lastIndex) key in rowKeys else key == keys[depth]

    fun matchesPrefix(prefix: String): Boolean {
        if (keys.isEmpty()) return prefix.startsWith("[")
        return prefix.startsWith("{") && keys.dropLast(1).all { prefix.contains("\"$it\"") } &&
            rowKeys.any { prefix.contains("\"$it\"") }
    }

    fun rows(root: Any?): JSONArray? {
        var current = root
        if (keys.isEmpty()) return current as? JSONArray
        for (key in keys.dropLast(1)) {
            current = (current as? JSONObject)?.opt(key)
        }
        if (path == "data.barrageList" && current is JSONArray) return current
        val parent = current as? JSONObject ?: return null
        val arrays = rowKeys.mapNotNull { parent.optJSONArray(it) }
        val populated = arrays.filter { it.length() > 0 }
        // Lite and Full populate different Lanerc arrays. Some files contain both.
        if (populated.size <= 1) return populated.firstOrNull() ?: arrays.firstOrNull()
        return JSONArray().apply {
            for (array in populated) for (i in 0 until array.length()) put(array.get(i))
        }
    }

    fun count(rows: JSONArray): Int {
        if (path != "data.barrageList") return rows.length()
        return (0 until rows.length()).sumOf { rows.optJSONObject(it)?.optJSONArray("barrageList")?.length() ?: 0 }
    }

    fun preview(index: Int, row: JSONObject): DanmuPreviewItem {
        if (alternateArray == "data_list") {
            row.optJSONObject("comment")?.let { comment ->
                val expand = comment.optJSONObject("expand")
                return DanmuPreviewItem(
                    index = index,
                    timeSeconds = expand?.optString("offset_time")?.toDoubleOrNull()
                        ?.takeIf(Double::isFinite)?.div(1000),
                    text = comment.optJSONObject("common")?.optJSONObject("content")?.optString("text").orEmpty(),
                    mode = expand?.optString("danmaku_position_type").orEmpty()
                )
            }
        }
        val fields = row.optJSONObject("danmakuInfo") ?: row
        val raw = fields.optString(time).substringBefore(',').toDoubleOrNull()?.takeIf(Double::isFinite)
        return DanmuPreviewItem(
            index = index,
            timeSeconds = if (millis) raw?.div(1000) else raw,
            text = fields.optString(text),
            color = fields.optString("color"),
            mode = fields.optString("position")
        )
    }

    companion object {
        private val schemas = mapOf(
            DanmuDownloadFormat.AnimekoJson to DanAnyJson("danmakuList", "text", "playTime", true),
            DanmuDownloadFormat.TencentJson to DanAnyJson("barrage_list", "content", "time_offset", true),
            DanmuDownloadFormat.YoukuJson to DanAnyJson("data.result", "content", "playat", true),
            DanmuDownloadFormat.MgtvJson to DanAnyJson("data.items", "content", "time", true),
            DanmuDownloadFormat.SohuJson to DanAnyJson("info.comments", "c", "dd"),
            DanmuDownloadFormat.LeshiJson to DanAnyJson("data.list", "txt", "start"),
            DanmuDownloadFormat.XiguaJson to DanAnyJson("data", "text", "offset_time", true),
            DanmuDownloadFormat.MiguJson to DanAnyJson("body.result", "msg", "playtime"),
            DanmuDownloadFormat.RenrenJson to DanAnyJson("", "d", "p"),
            DanmuDownloadFormat.HongguoJson to DanAnyJson("data.items", "content", "offset_time_ms", true, "data_list"),
            DanmuDownloadFormat.MaiduiduiJson to DanAnyJson("data.barrageList", "content", "times"),
            DanmuDownloadFormat.HanjutvJson to DanAnyJson("danmus", "con", "t", true),
            DanmuDownloadFormat.AiyifanJson to DanAnyJson("data.info", "contxt", "second"),
            DanmuDownloadFormat.LanercJson to DanAnyJson("old_barrages", "content", "second", alternateArray = "new_barrages"),
            DanmuDownloadFormat.FiveDmJson to DanAnyJson("records", "text", "time")
        )

        operator fun get(format: DanmuDownloadFormat) = schemas[format]
    }
}
