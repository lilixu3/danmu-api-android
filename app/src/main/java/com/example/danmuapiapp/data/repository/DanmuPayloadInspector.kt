package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.DanmuPayloadKind
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class DanmuPayloadInspection(
    val valid: Boolean,
    val count: Int? = null,
    val error: String = "",
    val warning: String? = null
)

internal object DanmuPayloadInspector {

    fun inspect(
        payload: ByteArray,
        format: DanmuDownloadFormat,
        contentType: String? = null
    ): DanmuPayloadInspection {
        return when (format.payloadKind) {
            DanmuPayloadKind.Xml -> inspectXml(payload, format)
            DanmuPayloadKind.Ass -> {
                if (!hasAssHeader(payload.copyOfRange(0, minOf(TEXT_PREFIX_LIMIT, payload.size)))) {
                    return invalid(format, "核心未返回 ASS 字幕，请检查核心版本和返回格式")
                }
                val preview = parseAssPreview(payload.inputStream(), "", "", payload.size.toLong(), 0)
                if (preview.parseError != null) invalid(format, preview.parseError.orEmpty())
                else DanmuPayloadInspection(valid = true, count = preview.count)
            }
            DanmuPayloadKind.Binary -> inspectBinary(payload, contentType, format)
            DanmuPayloadKind.Delimited -> {
                val count = payload.inputStream().bufferedReader().useLines { rows ->
                    var validRows = 0
                    for (line in rows) {
                        if (line.isBlank()) continue
                        if (!isDelimitedRow(line)) return invalid(format, "核心未返回时间和弹幕文本")
                        validRows++
                    }
                    validRows
                }
                if (count == 0) invalid(format, "返回内容为空") else DanmuPayloadInspection(true, count)
            }
            DanmuPayloadKind.Json -> inspectJson(payload, format)
        }
    }

