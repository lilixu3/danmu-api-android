package com.example.danmuapiapp.data.overlay

internal data class OnScreenComment(val line: PlacedComment, val enteredAt: Long)

// Cue times use the player's position. Once admitted to a lane, a comment moves
// with elapsed playback time, so a coarse position correction cannot move its glyphs.
internal class CommentPresentation(
    private val lines: List<PlacedComment>, private val width: Int, rows: Int,
    private val gap: Float, private val travelMs: Long
) {
    private val visible = ArrayList<OnScreenComment>()
    val active: List<OnScreenComment> get() = visible
    private val tails = arrayOfNulls<OnScreenComment>(rows)
    private var next = 0
    private var media: VideoClock? = null
    private var offset = 0
    private var motion = VideoClock(0, 0, 0f)
    var motionMs = 0L
        private set

    fun sync(clock: VideoClock, offsetMs: Int, now: Long, reset: Boolean = false) {
        val old = media
        if (!reset && old == clock && offset == offsetMs) return
        val position = clock.at(now) + offsetMs
        val correction = if (old != null) clock.at(now) - old.at(now) else 0L
        if (old == null || old.speed != clock.speed) {
            motion = VideoClock(motion.at(now), now, clock.speed)
        }
        media = clock
        val seek = correction < -3000 || (correction > 10_000 && clock.speed != 1f) ||
            (old?.speed == 0f && clock.speed == 0f && correction != 0L)
        if (reset || old == null || offset != offsetMs || seek) {
            visible.clear()
            tails.fill(null)
            next = firstVisible(lines, position, travelMs)
        } else if (correction > 0) {
            // Skip the interval the player jumped over. Starting all of its cues
            // in one frame would create a burst and collisions on occupied lanes.
            next = maxOf(next, firstCueAfter(lines, position - 1))
        }
        offset = offsetMs
    }

    fun frame(now: Long): Boolean {
        val clock = media ?: return false
        val position = clock.at(now) + offset
        motionMs = motion.at(now)
        var expired = 0
        while (expired < visible.size && motionMs - visible[expired].enteredAt >= travelMs) expired++
        if (expired > 0) visible.subList(0, expired).clear()
        while (next < lines.size && lines[next].item.timeMs <= position) {
            val line = lines[next++]
            val age = position - line.item.timeMs
            if (age >= travelMs) continue
            val enteredAt = motionMs - age
            val tail = tails[line.row]
            if (tail != null && !canFollow(tail.line, enteredAt - tail.enteredAt, line.width, line.fixed, width, travelMs, gap)) continue
            val cue = OnScreenComment(line, enteredAt)
            tails[line.row] = cue
            visible.add(cue)
        }
        return clock.speed > 0f && (visible.isNotEmpty() || next < lines.size)
    }
}
