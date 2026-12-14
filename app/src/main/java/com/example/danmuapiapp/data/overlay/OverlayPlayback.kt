package com.example.danmuapiapp.data.overlay

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.abs


// Usage events are an incremental history, not a complete set of live activities.
// The latest resume supersedes the previous one even when an OEM omits its pause.
internal class ForegroundActivities {
    private var pkg: String? = null
    private var name: String? = null

    private var lastResumedPkg: String? = null
    private var lastResumeAt = -1L
    var visitId = 0L
        private set

    fun resume(pkg: String, activity: String?, at: Long = 0L) {
        // The usage query replays its last second. Only a new resume in a different
        // package starts a visit, even if home and the player both resumed between polls.
        if (at >= lastResumeAt) {
            if (lastResumedPkg != pkg) visitId = at
            lastResumeAt = at
            lastResumedPkg = pkg
        }
        this.pkg = pkg
        name = activity
    }

    fun pause(pkg: String, activity: String?) {
        if (this.pkg == pkg && name == activity) {
            this.pkg = null
            name = null
        }
    }

    fun clear() {
        lastResumeAt = -1
        lastResumedPkg = null
        pkg = null
        name = null
    }

    fun foregroundPackage() = pkg
    fun foregroundActivity() = name
}

internal data class EpisodeQuery(val pkg: String, val title: String)
internal data class VideoClock(val position: Long, val updatedAt: Long, val speed: Float) {
    fun at(now: Long) = (position + ((now - updatedAt).coerceAtLeast(0) * speed.toDouble()).toLong()).coerceAtLeast(0)
}

// Only an explicit selection in the current player visit may start a local clock.
internal class ManualDanmuTimeline {
    private var lastClock: VideoClock? = null
    private var lastReportedSpeed: Float? = null
    var localClock: VideoClock? = null
        private set

    fun sync(player: VideoClock?, now: Long, reportedSpeed: Float? = null): VideoClock {
        val previous = lastClock
        val clock = player ?: if (previous == null || localClock == null ||
            (reportedSpeed != null && reportedSpeed != lastReportedSpeed)) {
            VideoClock(previous?.at(now) ?: 0, now, reportedSpeed ?: previous?.speed ?: 1f)
        } else previous
        localClock = clock.takeIf { player == null }
        lastReportedSpeed = reportedSpeed
        lastClock = clock
        return clock
    }

    fun adjust(clock: VideoClock) {
        if (localClock == null) return
        lastClock = clock
        localClock = clock
    }
}

internal fun EpisodeQuery.adoptsTitle(next: EpisodeQuery?) =
    title.isBlank() && next != null && next.pkg == pkg && next.title.isNotBlank()

internal class PlaybackTimeline {
    private var clock: VideoClock? = null
    private var lastPosition = -1L
    private var lastStamp = -1L
    private var previousDrift = 0L

    fun continueAt(rate: Float, now: Long): VideoClock? {
        val previous = clock ?: return null
        if (previous.speed == rate) return previous
        previousDrift = 0L
        return VideoClock(previous.at(now), now, rate).also { clock = it }
    }

    fun update(position: Long, updatedAt: Long, speed: Float, now: Long): VideoClock {
        val previous = clock
        val positionChanged = position != lastPosition
        val freshStamp = updatedAt in 1..now && updatedAt != lastStamp
        val sampleAt = if (freshStamp) updatedAt else now
        val projected = VideoClock(position, sampleAt, speed).at(now)
        val predicted = previous?.at(now) ?: projected
        val drift = projected - predicted
        val tolerance = 350 * maxOf(1f, abs(speed))
        val confirmedOffset = abs(drift) > tolerance && abs(previousDrift) > tolerance &&
            (drift > 0) == (previousDrift > 0)
        val align = positionChanged && (abs(drift) > 1500 * maxOf(1f, abs(speed)) ||
            (previous?.speed == speed && confirmedOffset))
        if (positionChanged || previous?.speed != speed) previousDrift = if (align || previous?.speed != speed) 0 else drift
        val next = when {
            previous == null -> VideoClock(position, sampleAt, speed)
            speed == 0f && previous.speed == 0f && !positionChanged -> previous
            speed == 0f -> VideoClock(position, sampleAt, speed)
            align || previous.speed == 0f -> VideoClock(projected, now, speed)
            previous.speed != speed -> VideoClock(predicted, now, speed)
            else -> previous
        }
        lastPosition = position
        lastStamp = updatedAt
        clock = next
        return next
    }
}

private val episodeSuffix = Regex("""(?i)\bS\d+E\d+\b""")
private fun explicitEpisode(title: String) = episodeSuffix.containsMatchIn(title)

internal fun stableEpisodeTitle(last: String?, raw: String, sameMedia: Boolean): String {
    if (last == null) return raw
    if (raw.isEmpty()) return if (sameMedia) last else ""
    return if (last.substringBeforeLast(" S") == raw) last else raw
}

