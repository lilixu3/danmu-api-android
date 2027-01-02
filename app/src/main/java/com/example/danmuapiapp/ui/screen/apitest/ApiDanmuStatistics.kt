@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.example.danmuapiapp.ui.screen.apitest

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.protobuf.ProtoPacked

internal const val DANMU_DETAIL_QUERY = "format=json&duration=true&statsbundle=inline"

data class DanmuBundleStats(
    val tags: Map<String, Int> = emptyMap(),
    val platforms: Map<String, Int> = emptyMap(),
    val sizes: Map<String, Int> = emptyMap(),
    val dates: Map<String, Int> = emptyMap()
)

// Read only the fields missing from DDPlay JSON. Field numbers match dan_any.v3
// bundle, danmaku, appearance and provenance. Discard the records after counting.
@Serializable private class Bundle(
    @ProtoNumber(1) val records: List<Record> = emptyList(),
    @ProtoNumber(2) val origins: List<Origin> = emptyList(),
    @ProtoNumber(11) val metas: List<OriginMeta> = emptyList()
)
@Serializable private class Record(@ProtoNumber(2) val data: Danmaku? = null)
@Serializable private class Danmaku(
    @ProtoNumber(3) val classification: Classification? = null,
    @ProtoNumber(4) val appearance: Appearance? = null,
    @ProtoNumber(6) val sendTime: SendTime? = null
)
@Serializable private class Classification(@ProtoNumber(1) @ProtoPacked val tags: List<Int> = emptyList())
@Serializable private class Appearance(@ProtoNumber(2) val font: Font? = null)
@Serializable private class Font(@ProtoNumber(1) val size: Int = 0)
@Serializable private class SendTime(@ProtoNumber(1) val seconds: Long = 0)
@Serializable private class Origin(@ProtoNumber(2) val metaIndex: Int = 0)
@Serializable private class OriginMeta(@ProtoNumber(1) val platform: String = "")

private val tagNames = listOf("", "字幕", "高级", "互动", "保护", "直播", "降级")

private fun MutableMap<String, Int>.countItem(key: String?) {
    if (!key.isNullOrBlank()) this[key] = (this[key] ?: 0) + 1
}

private fun dateLabel(seconds: Long?, zone: ZoneId): String? {
    if (seconds == null || seconds <= 0) return null
    return try {
        val epoch = if (seconds >= 1_000_000_000_000L) seconds / 1000 else seconds
        Instant.ofEpochSecond(epoch).atZone(zone).toLocalDate().toString()
    } catch (_: DateTimeException) {
        null
    }
}

internal fun decodeDanmuBundleStats(encoded: String?): DanmuBundleStats {
    // A missing, oversize or incompatible optional bundle must not hide normal comments.
    if (encoded.isNullOrBlank() || encoded.length > 12 * 1024 * 1024) return DanmuBundleStats()
    val bundle = try {
        ProtoBuf.decodeFromByteArray<Bundle>(Base64.decode(encoded))
    } catch (_: Exception) {
        return DanmuBundleStats()
    }
    val tags = mutableMapOf<String, Int>()
    val platforms = mutableMapOf<String, Int>()
    val sizes = mutableMapOf<String, Int>()
    val dates = mutableMapOf<String, Int>()
    val zone = ZoneId.systemDefault()
    for (record in bundle.records) {
        val data = record.data ?: continue
        data.classification?.tags?.forEach { tags.countItem(tagNames.getOrNull(it)) }
        sizes.countItem(data.appearance?.font?.size?.takeIf { it > 0 }?.toString())
        dates.countItem(dateLabel(data.sendTime?.seconds, zone))
    }
    for (origin in bundle.origins) {
        platforms.countItem(bundle.metas.getOrNull(origin.metaIndex)?.platform?.trim())
    }
    return DanmuBundleStats(tags, platforms, sizes, dates)
}

internal fun detailMode(mode: Int): String = when (mode) {
    4 -> "底部"
    5 -> "顶部"
    6 -> "逆向"
    7 -> "高级"
    8 -> "代码"
    9 -> "BAS"
    else -> "滚动"
}

internal enum class DanmuDimension(val label: String) {
    Placement("位置"), Color("颜色"), Source("来源"), Tag("标签"), Platform("平台"),
    Content("热门内容"), Size("字号"), Date("发送日期")
}

internal fun danmuDistribution(
    dimension: DanmuDimension,
    data: DanmuListIndex,
    bundle: DanmuBundleStats
): List<Pair<String, Int>> {
    val counts = mutableMapOf<String, Int>()
    val zone = ZoneId.systemDefault()
    when (dimension) {
        DanmuDimension.Tag -> counts.putAll(bundle.tags)
        DanmuDimension.Platform -> counts.putAll(bundle.platforms)
        DanmuDimension.Size -> counts.putAll(bundle.sizes)
        DanmuDimension.Date -> counts.putAll(bundle.dates)
        else -> Unit
    }
    if (counts.isEmpty() && dimension != DanmuDimension.Tag && dimension != DanmuDimension.Platform) {
        for ((comment, sources) in data.entries) {
            when (dimension) {
                DanmuDimension.Placement -> counts.countItem(detailMode(comment.mode))
                DanmuDimension.Color -> counts.countItem(comment.colorHex)
                DanmuDimension.Source -> sources.forEach { counts.countItem(it) }
                DanmuDimension.Content -> counts.countItem(comment.text.trim())
                DanmuDimension.Size -> counts.countItem(comment.fontSize?.takeIf { it > 0 }?.toString())
                DanmuDimension.Date -> counts.countItem(dateLabel(comment.sentAtSeconds, zone))
                else -> Unit
            }
        }
    }
    return counts.entries.sortedByDescending { it.value }.take(10).map { it.toPair() }
}
