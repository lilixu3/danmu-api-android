package com.example.danmuapiapp.data.overlay

internal const val TRAVEL_MS = 6500L

internal data class PlacedComment(val item: OverlayComment, val width: Float, val row: Int) {
    val fixed = item.mode == 4 || item.mode == 5

    fun xAt(now: Long, screenWidth: Int, travelMs: Long = TRAVEL_MS) = xAfter(now - item.timeMs, screenWidth, travelMs)

    fun xAfter(age: Long, screenWidth: Int, travelMs: Long): Float {
        if (fixed) return (screenWidth - width) * 0.5f
        val progress = age.toFloat() / travelMs
        return screenWidth - progress * (screenWidth + width)
    }
}

// Layout is deterministic for a given viewport, including after a seek. Only the
// last accepted comment per lane is needed to check entry and exit collisions.
internal fun layoutComments(comments: List<OverlayComment>, width: Int, rows: Int, gap: Float,
                            travelMs: Long = TRAVEL_MS, measure: (String) -> Float): List<PlacedComment> {
    val tails = arrayOfNulls<PlacedComment>(rows)
    return buildList {
        for (item in comments) {
            val textWidth = measure(item.text)
            val fixed = item.mode == 4 || item.mode == 5
            val order = if (item.mode == 4) tails.lastIndex downTo 0 else tails.indices
            for (row in order) {
                val old = tails[row]
                if (old != null && !canFollow(old, item.timeMs - old.item.timeMs, textWidth, fixed, width, travelMs, gap)) continue
                val line = PlacedComment(item, textWidth, row)
                tails[row] = line
                add(line)
                break
            }
        }
    }
}

internal fun canFollow(old: PlacedComment, elapsed: Long, nextWidth: Float, fixed: Boolean,
                       width: Int, travelMs: Long, gap: Float): Boolean {
    if (elapsed >= travelMs) return true
    if (fixed || old.fixed) return false
    val fraction = elapsed.toFloat() / travelMs
    return fraction * (width + old.width) >= old.width + gap &&
        width - (1 - fraction) * (width + nextWidth) >= gap
}

internal fun firstVisible(lines: List<PlacedComment>, now: Long, travelMs: Long = TRAVEL_MS) =
    firstCueAfter(lines, now - travelMs)

internal fun firstCueAfter(lines: List<PlacedComment>, time: Long): Int {
    var lo = 0
    var hi = lines.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].item.timeMs <= time) lo = mid + 1 else hi = mid
    }
    return lo
}