internal fun isFilmlyPlaybackActivity(activity: String?) = activity == null || activity == FILMLY_PLAYER_ACTIVITY

internal enum class PlaybackRateSource(val label: String) {
    MediaSession("系统媒体会话"),
    PlayerLabel("播放器倍速标记"),
    Filmly("网易爆米花内部倍速")
}

internal data class OverlayRateSync(val pkg: String, val source: PlaybackRateSource)

internal data class OverlaySample(
    val pkg: String? = null, val query: EpisodeQuery? = null, val clock: VideoClock? = null, val status: String = "",
    val betweenActivities: Boolean = false, val hasMedia: Boolean = query != null, val visitId: Long = 0,
    val videoActive: Boolean = false, val rateSource: PlaybackRateSource? = null,
    val reportedSpeed: Float? = null
)

internal class OverlayVisit {
    var pkg: String? = null
        private set
    var controlsHidden = false
        private set
    private var visitId = 0L

    fun observe(foreground: String?, betweenActivities: Boolean, entry: Long = 0): Boolean {
        if (betweenActivities || (pkg == foreground && visitId == entry)) return false
        visitId = entry
        pkg = foreground
        controlsHidden = false
        return true
    }

    fun hideControls() {
        controlsHidden = true
    }
}

internal class OverlayMatchTracker {
    private var pending: EpisodeQuery? = null
    private var lastForegroundAt = 0L

    fun select(current: EpisodeQuery?, sample: OverlaySample, now: Long): EpisodeQuery? {
        if (sample.pkg != null) lastForegroundAt = now
        if (sample.betweenActivities && now - lastForegroundAt < 2000) return current
        val next = sample.query
        // Metadata may arrive in two updates. Confirm a changed title before
        // cancelling an in-flight match, but never show the prior episode over it.
        if (current != null && current.pkg == sample.pkg && next != null && next != current && next != pending) {
            pending = next
            return current
        }
        pending = null
        return next ?: current?.takeIf { it.pkg == sample.pkg }
    }
}

internal fun joinMediaTitle(title: String, subtitle: String): String = when {
    subtitle.isBlank() || title.contains(subtitle) -> title
    subtitle.contains(title) -> subtitle
    else -> "$title $subtitle".trim()
}

