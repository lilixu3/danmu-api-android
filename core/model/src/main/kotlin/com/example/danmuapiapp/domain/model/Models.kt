package com.example.danmuapiapp.domain.model

import kotlinx.serialization.Serializable

enum class ServiceStatus {
    Stopped, Starting, Running, Stopping, Error
}

enum class RuntimeTransitionKind {
    ApplyingPullRequests,
    SwitchingRunMode,
    Restarting,
    RecoveringCore
}

data class RuntimeTransition(
    val id: Long,
    val kind: RuntimeTransitionKind,
    val message: String
)

enum class ApiVariant(val key: String, val label: String, val repo: String) {
    Stable("stable", "稳定版", "huangxd-/danmu_api"),
    Dev("dev", "开发版", "lilixu3/danmu_api"),
    Custom("custom", "自定义版", "")
}

enum class RunMode(
    val key: String,
    val label: String,
    val requiresRoot: Boolean
) {
    Normal("normal", "普通", false),
    Root("root", "Root", true),
    Shizuku("shizuku", "Shizuku", false);

    // 普通与 Shizuku 共享核心安装记录，运行数据各自独立。
    val storageKey: String get() = if (requiresRoot) Root.key else Normal.key

    companion object {
        fun fromKey(raw: String?): RunMode? {
            val value = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == value }
        }
    }
}

enum class CoreSourceStatus {
    NotApplicable,
    Matched,
    UnknownLegacy,
    Mismatched
}

data class RuntimeState(
    val status: ServiceStatus = ServiceStatus.Stopped,
    val port: Int = 9321,
    val token: String = "",
    val variant: ApiVariant = ApiVariant.Stable,
    val runMode: RunMode = RunMode.Normal,
    val listenMode: RuntimeListenMode = RuntimeListenMode.Ipv4Only,
    val pid: Int? = null,
    val uptimeSeconds: Long = 0,
    val localUrl: String = "",
    val lanUrl: String = "",
    val lanIpv6Url: String = "",
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val transition: RuntimeTransition? = null
)

data class CoreInfo(
    val variant: ApiVariant,
    val version: String?,
    val isInstalled: Boolean,
    val isUpdating: Boolean = false,
    val availableVersion: String? = null,
    val hasVersionUpdate: Boolean = false,
    val sourceMismatch: Boolean = false,
    val sourceStatus: CoreSourceStatus = CoreSourceStatus.NotApplicable,
    val desiredSource: String? = null,
    val pullRequestNumbers: List<Int> = emptyList(),
    val sourceCommitSha: String = "",
    val updatedPullRequestHeads: Map<Int, String> = emptyMap(),
    val remoteVersion: String? = null,
    val remoteBranch: String? = null,
    val remoteCommit: CoreRemoteCommit? = null,
    val updateRelation: CoreUpdateRelation = CoreUpdateRelation.Unknown,
    val updateCheckError: String? = null,
    val updateCheckedAtEpochMillis: Long? = null,
    val sourceInstalledAtEpochMillis: Long = 0L,
    val sourceCommitPublishedAt: String = ""
) {
    val isReady: Boolean
        get() = isInstalled && !sourceMismatch

    val needsAttention: Boolean
        get() = sourceMismatch ||
            sourceStatus == CoreSourceStatus.UnknownLegacy ||
            hasVersionUpdate
}

data class CoreDownloadProgress(
    val inProgress: Boolean = false,
    val variant: ApiVariant? = null,
    val actionLabel: String = "",
    val stageText: String = "",
    val progress: Float? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L
)

data class LogEntry(
    val timestamp: Long = System.currentTimeMillis(),
    val level: LogLevel = LogLevel.Info,
    val message: String = "",
    val source: AppLogSource = AppLogSource.App,
    val tag: String = "",
    /** Primary source/category, aligned with stable core logview.js semantics. */
    val category: String = "",
    /** Normalized raw tags retained for search/debug context; not exposed as filter chips. */
    val tags: List<String> = emptyList()
)

enum class LogLevel { Info, Warn, Error }

enum class AppLogSource(val label: String) {
    Core("核心"),
    App("App"),
    NormalBootstrap("普通启动"),
    RootBootstrap("Root启动")
}

data class GithubRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val publishedAt: String,
    val zipballUrl: String,
    val commitSha: String = "",
    val version: String = ""
)

data class CoreRevision(
    val commitSha: String,
    val title: String,
    val message: String,
    val author: String,
    val committedAt: String,
    val version: String,
    val archiveUrl: String
) {
    val shortSha: String
        get() = commitSha.take(7)

    val displayVersion: String
        get() = version.trim().ifBlank { "版本读取失败" }
}

data class CoreRevisionPage(
    val revisions: List<CoreRevision>,
    val page: Int,
    val hasNextPage: Boolean
)

enum class CoreDiffLineType {
    Context,
    Added,
    Removed,
    Header
}

data class CoreDiffLine(
    val type: CoreDiffLineType,
    val content: String,
    val oldLineNumber: Int? = null,
    val newLineNumber: Int? = null
)

data class CoreRevisionFileChange(
    val path: String,
    val previousPath: String? = null,
    val status: String,
    val additions: Int,
    val deletions: Int,
    val changes: Int,
    val lines: List<CoreDiffLine> = emptyList(),
    val patchUnavailableReason: String? = null
)

data class CoreRevisionDetails(
    val revision: CoreRevision,
    val files: List<CoreRevisionFileChange>,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int
)

data class GithubProxyOption(
    val id: String,
    val name: String,
    val baseUrl: String,
    val isOriginal: Boolean = false
)

data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val folderPath: String = ""
)

@Serializable
data class RequestRecord(
    val id: Long = System.currentTimeMillis(),
    val timestamp: Long = System.currentTimeMillis(),
    val scene: String = "",
    val method: String = "GET",
    val url: String = "",
    val statusCode: Int? = null,
    val durationMs: Long? = null,
    val success: Boolean = false,
    val errorMessage: String? = null,
    val responseSnippet: String? = null,
    val requestId: String? = null,
    val fileNameMatch: FileNameMatchSummary? = null
)

@Serializable
data class FileNameMatchSummary(
    val fileName: String,
    val fileHash: String?,
    val fileSize: Long?,
    val videoDuration: Long?
)
