package com.example.danmuapiapp.domain.model

import kotlinx.serialization.Serializable

enum class DanmuPayloadKind {
    Json,
    Xml,
    Ass,
    Delimited,
    Binary
}

enum class DanmuDownloadFormat(
    val value: String,
    val label: String,
    val extension: String,
    val mimeType: String,
    val payloadKind: DanmuPayloadKind,
    val requiresV3: Boolean = false
) {
    Json(
        value = "json",
        label = "JSON",
        extension = "json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    Xml(
        value = "xml",
        label = "XML",
        extension = "xml",
        mimeType = "application/xml",
        payloadKind = DanmuPayloadKind.Xml
    ),
    Ass(
        value = "ass",
        label = "ASS 字幕",
        extension = "ass",
        mimeType = "text/x-ssa",
        payloadKind = DanmuPayloadKind.Ass
    ),
    ArtplayerJson(
        value = "artplayer.json",
        label = "ArtPlayer JSON",
        extension = "artplayer.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    BahaJson(
        value = "baha.json",
        label = "Baha JSON",
        extension = "baha.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    BiliXml(
        value = "bili.xml",
        label = "哔哩哔哩 XML",
        extension = "bili.xml",
        mimeType = "application/xml",
        payloadKind = DanmuPayloadKind.Xml
    ),
    DanuniJson(
        value = "danuni.json",
        label = "DanUni JSON",
        extension = "danuni.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    DanuniBinPb(
        value = "danuni.binpb",
        label = "DanUni Protobuf",
        extension = "danuni.binpb",
        mimeType = "application/octet-stream",
        payloadKind = DanmuPayloadKind.Binary
    ),
    DdplayJson(
        value = "ddplay.json",
        label = "弹弹play JSON",
        extension = "ddplay.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    DplayerJson(
        value = "dplayer.json",
        label = "DPlayer JSON",
        extension = "dplayer.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    VodJson(
        value = "vod.json",
        label = "VOD JSON",
        extension = "vod.json",
        mimeType = "application/json",
        payloadKind = DanmuPayloadKind.Json
    ),
    AnimekoJson("animeko.json", "Animeko JSON", "animeko.json", "application/json", DanmuPayloadKind.Json, true),
    BiliPb("bili.pb", "哔哩哔哩 Protobuf", "bili.pb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    BiliBstar("bili.pb.bstar", "哔哩哔哩国际版 Protobuf", "bili.pb.bstar.pb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    DanuniBundle("danuni.v3.bundle", "DanUni v3 Bundle", "danuni.v3.bundle.binpb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    IqiyiXml("iqiyi.xml", "爱奇艺 XML", "iqiyi.xml", "application/xml", DanmuPayloadKind.Xml, true),
    IqiyiPb("iqiyi.pb", "爱奇艺 Protobuf", "iqiyi.pb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    TencentJson("tencent.json", "腾讯视频 JSON", "tencent.json", "application/json", DanmuPayloadKind.Json, true),
    TencentPb("tencent.pb", "腾讯视频 Protobuf", "tencent.pb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    YoukuJson("youku.json", "优酷 JSON", "youku.json", "application/json", DanmuPayloadKind.Json, true),
    MgtvJson("mgtv.json", "芒果 TV JSON", "mgtv.json", "application/json", DanmuPayloadKind.Json, true),
    SohuJson("sohu.json", "搜狐视频 JSON", "sohu.json", "application/json", DanmuPayloadKind.Json, true),
    LeshiJson("leshi.json", "乐视 JSON", "leshi.json", "application/json", DanmuPayloadKind.Json, true),
    XiguaJson("xigua.json", "西瓜视频 JSON", "xigua.json", "application/json", DanmuPayloadKind.Json, true),
    XiguaPb("xigua.pb", "西瓜视频 Protobuf", "xigua.pb", "application/octet-stream", DanmuPayloadKind.Binary, true),
    MiguJson("migu.json", "咪咕视频 JSON", "migu.json", "application/json", DanmuPayloadKind.Json, true),
    RenrenJson("renren.json", "人人视频 JSON", "renren.json", "application/json", DanmuPayloadKind.Json, true),
    HongguoJson("hongguo.json", "红果短剧 JSON", "hongguo.json", "application/json", DanmuPayloadKind.Json, true),
    MaiduiduiJson("maiduidui.json", "埋堆堆 JSON", "maiduidui.json", "application/json", DanmuPayloadKind.Json, true),
    HanjutvJson("hanjutv.json", "韩剧 TV JSON", "hanjutv.json", "application/json", DanmuPayloadKind.Json, true),
    AiyifanJson("aiyifan.json", "爱壹帆 JSON", "aiyifan.json", "application/json", DanmuPayloadKind.Json, true),
    TucaoXml("tucao.xml", "吐槽 XML", "tucao.xml", "application/xml", DanmuPayloadKind.Xml, true),
    LanercJson("lanerc.json", "Lanerc JSON", "lanerc.json", "application/json", DanmuPayloadKind.Json, true),
    FiveDmJson("5dm.json", "5dm JSON", "5dm.json", "application/json", DanmuPayloadKind.Json, true),
    Delimited("generic.delimited", "分隔文本 CSV", "generic.delimited.csv", "text/csv", DanmuPayloadKind.Delimited, true);

    val canonicalValue: String
        get() = when (this) {
            DanuniJson -> "danuni.v2.json"
            DanuniBinPb -> "danuni.v2.binpb"
            else -> value
        }

    val supportsPreview: Boolean
        get() = payloadKind != DanmuPayloadKind.Binary

    companion object {
        fun fromValueOrNull(raw: String?): DanmuDownloadFormat? {
            val value = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.value == value || it.canonicalValue == value }
        }

        fun fromValue(raw: String?): DanmuDownloadFormat {
            return fromValueOrNull(raw) ?: Xml
        }

        private val suffixes = (entries.associateBy { it.extension } + mapOf(
            "danuni.v2.json" to DanuniJson, "danuni.v2.binpb" to DanuniBinPb,
            "danuni.v3.bundle" to DanuniBundle, "bili.pb.bstar" to BiliBstar
        )).toList().sortedByDescending { it.first.length }

        fun matchedExtension(fileName: String?): String? {
            val name = fileName?.trim()?.lowercase().orEmpty()
            return suffixes.firstOrNull { (ext, _) -> name == ext || name.endsWith(".$ext") }?.first
        }

        fun fromFileName(fileName: String?): DanmuDownloadFormat? {
            val ext = matchedExtension(fileName) ?: return null
            return suffixes.first { it.first == ext }.second
        }
    }
}

enum class DownloadConflictPolicy(
    val key: String,
    val label: String
) {
    Rename("rename", "重命名"),
    Overwrite("overwrite", "覆盖"),
    Skip("skip", "跳过");

    companion object {
        fun fromKey(raw: String?): DownloadConflictPolicy {
            val key = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == key } ?: Rename
        }
    }
}

enum class DownloadRecordStatus(
    val key: String,
    val label: String
) {
    Success("success", "成功"),
    Failed("failed", "失败"),
    Skipped("skipped", "跳过")
}

enum class DownloadQueueStatus(
    val key: String,
    val label: String
) {
    Pending("pending", "待处理"),
    Running("running", "下载中"),
    Success("success", "成功"),
    Failed("failed", "失败"),
    Skipped("skipped", "跳过"),
    Canceled("canceled", "已取消");

    companion object {
        fun fromKey(raw: String?): DownloadQueueStatus {
            val key = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == key } ?: Pending
        }
    }
}

enum class DownloadThrottlePreset(
    val key: String,
    val label: String,
    val baseDelayMs: Long,
    val jitterMaxMs: Long,
    val batchSize: Int,
    val batchRestMs: Long,
    val backoffBaseMs: Long,
    val backoffMaxMs: Long
) {
    Conservative(
        key = "conservative",
        label = "保守",
        baseDelayMs = 2000L,
        jitterMaxMs = 900L,
        batchSize = 8,
        batchRestMs = 30000L,
        backoffBaseMs = 15000L,
        backoffMaxMs = 300000L
    ),
    Balanced(
        key = "balanced",
        label = "均衡",
        baseDelayMs = 1400L,
        jitterMaxMs = 600L,
        batchSize = 10,
        batchRestMs = 20000L,
        backoffBaseMs = 10000L,
        backoffMaxMs = 240000L
    ),
    Fast(
        key = "fast",
        label = "快速",
        baseDelayMs = 900L,
        jitterMaxMs = 350L,
        batchSize = 12,
        batchRestMs = 12000L,
        backoffBaseMs = 8000L,
        backoffMaxMs = 180000L
    ),
    Custom(
        key = "custom",
        label = "自定义",
        baseDelayMs = 1400L,
        jitterMaxMs = 600L,
        batchSize = 10,
        batchRestMs = 20000L,
        backoffBaseMs = 10000L,
        backoffMaxMs = 240000L
    );

    fun toConfig(): DownloadThrottleConfig {
        return DownloadThrottleConfig(
            preset = this,
            baseDelayMs = baseDelayMs,
            jitterMaxMs = jitterMaxMs,
            batchSize = batchSize,
            batchRestMs = batchRestMs,
            backoffBaseMs = backoffBaseMs,
            backoffMaxMs = backoffMaxMs
        )
    }

    companion object {
        fun fromKey(raw: String?): DownloadThrottlePreset {
            val key = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == key } ?: Conservative
        }
    }
}