    private fun inspectXml(
        payload: ByteArray,
        format: DanmuDownloadFormat
    ): DanmuPayloadInspection {
        val prefix = payload
            .take(TEXT_PREFIX_LIMIT)
            .toByteArray()
            .toString(Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .trimStart()
        if (format == DanmuDownloadFormat.IqiyiXml && !prefix.contains("<danmu>")) {
            return invalid(format, "核心未返回爱奇艺 XML")
        }
        if (!prefix.startsWith("<?xml") && !prefix.startsWith("<i") && !prefix.startsWith("<danmu>")) {
            return invalid(format, "返回内容不是 XML")
        }
        val preview = runCatching {
            payload.inputStream().use { input ->
                DanmuFilePreviewParser.parse(
                    input = input,
                    format = format,
                    fileName = "",
                    relativePath = "",
                    bytes = payload.size.toLong(),
                    previewLimit = 1
                )
            }
        }.getOrElse { throwable ->
            return warning(
                format,
                "XML 解析失败：${throwable.message ?: "未知错误"}"
            )
        }
        val parseError = preview.parseError
        if (parseError != null) {
            return warning(format, parseError)
        }
        return DanmuPayloadInspection(valid = true, count = preview.count)
    }

    private fun inspectJson(
        payload: ByteArray,
        format: DanmuDownloadFormat
    ): DanmuPayloadInspection {
        val text = payload.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        if (text.isBlank()) return invalid(format, "返回内容为空")
        val root = runCatching { JSONTokener(text).nextValue() }.getOrElse {
            return invalid(format, "返回内容不是有效 JSON")
        }

        val count = when (format) {
            DanmuDownloadFormat.Json -> {
                val obj = root as? JSONObject ?: return invalid(format, "缺少 JSON 根对象")
                val comments = obj.optJSONArray("comments")
                    ?: return invalid(format, "缺少 comments 数组，核心可能未支持该格式")
                nonNegativeInt(obj, "count") ?: comments.length()
            }

            DanmuDownloadFormat.ArtplayerJson -> {
                val comments = (root as? JSONObject)?.optJSONArray("danmuku")
                    ?: return invalid(format, "缺少 danmuku 数组，核心可能回退到了普通 JSON")
                comments.length()
            }

            DanmuDownloadFormat.BahaJson -> {
                val data = (root as? JSONObject)?.optJSONObject("data")
                    ?: return invalid(format, "缺少 data 对象，核心可能回退到了普通 JSON")
                val comments = data.optJSONArray("danmu")
                    ?: return invalid(format, "缺少 data.danmu 数组")
                nonNegativeInt(data, "totalCount") ?: comments.length()
            }

            DanmuDownloadFormat.DanuniJson -> {
                val comments = root as? JSONArray
                    ?: return invalid(format, "DanUni JSON 根节点不是数组，核心可能回退到了普通 JSON")
                comments.length()
            }

            DanmuDownloadFormat.DdplayJson -> {
                val obj = root as? JSONObject ?: return invalid(format, "缺少 JSON 根对象")
                val comments = obj.optJSONArray("comments")
                    ?: return invalid(format, "缺少 comments 数组")
                nonNegativeInt(obj, "count") ?: comments.length()
            }

            DanmuDownloadFormat.DplayerJson -> {
                val comments = (root as? JSONObject)?.optJSONArray("data")
                    ?: return invalid(format, "缺少 data 数组，核心可能回退到了普通 JSON")
                comments.length()
            }

            DanmuDownloadFormat.VodJson -> {
                val obj = root as? JSONObject ?: return invalid(format, "缺少 JSON 根对象")
                val comments = obj.optJSONArray("danmuku")
                    ?: return invalid(format, "缺少 danmuku 数组")
                nonNegativeInt(obj, "danum") ?: comments.length()
            }

            else -> {
                val schema = DanAnyJson[format] ?: return invalid(format, "未知弹幕结构")
                val rows = schema.rows(root) ?: return invalid(format, "返回内容与所选弹幕格式不匹配")
                schema.count(rows)
            }
        }
        return DanmuPayloadInspection(valid = true, count = count)
    }

    private fun inspectBinary(
        payload: ByteArray,
        contentType: String?,
        format: DanmuDownloadFormat
    ): DanmuPayloadInspection {
        if (payload.isEmpty()) {
            return invalid(format, "返回内容为空")
        }
        val normalizedType = contentType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (normalizedType.startsWith("text/") || normalizedType == "application/json" ||
            normalizedType == "application/xml" || !isBinaryPrefix(payload)
        ) {
            return invalid(
                format,
                "核心返回了文本内容，可能尚未支持该二进制格式"
            )
        }
        return DanmuPayloadInspection(valid = true)
    }

    internal fun isBinaryPrefix(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val prefix = String(bytes, 0, minOf(TEXT_PREFIX_LIMIT, bytes.size), Charsets.UTF_8)
            .removePrefix("\uFEFF").trimStart()
        // 0x0a is a Protobuf field tag as well as a newline. A length byte
        // equal to '[' or '{' must not make a valid binary record look like JSON.
        if (bytes[0] == 0x0a.toByte() && bytes.take(24).any { it in 0..8 || it in 14..31 || it < 0 }) return true
        return !prefix.startsWith('{') && !prefix.startsWith('[') && !prefix.startsWith('<')
    }

    internal fun isDelimitedRow(line: String): Boolean =
        ',' in line && line.substringBefore(',').trim().removePrefix("\uFEFF").toDoubleOrNull()?.isFinite() == true

    private fun nonNegativeInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key)) return null
        return obj.optInt(key, -1).takeIf { it >= 0 }
    }

    private fun invalid(format: DanmuDownloadFormat, detail: String): DanmuPayloadInspection {
        return DanmuPayloadInspection(
            valid = false,
            error = "${format.label} 格式校验失败：$detail"
        )
    }

    private fun warning(format: DanmuDownloadFormat, detail: String): DanmuPayloadInspection {
        return DanmuPayloadInspection(
            valid = true,
            warning = "${format.label} 格式检查警告：$detail"
        )
    }

    private const val TEXT_PREFIX_LIMIT = 4096
}
