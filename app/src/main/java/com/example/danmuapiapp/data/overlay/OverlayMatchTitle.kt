package com.example.danmuapiapp.data.overlay

// The local /match endpoint parses a filename containing "title SxxExx".
// Filmly can publish the episode in DISPLAY_TITLE and the series in DISPLAY_SUBTITLE.
private const val EP = """第\s*(\d{1,4})\s*[集话話回]"""
private val episodeFirst = Regex("""^$EP\s*[-:：·|]?\s*(.+)$""")
private val seriesFirst = Regex("""^(.+?)\s*[-:：·|]?\s*$EP(?:[\s:：·|—-]+.*)?$""")
private val onlyEpisode = Regex("""^$EP$""")
private val seasonSuffix = Regex("""(?i)^(.+?)\s*(?:第\s*(\d{1,2})\s*季|S(\d{1,2}))$""")

private val speedLabel = Regex(
    """(?i)(?:^|[\s·|（(【\[]+)(?:正在\s*|长按\s*)?(\d+(?:\.\d+)?)\s*(?:倍速(?:播放)?(?:中)?|[x×](?:\s*(?:speed|倍速|播放))?)[）)】\]]*\s*$"""
)
internal fun labelPlaybackRate(text: String): Float? = speedLabel.find(text)?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it in 0.25f..8f }
private val speedStatus = setOf("倍速播放", "长按加速", "长按加速中", "加速播放中", "正在快进", "快进中")
internal fun stripSpeedLabel(text: String) = text.replace(speedLabel, "").trim().takeUnless { it in speedStatus }.orEmpty()

internal fun overlayMatchTitle(raw: String): String {
    val text = raw.trim()
    if (onlyEpisode.matches(text)) return ""
    val prefix = episodeFirst.matchEntire(text)
    val (series, episode) = if (prefix != null) {
        prefix.groupValues[2].trim() to prefix.groupValues[1]
    } else {
        val suffix = seriesFirst.matchEntire(text) ?: return text
        suffix.groupValues[1].trim() to suffix.groupValues[2]
    }
    val season = seasonSuffix.matchEntire(series)
    val name = season?.groupValues?.get(1)?.trim() ?: series
    val number = season?.groupValues?.drop(2)?.firstOrNull { it.isNotEmpty() } ?: "1"
    return "$name S" + number.toInt().toString().padStart(2, '0') + "E" + episode.toInt().toString().padStart(2, '0')
}