data class DownloadThrottleConfig(
    val preset: DownloadThrottlePreset,
    val baseDelayMs: Long,
    val jitterMaxMs: Long,
    val batchSize: Int,
    val batchRestMs: Long,
    val backoffBaseMs: Long,
    val backoffMaxMs: Long
) {
    val label: String
        get() = preset.label
}

data class DanmuFileNameTemplatePreset(
    val name: String,
    val template: String
)

val DANMU_FILE_NAME_TEMPLATE_PRESETS: List<DanmuFileNameTemplatePreset> = listOf(
    DanmuFileNameTemplatePreset(
        name = "标准",
        template = "{animeTitle}_E{episodeNo2}_{episodeTitle}_{source}.{ext}"
    ),
    DanmuFileNameTemplatePreset(
        name = "简洁",
        template = "{animeTitle}-第{episodeNo}集.{ext}"
    ),
    DanmuFileNameTemplatePreset(
        name = "按来源",
        template = "{animeTitle}_[{source}]_E{episodeNo2}_{episodeTitle}.{ext}"
    ),
    DanmuFileNameTemplatePreset(
        name = "带日期",
        template = "{animeTitle}_E{episodeNo2}_{date}_{source}.{ext}"
    )
)

fun renderFileNameTemplatePreview(
    template: String,
    format: DanmuDownloadFormat = DanmuDownloadFormat.Xml,
    animeTitle: String = "凡人修仙传",
    episodeTitle: String = "再入星海",
    episodeNo: Int = 3,
    episodeId: Long = 2334455L,
    source: String = "bilibili1"
): String {
    return renderDownloadFileName(template, format, animeTitle, episodeTitle, episodeNo, episodeId, source)
}