internal class OverlayPlaybackReader(private val context: Context) {
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val lock = context.getSystemService(KeyguardManager::class.java)
    private val mediaSessions = context.getSystemService(MediaSessionManager::class.java)
    private val foreground = ForegroundActivities()
    private var cursor = 0L
    private var previousSession: MediaSession.Token? = null
    private var previousMediaId = ""
    private var previousQuery: EpisodeQuery? = null
    private var timeline = PlaybackTimeline()
    private var nativeStamp = -1L
    private var playingSession: MediaSession.Token? = null

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val now = System.currentTimeMillis()
        if (cursor == 0L || cursor > now || now - cursor > 60_000) {
            foreground.clear()
            cursor = now - minOf(SystemClock.elapsedRealtime(), 86_400_000L)
        }
        val events = usage.queryEvents(cursor, now) ?: return null
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> foreground.resume(event.packageName, event.className, event.timeStamp)
                UsageEvents.Event.MOVE_TO_BACKGROUND, UsageEvents.Event.ACTIVITY_STOPPED -> foreground.pause(event.packageName, event.className)
                UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> foreground.clear()
            }
        }
        cursor = now - 1000
        return foreground.foregroundPackage()
    }

    @Suppress("DEPRECATION")
    fun read(config: OverlayConfig): OverlaySample {
        if (!power.isInteractive || lock.isKeyguardLocked) return OverlaySample()
        val pkg = foregroundPackage() ?: return OverlaySample(betweenActivities = true)
        if (pkg == context.packageName || !config.allows(pkg)) return OverlaySample()
        // Filmly can retain a paused media session while the library is in front.
        if (pkg == FILMLY && !isFilmlyPlaybackActivity(foreground.foregroundActivity())) {
            playingSession = null
            return OverlaySample(pkg, status = "等待播放器开始播放", hasMedia = true, visitId = foreground.visitId)
        }
        val component = ComponentName(context, PlayerOverlayService::class.java)
        val activeSessions = runCatching { mediaSessions.getActiveSessions(component) }.getOrDefault(emptyList())
        return readPlayer(config, pkg, activeSessions).copy(visitId = foreground.visitId)
    }

    private fun readPlayer(config: OverlayConfig, pkg: String, activeSessions: List<MediaController>): OverlaySample {
        val candidates = activeSessions.filter { it.packageName == pkg }
        val current = candidates.mapNotNull { controller ->
            val state = controller.playbackState
            if (state != null && state.state in terminalStates) return@mapNotNull null
            val metadata = controller.metadata
            fun field(key: String) = metadata?.getText(key)?.toString()?.trim().orEmpty()
            val title = field(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).ifEmpty { field(MediaMetadata.METADATA_KEY_TITLE) }
            val subtitle = field(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            // Blacklist mode should not turn background music metadata into a video match.
            if (config.mode == OverlayMode.Blacklist && field(MediaMetadata.METADATA_KEY_ARTIST).isNotBlank() &&
                (metadata?.getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER) ?: 0) > 0) return@mapNotNull null
            val raw = joinMediaTitle(stripSpeedLabel(title), stripSpeedLabel(subtitle))
            val extras = if (pkg == FILMLY) controller.extras else null
            val nativeClock = extras?.takeIf { it.containsKey(VLC_STAMP) }?.let {
                VideoClock(it.getLong(VLC_TIME), it.getLong(VLC_STAMP), it.getFloat(VLC_RATE))
            }
            SessionSample(controller.sessionToken, state, field(MediaMetadata.METADATA_KEY_MEDIA_ID), raw,
                labelPlaybackRate(subtitle) ?: labelPlaybackRate(title), nativeClock)
        }.maxWithOrNull(compareBy<SessionSample> { it.title.isNotEmpty() && it.usable }
            .thenBy { it.state?.state in movingStates }
            .thenBy { it.title.isNotEmpty() }.thenBy { it.token == previousSession })
            ?: run {
                playingSession = null
                return OverlaySample(pkg, status = "等待播放器开始播放")
            }

        val now = SystemClock.elapsedRealtime()
        val native = current.native
        val transition = current.labelRate != null || (native != null && now - native.updatedAt in 0..800)
        val rawTitle = overlayMatchTitle(current.title)
        val last = previousQuery?.takeIf { it.pkg == pkg }
        // Speed UI can temporarily publish just the series (or no title at all).
        // A real episode number always wins, including a change while fast forwarding.
        val sameMedia = current.token == previousSession && (current.mediaId.isBlank() || previousMediaId.isBlank() || current.mediaId == previousMediaId)
        val matchTitle = if (last != null && sameMedia && transition && !explicitEpisode(rawTitle)) last.title
            else stableEpisodeTitle(last?.title, rawTitle, sameMedia)
        val query = matchTitle.takeIf { it.isNotBlank() }?.let { EpisodeQuery(pkg, it) }

        val state = current.state
        if (state == null || state.state !in visibleStates) {
            playingSession = null
            return OverlaySample(pkg, query, status = "等待播放器开始播放", hasMedia = true)
        }
        val changedMedia = query != previousQuery || previousSession != current.token
        if (changedMedia) {
            timeline = PlaybackTimeline()
            nativeStamp = -1L
        }
        previousSession = current.token
        previousQuery = query
        previousMediaId = current.mediaId
        val reported = state.playbackSpeed.takeIf { it in 0.25f..8f }
        val moving = state.state in movingStates
        // Browsing can leave a zero-position paused session registered.
        val videoActive = moving || playingSession == current.token || state.position > 0
        playingSession = current.token.takeIf { videoActive }
        val nativeClock = native?.takeIf { it.updatedAt > 0 && now - it.updatedAt in 0..1500 && it.speed in 0.25f..8f }
        // A 1× media session can also be a player that never reports rate changes.
        val rateSource = if (moving) when {
            nativeClock != null -> PlaybackRateSource.Filmly
            current.labelRate != null -> PlaybackRateSource.PlayerLabel
            reported != null && reported != 1f -> PlaybackRateSource.MediaSession
            else -> null
        } else null
        val speed = if (moving) nativeClock?.speed ?: current.labelRate ?: reported ?: 1f else 0f
        val clock = when {
            !moving && state.position >= 0 -> timeline.update(state.position, now, 0f, now)
            moving && nativeClock != null && nativeClock.updatedAt != nativeStamp -> {
                nativeStamp = nativeClock.updatedAt
                timeline.update(nativeClock.position, nativeClock.updatedAt, speed, now)
            }
            // A stale session sample must not snap VLC back to the pre-gesture position.
            moving && native != null && nativeStamp == native.updatedAt &&
                (nativeClock != null || (native.speed == 1f && state.lastPositionUpdateTime in 1..nativeStamp)) ->
                timeline.continueAt(native.speed, now)
            state.position >= 0 -> timeline.update(state.position, state.lastPositionUpdateTime, speed, now)
            else -> timeline.continueAt(speed, now)
        }
        return OverlaySample(pkg, query, clock, status = when {
            clock == null -> "$pkg · 等待播放进度"
            query == null -> "播放器未提供标题，可手动搜索剧集"
            else -> ""
        }, hasMedia = true, videoActive = videoActive, rateSource = rateSource.takeIf { clock != null },
            reportedSpeed = speed)
    }

    private data class SessionSample(val token: MediaSession.Token, val state: PlaybackState?, val mediaId: String, val title: String, val labelRate: Float?, val native: VideoClock?) {
        val usable get() = state != null && state.state in visibleStates && state.position >= 0
    }

    private companion object {
        val terminalStates = setOf(PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)
        val movingStates = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_FAST_FORWARDING)
        val visibleStates = movingStates + setOf(PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING)
    }
}
