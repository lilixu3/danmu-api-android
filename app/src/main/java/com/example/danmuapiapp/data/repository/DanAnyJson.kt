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
    val millis: Boolean = false
) {
    val keys = path.split('.').filter(String::isNotEmpty)

    fun rows(root: Any?): JSONArray? {
        var current = root
        for (key in keys) {
            if (key == "barrageList" && current is JSONArray) return current
            current = (current as? JSONObject)?.opt(key)
        }
        return current as? JSONArray
    }

    fun count(rows: JSONArray): Int {
        if (path != "data.barrageList") return rows.length()
        return (0 until rows.length()).sumOf { rows.optJSONObject(it)?.optJSONArray("barrageList")?.length() ?: 0 }
    }

    fun preview(index: Int, row: JSONObject): DanmuPreviewItem {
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
            DanmuDownloadFormat.HongguoJson to DanAnyJson("data.items", "content", "offset_time_ms", true),
            DanmuDownloadFormat.MaiduiduiJson to DanAnyJson("data.barrageList", "content", "times"),
            DanmuDownloadFormat.HanjutvJson to DanAnyJson("danmus", "con", "t", true),
            DanmuDownloadFormat.AiyifanJson to DanAnyJson("data.info", "contxt", "second"),
            DanmuDownloadFormat.LanercJson to DanAnyJson("new_barrages", "content", "second"),
            DanmuDownloadFormat.FiveDmJson to DanAnyJson("records", "text", "time")
        )

        operator fun get(format: DanmuDownloadFormat) = schemas[format]
    }
}