@Serializable
data class DanmuDownloadSettings(
    val saveTreeUri: String = "",
    val saveDirDisplayName: String = "",
    val defaultFormat: String = DanmuDownloadFormat.Xml.value,
    val fileNameTemplate: String = "{animeTitle}_E{episodeNo2}_{episodeTitle}_{source}.{ext}",
    val conflictPolicy: String = DownloadConflictPolicy.Rename.key,
    val throttlePreset: String = DownloadThrottlePreset.Conservative.key,
    val customBaseDelayMs: Long = DownloadThrottlePreset.Custom.baseDelayMs,
    val customJitterMaxMs: Long = DownloadThrottlePreset.Custom.jitterMaxMs,
    val customBatchSize: Int = DownloadThrottlePreset.Custom.batchSize,
    val customBatchRestMs: Long = DownloadThrottlePreset.Custom.batchRestMs,
    val customBackoffBaseMs: Long = DownloadThrottlePreset.Custom.backoffBaseMs,
    val customBackoffMaxMs: Long = DownloadThrottlePreset.Custom.backoffMaxMs,
    val saveDirPath: String = "",
    val matchMode: String = "match",
    val autoImportToLocal: Boolean = false,
    val deleteSourceAfterImport: Boolean = false
) {
    fun format(): DanmuDownloadFormat = DanmuDownloadFormat.fromValue(defaultFormat)
    fun formatFor(available: List<DanmuDownloadFormat>): DanmuDownloadFormat =
        format().takeIf { it in available } ?: DanmuDownloadFormat.Xml.takeIf { it in available }
        ?: available.firstOrNull() ?: DanmuDownloadFormat.Xml
    fun policy(): DownloadConflictPolicy = DownloadConflictPolicy.fromKey(conflictPolicy)
    fun throttle(): DownloadThrottlePreset = DownloadThrottlePreset.fromKey(throttlePreset)

    fun throttleConfig(): DownloadThrottleConfig {
        val preset = throttle()
        if (preset != DownloadThrottlePreset.Custom) {
            return preset.toConfig()
        }
        val baseDelay = customBaseDelayMs.coerceIn(100L, 120_000L)
        val jitter = customJitterMaxMs.coerceIn(0L, 20_000L)
        val batch = customBatchSize.coerceIn(1, 500)
        val batchRest = customBatchRestMs.coerceIn(0L, 900_000L)
        val backoffBase = customBackoffBaseMs.coerceIn(1_000L, 900_000L)
        val backoffMax = customBackoffMaxMs.coerceIn(backoffBase, 1_800_000L)
        return DownloadThrottleConfig(
            preset = DownloadThrottlePreset.Custom,
            baseDelayMs = baseDelay,
            jitterMaxMs = jitter,
            batchSize = batch,
            batchRestMs = batchRest,
            backoffBaseMs = backoffBase,
            backoffMaxMs = backoffMax
        )
    }
}

