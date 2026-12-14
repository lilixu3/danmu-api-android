package com.example.danmuapiapp.data.overlay

import android.content.SharedPreferences
import com.example.danmuapiapp.data.util.RuntimeApiAccess
import com.example.danmuapiapp.xposed.OverlayButtonPosition
import com.example.danmuapiapp.xposed.PlayerPlaybackSnapshot
import com.example.danmuapiapp.xposed.manualPositionMs
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class PlayerOverlayTest {
    @Test fun displaySettingsInheritGlobalValuesAndOnlyOverrideTheAdjustedPlayer() {
        val values = mutableMapOf("style.size" to 24, "style.speed" to 6, "style.rows" to 8, "style.offset" to 500)
        val prefs = displayPrefs(values)
        val player = "org.example.player"
        val other = "org.example.other"
        val inherited = OverlayDisplaySettings(OverlayStyle(24, 6, 8), offsetMs = 500)
        assertEquals(inherited, OverlayPreferences.displaySettings(prefs, player))

        OverlayPreferences.adjustDisplay(prefs, player, OverlayDisplaySetting.Rows, -1)
        OverlayPreferences.adjustDisplay(prefs, player, OverlayDisplaySetting.Offset, -1)
        assertEquals(inherited, OverlayPreferences.displaySettings(prefs, other))
        assertEquals(inherited.copy(style = inherited.style.copy(rows = 7), offsetMs = 0, customized = true),
            OverlayPreferences.displaySettings(prefs, player))

        OverlayPreferences.adjustDisplay(prefs, null, OverlayDisplaySetting.Size, 1)
        OverlayPreferences.adjustDisplay(prefs, null, OverlayDisplaySetting.Offset, 1)
        assertEquals(25, OverlayPreferences.displaySettings(prefs, player).style.size)
        assertEquals(0, OverlayPreferences.displaySettings(prefs, player).offsetMs)
        assertEquals(1000, OverlayPreferences.displaySettings(prefs, other).offsetMs)

        OverlayPreferences.resetPlayerDisplay(prefs, player)
        assertEquals(OverlayPreferences.displaySettings(prefs, null), OverlayPreferences.displaySettings(prefs, player))
    }

    private fun displayPrefs(values: MutableMap<String, Int>): SharedPreferences {
        return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getInt" -> values[args!![0] as String] ?: args[1]
                "contains" -> values.containsKey(args!![0] as String)
                "edit" -> {
                    val changes = mutableMapOf<String, Int?>()
                    val type = SharedPreferences.Editor::class.java
                    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { editor, operation, arguments ->
                        when (operation.name) {
                            "putInt" -> editor.also { changes[arguments!![0] as String] = arguments[1] as Int }
                            "remove" -> editor.also { changes[arguments!![0] as String] = null }
                            "apply" -> changes.forEach { (key, value) ->
                                if (value == null) values.remove(key) else values[key] = value
                            }
                            else -> error("Unexpected editor method ${operation.name}")
                        }
                    }
                }
                else -> error("Unexpected preferences method ${method.name}")
            }
        } as SharedPreferences
    }

    @Test fun buttonDocksToNearestEdgeAndKeepsItsHeight() {
        val start = OverlayButtonPosition()
        val left = start.movedBy(-800f, -100f, 1000, 400)
        assertEquals(200, left.x(1000))
        assertEquals(0, left.docked().x(1000))
        assertEquals(100, left.docked().y(400))
        val right = left.movedBy(600f, 700f, 1000, 400)
        assertEquals(1000, right.docked().x(1000))
        assertEquals(400, right.docked().y(400))
    }

    @Test fun buttonVisibilityUsesTheActiveModeWithoutBlockingComments() {
        val pkg = "org.example.player"
        val config = OverlayConfig(true, setOf(pkg))
        val preferences = OverlayButtonVisibility(setOf(pkg))
        assertTrue(config.allows(pkg))
        assertFalse(preferences.shows(OverlayMode.Whitelist, pkg))
        assertTrue(preferences.shows(OverlayMode.Blacklist, pkg))
        assertFalse(preferences.copy(showInBlacklist = false).shows(OverlayMode.Blacklist, pkg))
        assertTrue(preferences.copy(showInBlacklist = false).shows(OverlayMode.Whitelist, "org.example.other"))
    }

    @Test fun enablingRequiresEveryOverlayPermissionAndReportsWhatIsMissing() {
        val all = (1 shl OverlayPermission.entries.size) - 1
        for (mask in 0..all) {
            val permissions = OverlayPermissions(
                mask and 1 != 0,
                mask and 2 != 0,
                mask and 4 != 0
            )
            val expected = OverlayPermission.entries.filterIndexed { index, _ -> mask and (1 shl index) == 0 }
            assertEquals(expected, permissions.missing)
            assertEquals(mask == all, permissions.ready)
        }
    }

    @Test fun routesOnlyExactEnabledPackages() {
        val config = OverlayConfig(false, setOf("org.example.player"))
        assertFalse(config.allows("org.example.player"))
        assertTrue(config.copy(enabled = true).allows("org.example.player"))
        assertFalse(config.copy(enabled = true).allows("org.example.player.beta"))
        assertFalse(config.copy(enabled = true).allows(null))
        assertFalse(OverlayPreferences.validPackage("org.example.*"))
        assertTrue(OverlayPreferences.validPackage("org.example.player_1"))
    }

    @Test fun switchingModesKeepsSeparateListsAndProtectsNativeHosts() {
        val white = OverlayConfig(true, setOf("com.netease.filmlytv"))
        val black = white.copy(mode = OverlayMode.Blacklist).withList(setOf("org.example.skip"))
        assertEquals(white.packages, black.packages)
        assertTrue(black.allows("com.netease.filmlytv"))
        assertTrue(black.allows("org.example.newplayer"))
        assertFalse(black.allows("org.example.skip"))
        OverlayConfig.nativeHosts.forEach { assertFalse(black.allows(it)) }
        assertFalse(black.copy(enabled = false).allows("org.example.newplayer"))
        assertTrue(black.copy(blocked = emptySet(), packages = emptySet()).canWatch)
        assertEquals(white.packages, black.copy(mode = OverlayMode.Whitelist).activeList)
    }

    @Test fun hidingTheControlsLastsUntilReenteringThePlayer() {
        val visit = OverlayVisit()
        assertTrue(visit.observe("filmly", false, 1000))
        assertFalse(visit.controlsHidden)
        visit.hideControls()
        assertFalse(visit.observe(null, true))
        assertFalse(visit.observe("filmly", false, 1000))
        assertTrue(visit.controlsHidden)
        // The user left and returned between polls.
        assertTrue(visit.observe("filmly", false, 5000))
        assertFalse(visit.controlsHidden)
        visit.hideControls()
        assertTrue(visit.observe(null, false))
        assertTrue(visit.observe("filmly", false, 7000))
        assertFalse(visit.controlsHidden)
    }

    @Test fun longPressSpeedChangesDoNotBecomeEpisodeChanges() {
        val raw = joinMediaTitle(stripSpeedLabel("第1集"), stripSpeedLabel("错爱2 （3倍速）"))
        val key = overlayMatchTitle(raw)
        assertEquals("错爱2 S01E01", key)
        assertEquals(3f, labelPlaybackRate("错爱2 （3倍速）")!!, 0.01f)
        assertEquals(2f, labelPlaybackRate("2 倍速播放中")!!, 0.01f)
        assertEquals("", stripSpeedLabel("2 倍速播放中"))
        assertEquals(key, stableEpisodeTitle(key, "错爱2", false))
        assertEquals(key, stableEpisodeTitle(key, "", true))
        assertEquals("错爱2 S01E02", stableEpisodeTitle(key, "错爱2 S01E02", true))
        assertEquals("速度与激情", stripSpeedLabel("速度与激情"))
    }

    @Test fun explicitRateChangesPreserveTheClockThroughPressAndRelease() {
        val timeline = PlaybackTimeline()
        timeline.update(1000, 100, 1f, 100)
        val held = timeline.update(1000, 100, 3f, 600)
        assertEquals(3000L, held.at(1100))
        val released = timeline.continueAt(1f, 1100)!!
        assertEquals(3500L, released.at(1600))
        assertNull(PlaybackTimeline().continueAt(2f, 1100))
    }

    @Test fun fasterPositionReportsWithoutARateOnlyRealignTheTimeline() {
        val timeline = PlaybackTimeline()
        timeline.update(1000, 100, 1f, 100)
        for (step in 1..4) {
            val now = 100L + 1000 * step
            val position = 1000L + 3000 * step
            val clock = timeline.update(position, now, 1f, now)
            assertEquals(1f, clock.speed, 0.01f)
            assertEquals(position + 250, clock.at(now + 250))
        }
        val released = timeline.update(14_000, 5100, 1f, 5100)
        assertEquals(14_500L, released.at(5600))
    }

    @Test fun smallUnreportedSkipAlignsOnceWithoutAChangeOfRate() {
        val timeline = PlaybackTimeline()
        timeline.update(1000, 100, 1f, 100)
        // The player gave no new positions during the hold.
        assertEquals(2000L, timeline.update(1000, 100, 1f, 1100).at(1100))
        timeline.update(2700, 1100, 1f, 1100)
        val aligned = timeline.update(2950, 1350, 1f, 1350)
        assertEquals(1f, aligned.speed, 0.01f)
        assertEquals(3050L, aligned.at(1450))
    }

    @Test fun normalSpeedCommentsKeepMovingDuringRepeatedForwardCorrections() {
        val width = 1000
        val first = PlacedComment(OverlayComment(1000, 1, -1, "onscreen"), 100f, 0)
        val skipped = PlacedComment(OverlayComment(2000, 1, -1, "skipped"), 100f, 1)
        val next = PlacedComment(OverlayComment(6100, 1, -1, "next"), 100f, 1)
        val presentation = CommentPresentation(listOf(first, skipped, next), width, 2, 12f, TRAVEL_MS)
        presentation.sync(VideoClock(1000, 1000, 1f), 0, 1000)
        presentation.frame(1000)
        val onScreen = presentation.active.single()

        presentation.sync(VideoClock(3500, 1150, 1f), 0, 1150)
        presentation.frame(1150)
        assertSame(onScreen, presentation.active.single())
        assertEquals(first.xAfter(150, width, TRAVEL_MS),
            first.xAfter(presentation.motionMs - onScreen.enteredAt, width, TRAVEL_MS), 0.01f)

        presentation.sync(VideoClock(6000, 1300, 1f), 0, 1300)
        presentation.frame(1400)
        assertEquals(listOf(first, next), presentation.active.map { it.line })
        assertEquals(400L, presentation.motionMs - onScreen.enteredAt)
        assertEquals(0L, presentation.motionMs - presentation.active.last().enteredAt)
    }

    @Test fun presentationFollowsExplicitRateAndHandlesPausedSeek() {
        val first = PlacedComment(OverlayComment(1000, 5, -1, "fixed"), 100f, 0)
        val later = PlacedComment(OverlayComment(40_000, 1, -1, "after seek"), 100f, 0)
        val presentation = CommentPresentation(listOf(first, later), 1000, 1, 12f, TRAVEL_MS)
        presentation.sync(VideoClock(1000, 1000, 1f), 0, 1000)
        presentation.frame(1000)
        val onScreen = presentation.active.single()

        presentation.sync(VideoClock(2500, 1500, 3f), 0, 1500)
        presentation.frame(2000)
        assertSame(onScreen, presentation.active.single())
        assertEquals(2000L, presentation.motionMs - onScreen.enteredAt)

        presentation.sync(VideoClock(4000, 2000, 0f), 0, 2000)
        assertFalse(presentation.frame(5000))
        assertSame(onScreen, presentation.active.single())
        assertEquals(2000L, presentation.motionMs - onScreen.enteredAt)

        presentation.sync(VideoClock(40_000, 5100, 0f), 0, 5100)
        assertFalse(presentation.frame(5100))
        assertEquals(later, presentation.active.single().line)
    }

    @Test fun scrollSpeedChangesTravelTimeWithoutChangingCueStartOrMediaClock() {
        val style = OverlayStyle(speedQuarter = 8, rows = 1)
        val line = PlacedComment(OverlayComment(1000, 1, -1, "first"), 100f, 0)
        assertEquals(1000f, line.xAt(1000, 1000, style.travelMs), 0.01f)
        assertEquals(-100f, line.xAt(4250, 1000, style.travelMs), 0.01f)
        assertEquals(1, firstVisible(listOf(line), 4250, style.travelMs))
        assertEquals(OverlayStyle(12, 12, 16), OverlayStyle(2, 20, 40).bounded())
    }

    @Test fun latestResumeWinsEvenIfAnEarlierPauseWasLost() {
        val front = ForegroundActivities()
        front.resume("player", "Video")
        assertEquals("player", front.foregroundPackage())
        front.resume("home", "Launcher")
        assertEquals("home", front.foregroundPackage())
        front.pause("player", "Video")
        assertEquals("home", front.foregroundPackage())
        front.resume("player", "Video")
        front.pause("home", "Launcher")
        assertEquals("player", front.foregroundPackage())
        front.pause("player", "Video")
        assertNull(front.foregroundPackage())
    }

    @Test fun clockFollowsPauseSeekAndSpeed() {
        assertEquals(34_000L, VideoClock(30_000, 100, 2f).at(2100))
        assertEquals(30_000L, VideoClock(30_000, 100, 0f).at(2100))
        val timeline = PlaybackTimeline()
        timeline.update(3000, 0, 1f, 100)
        val secondPoll = timeline.update(3000, 0, 1f, 350)
        assertEquals(3400L, secondPoll.at(500))
        assertEquals(500L, VideoClock(500, 2100, 1f).at(2100))
        assertEquals("剧名 第5集", joinMediaTitle("剧名", "剧名 第5集"))
        assertEquals("剧名 第5集", joinMediaTitle("剧名", "第5集"))
    }

    @Test fun filmlyLibraryDoesNotCountAsPlaybackEvenWithARetainedMediaSession() {
        val foreground = ForegroundActivities()
        foreground.resume(FILMLY, FILMLY_PLAYER_ACTIVITY, 1000)
        assertTrue(isFilmlyPlaybackActivity(foreground.foregroundActivity()))
        foreground.resume(FILMLY, "$FILMLY.activity.MainActivity", 2000)
        assertFalse(isFilmlyPlaybackActivity(foreground.foregroundActivity()))
        foreground.pause(FILMLY, FILMLY_PLAYER_ACTIVITY)
        assertFalse(isFilmlyPlaybackActivity(foreground.foregroundActivity()))
    }

    @Test fun filmlyTitlesUseTheCoresExplicitEpisodeFormat() {
        val first = joinMediaTitle("第1集", "错爱2")
        val second = joinMediaTitle("青囊传", "第1集 云裳失足误入食人树林")
        assertEquals("错爱2 S01E01", overlayMatchTitle(first))
        assertEquals("青囊传 S01E01", overlayMatchTitle(second))
        assertEquals("剧名 S02E07", overlayMatchTitle("剧名 第2季 第7集"))
        assertEquals("剧名 S02E07", overlayMatchTitle("剧名 S02E07"))
        assertEquals("错爱2", overlayMatchTitle("错爱2"))
        assertEquals("", overlayMatchTitle("第1集"))
    }

    @Test fun transientActivityAndSessionGapsDoNotCancelTheEpisodeRequest() {
        val pkg = "com.netease.filmlytv"
        val tracker = OverlayMatchTracker()
        val first = EpisodeQuery(pkg, "错爱2 S01E01")
        val second = EpisodeQuery(pkg, "青囊传 S01E01")
        assertEquals(first, tracker.select(null, OverlaySample(pkg, first), 1000))
        assertEquals(first, tracker.select(first, OverlaySample(betweenActivities = true), 1200))
        assertEquals(first, tracker.select(first, OverlaySample(pkg), 2000))
        assertEquals(first, tracker.select(first, OverlaySample(pkg, second), 2200))
        assertEquals(second, tracker.select(first, OverlaySample(pkg, second), 2550))
        assertNull(tracker.select(second, OverlaySample(), 2600))
        assertNull(tracker.select(second, OverlaySample(betweenActivities = true), 5000))
    }

    @Test fun manualEpisodeWithoutSessionRendersAndCanBePausedAndAligned() {
        val timeline = ManualDanmuTimeline()
        val start = timeline.sync(null, 10_000)
        assertEquals(0L, start.at(10_000))
        assertSame(start, timeline.sync(null, 11_000))
        val line = PlacedComment(OverlayComment(1500, 1, -1, "first"), 120f, 0)
        val presentation = CommentPresentation(listOf(line), 1000, 1, 12f, TRAVEL_MS)
        presentation.sync(start, 0, 10_000)
        assertTrue(presentation.frame(11_500))
        assertEquals(line, presentation.active.single().line)
        timeline.adjust(VideoClock(1500, 11_500, 0f))
        assertEquals(1500L, timeline.sync(null, 45_000).at(50_000))
        timeline.adjust(VideoClock(manualPositionMs("78", "09")!!, 50_000, 1f))
        assertEquals(4_690_000L, timeline.sync(null, 51_000).at(51_000))
        assertNull(manualPositionMs("0", "60"))
        assertNull(manualPositionMs("-1", "20"))
        assertNull(manualPositionMs("", "10"))
    }

    @Test fun manualSelectionPrefersRealPositionWithoutTitleAndRecoversAfterSignalLoss() {
        val timeline = ManualDanmuTimeline()
        val unavailable = PlayerPlaybackSnapshot("", 0, 0, 0f, false)
        assertNull(unavailable.clock)
        assertNull(unavailable.copy(available = true, position = -1).clock)
        timeline.sync(unavailable.clock, 10_000)
        val playing = PlayerPlaybackSnapshot("", 80_000, 12_000, 2f, true)
        assertEquals(82_000L, timeline.sync(playing.clock, 13_000).at(13_000))
        assertNull(timeline.localClock)
        timeline.adjust(VideoClock(0, 13_000, 1f))
        assertEquals(86_000L, timeline.sync(null, 14_000).at(15_000))
        val paused = playing.copy(position = 90_000, available = false, paused = true)
        assertEquals(0f, paused.reportedSpeed)
        assertNull(paused.copy(position = 0).clock)
        assertEquals(90_000L, timeline.sync(paused.clock, 18_000).at(25_000))
        assertNull(timeline.localClock)
        assertEquals(90_000L, timeline.sync(null, 28_000).at(50_000))
    }

    @Test fun stateWithoutPositionCanPauseAndResumeManualTiming() {
        val timeline = ManualDanmuTimeline()
        timeline.sync(null, 1000, 1.5f)
        assertEquals(3000L, timeline.sync(null, 3000, 0f).at(8000))
        assertEquals(4500L, timeline.sync(null, 8000, 1.5f).at(9000))
    }

    @Test fun untitledSelectionSurvivesMissingSessionAndCanAdoptOnlyItsOwnPlayersFirstTitle() {
        val tracker = OverlayMatchTracker()
        val selected = EpisodeQuery("player", "")
        val named = selected.copy(title = "第 1 集")
        assertEquals(selected, tracker.select(selected, OverlaySample("player"), 1000))
        assertEquals(selected, tracker.select(selected, OverlaySample("player", named), 2000))
        assertEquals(named, tracker.select(selected, OverlaySample("player", named), 2350))
        assertTrue(selected.adoptsTitle(named))
        assertFalse(selected.adoptsTitle(named.copy(pkg = "other")))
        assertFalse(named.adoptsTitle(named.copy(title = "第 2 集")))
        assertNull(tracker.select(selected, OverlaySample("other"), 3000))
        assertNull(tracker.select(null, OverlaySample("player"), 4000))
    }

    @Test fun quarterSecondReportsDoNotResetScrollingAtEachPoll() {
        val timeline = PlaybackTimeline()
        for (elapsed in 0L..6000L step 250) {
            val now = 10_000L + elapsed
            val sample = 4000 + elapsed / 1000 * 1000
            val clock = timeline.update(sample, now, 1f, now)
            assertEquals(4000 + elapsed + 16, clock.at(now + 16))
        }
        assertEquals(1500L, timeline.update(1500, 16_250, 1f, 16_250).at(16_250))
        assertEquals(1500L, timeline.update(1500, 16_500, 0f, 16_500).at(100_000))
        assertEquals(2500L, timeline.update(1500, 18_000, 2f, 18_000).at(18_500))
    }

    @Test fun layoutUsesFullWidthUntilTheLastGlyphLeavesAndSeeksDeterministically() {
        val items = listOf(OverlayComment(100, 1, -1, "first"), OverlayComment(100, 1, -1, "second"),
            OverlayComment(100, 1, -1, "crowded"), OverlayComment(10_000, 5, -1, "top"))
        val plan = layoutComments(items, 2400, 2, 10f) { 300f }
        assertEquals(listOf("first", "second", "top"), plan.map { it.item.text })
        val first = plan.first()
        assertEquals(2400f, first.xAt(100, 2400), 0.01f)
        assertTrue(first.xAt(6000, 2400) < 0)
        assertTrue(first.xAt(6599, 2400) + first.width > 0)
        assertEquals(2, firstVisible(plan, 6600))
        assertEquals(0, firstVisible(plan, 500))
        assertEquals(1050f, plan.last().xAt(11000, 2400), 0.01f)
    }

    @Test fun matchesThroughConfiguredCoreAndLoadsOrderedCommentsFromJsonAndXml() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        val titles = CopyOnWriteArrayList<String>()
        server.createContext("/abc/api/v2/") { exchange ->
            val path = exchange.requestURI.path
            requests += "${exchange.requestMethod} $path ${exchange.requestHeaders.getFirst("Authorization")}"
            val response = (if (path.endsWith("/match")) {
                titles += JSONObject(exchange.requestBody.bufferedReader().readText()).getString("fileName")
                """{"isMatched":true,"matches":[{"animeTitle":"剧名","episodeId":77,"episodeTitle":"第5集"}]}"""
            } else if (path.endsWith("/77")) {
                requests += exchange.requestURI.query
                // The first episode of 触及真心 contains a bell character, which breaks XML.
                """{"count":2,"comments":[{"p":"4,1,16777215,hanjutv","m":"滚\u0007动"},{"p":"1.5,5,255,hanjutv","m":"置顶"}]}"""
            } else {
                """<i><d p="4,1,25,16777215,0,0,0,2">滚动</d><d p="1.5,5,25,255,0,0,0,1">置顶</d></i>"""
            }).toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val access = RuntimeApiAccess(server.address.port, "abc", listOf("/abc"))
            val episode = OverlayComments.load(access, overlayMatchTitle("第1集 错爱2"))
            assertEquals(listOf("错爱2 S01E01"), titles)
            assertEquals(listOf("POST /abc/api/v2/match Bearer abc", "GET /abc/api/v2/comment/77 Bearer abc", "format=json"), requests)
            assertEquals(listOf(1500L, 4000L), episode.comments.map { it.timeMs })
            val manual = OverlayComments.load(access, "", OverlayChoice(88, "手动选择的第8集"))
            assertEquals("手动选择的第8集", manual.label)
            assertEquals(episode.comments, manual.comments)
            assertEquals(listOf("GET /abc/api/v2/comment/88 Bearer abc"), requests.drop(3))
            assertEquals(5, episode.comments.first().mode)
            assertEquals(0xff0000ff.toInt(), episode.comments.first().color)
        } finally {
            server.stop(0)
        }
    }
}