@Serializable
data class DanmuDownloadRecord(
    val id: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis(),
    val animeTitle: String,
    val episodeTitle: String,
    val episodeId: Long,
    val episodeNo: Int,
    val source: String,
    val format: String,
    val status: String,
    val fileName: String = "",
    val relativePath: String = "",
    val fileUri: String = "",
    val durationMs: Long = 0L,
    val bytes: Long = 0L,
    val danmuCount: Int? = null,
    val httpCode: Int? = null,
    val errorMessage: String? = null,
    val animeId: Long = 0L,
    val localImportedAt: Long = 0L,
    val localResourceKey: String = "",
    val localImports: Map<String, String> = emptyMap(),
    val mediaType: String = ""
) {
    val importedToLocal: Boolean get() = localImportedAt > 0L
    val canAutoImportToLocal: Boolean get() = statusEnum() == DownloadRecordStatus.Success && episodeId != 0L
    fun importedInto(libraryId: String): Boolean = libraryId.isNotBlank() && localImports[libraryId]?.isNotBlank() == true
    fun statusEnum(): DownloadRecordStatus {
        return DownloadRecordStatus.entries.firstOrNull { it.key == status } ?: DownloadRecordStatus.Failed
    }

    fun formatOrNull(): DanmuDownloadFormat? = DanmuDownloadFormat.fromValueOrNull(format)

    fun formatEnum(): DanmuDownloadFormat = formatOrNull() ?: DanmuDownloadFormat.Xml

    fun formatLabel(): String = formatOrNull()?.label ?: format.ifBlank { "未知格式" }
}

@Serializable
data class DanmuDownloadTask(
    val taskId: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val apiBaseUrl: String = "",
    val animeTitle: String = "",
    val episodeTitle: String = "",
    val episodeId: Long = 0L,
    val episodeNo: Int = 0,
    val source: String = "",
    val format: String = DanmuDownloadFormat.Xml.value,
    val fileNameTemplate: String = DanmuDownloadSettings().fileNameTemplate,
    val conflictPolicy: String = DownloadConflictPolicy.Rename.key,
    val status: String = DownloadQueueStatus.Pending.key,
    val attempts: Int = 0,
    val lastDetail: String = "",
    val retryNotBeforeAt: Long = 0L,
    val animeId: Long = 0L,
    val directUrl: String = "",
    val mediaType: String = ""
) {
    fun statusEnum(): DownloadQueueStatus = DownloadQueueStatus.fromKey(status)

    fun toInput(): DanmuDownloadInput {
        return DanmuDownloadInput(
            apiBaseUrl = apiBaseUrl,
            animeTitle = animeTitle,
            episodeTitle = episodeTitle,
            episodeId = episodeId,
            episodeNo = episodeNo,
            source = source,
            format = DanmuDownloadFormat.fromValue(format),
            fileNameTemplate = fileNameTemplate,
            conflictPolicy = DownloadConflictPolicy.fromKey(conflictPolicy),
            animeId = animeId,
            directUrl = directUrl,
            mediaType = mediaType
        )
    }
}

data class DanmuDownloadInput(
    val apiBaseUrl: String,
    val animeTitle: String,
    val episodeTitle: String,
    val episodeId: Long,
    val episodeNo: Int,
    val source: String,
    val format: DanmuDownloadFormat,
    val fileNameTemplate: String,
    val conflictPolicy: DownloadConflictPolicy,
    val animeId: Long = 0L,
    val directUrl: String = "",
    val mediaType: String = ""
)

data class DanmuDownloadResult(
    val status: DownloadRecordStatus,
    val fileName: String,
    val relativePath: String,
    val fileUri: String,
    val bytes: Long,
    val durationMs: Long,
    val danmuCount: Int? = null,
    val httpCode: Int? = null,
    val errorMessage: String? = null
)

data class DownloadDirectorySyncResult(
    val scannedFiles: Int,
    val importedRecords: Int,
    val skippedFiles: Int,
    val truncated: Boolean,
    val matchedFiles: Int = 0,
    val removedRecords: Int = 0,
    val note: String = ""
)

data class DownloadRecordDeleteResult(
    val removedRecords: Int,
    val requestedFiles: Int,
    val deletedFiles: Int,
    val missingFiles: Int,
    val failedFiles: Int,
    val retainedSharedFiles: Int
)

data class DanmuPreviewItem(
    val index: Int,
    val timeSeconds: Double? = null,
    val mode: String = "",
    val color: String = "",
    val source: String = "",
    val text: String = ""
)

data class DanmuFilePreview(
    val format: DanmuDownloadFormat,
    val formatLabelOverride: String = "",
    val fileName: String,
    val relativePath: String,
    val bytes: Long,
    val count: Int,
    val previewLimit: Int,
    val truncated: Boolean,
    val items: List<DanmuPreviewItem>,
    val parseError: String? = null
) {
    val displayFormatLabel: String
        get() = formatLabelOverride.ifBlank { format.label }
}

enum class DanmuPreviewFilter(val label: String) {
    All("全部"), Scroll("滚动"), Top("顶部"), Bottom("底部")
}

fun DanmuPreviewItem.previewFilter(): DanmuPreviewFilter {
    return when (mode.toIntOrNull()) {
        4 -> DanmuPreviewFilter.Bottom
        5 -> DanmuPreviewFilter.Top
        else -> DanmuPreviewFilter.Scroll
    }
}

fun DanmuDownloadInput.toQueueTask(taskId: Long): DanmuDownloadTask {
    val now = System.currentTimeMillis()
    return DanmuDownloadTask(
        taskId = taskId,
        createdAt = now,
        updatedAt = now,
        apiBaseUrl = apiBaseUrl,
        animeTitle = animeTitle,
        episodeTitle = episodeTitle,
        episodeId = episodeId,
        episodeNo = episodeNo,
        source = source,
        format = format.value,
        fileNameTemplate = fileNameTemplate,
        conflictPolicy = conflictPolicy.key,
        status = DownloadQueueStatus.Pending.key,
        attempts = 0,
        lastDetail = "等待下载",
        animeId = animeId,
        directUrl = directUrl,
        mediaType = mediaType
    )
}

data class DanmuCommentItem(
    val text: String,
    val timeSec: Float? = null,
    val mode: Int? = null,
    val fontSize: Int? = null,
    val color: Int? = null,
    val sendTime: Long? = null,
    val senderHash: String? = null
)
