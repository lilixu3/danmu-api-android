package com.example.danmuapiapp.ui.screen.download

import org.junit.Assert.assertEquals
import org.junit.Test
import com.example.danmuapiapp.domain.model.LocalDanmuResource
import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.renderDownloadFileName

class DanmuDownloadParsingTest {

    @Test
    fun `episode parser keeps core source url`() {
        val episodes = parseEpisodeCandidates(
            """
            {
              "success": true,
              "bangumi": {
                "episodes": [
                  {
                    "episodeId": 12783,
                    "episodeNumber": "1",
                    "episodeTitle": "【iqiyi】第1集",
                    "url": "https://www.iqiyi.com/v_example.html"
                  }
                ]
              }
            }
            """.trimIndent()
        )

        assertEquals(1, episodes.size)
        assertEquals("https://www.iqiyi.com/v_example.html", episodes.single().sourceUrl)
        assertEquals("iqiyi", episodes.single().source)
    }

    @Test
    fun bothPickersUseUniqueTitleNumbersAndRetainSequenceFallbacks() {
        val raw = """{"episodes":[
            {"id":10,"number":1,"title":"【qq】第1集"},
            {"id":20,"number":2,"title":"【qq】EP03"},
            {"id":30,"number":3,"title":"特别节目"},
            {"id":40,"number":4,"title":"第8集 上"},
            {"id":50,"number":5,"title":"第8集 下"},
            {"id":60,"title":"第1期下"}
        ]}"""
        for (episodes in listOf(parseEpisodeCandidates(raw), parsePushEpisodeCandidates(raw))) {
            assertEquals(listOf(1, 3, 3, 4, 5, 6), episodes.map { it.episodeNumber })
            assertEquals(20L, episodes.first { it.episodeNumber == 3 }.episodeId)
        }
    }

    @Test
    fun `episode parser accepts sourceUrl alias`() {
        val episodes = parseEpisodeCandidates(
            """
            {
              "episodes": [
                {
                  "episodeId": 9,
                  "episodeNumber": 2,
                  "episodeTitle": "第二集",
                  "sourceUrl": "https://example.com/episode/2"
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals("https://example.com/episode/2", episodes.single().sourceUrl)
    }

    @Test
    fun `local episode keeps response title until its resource filename is resolved`() {
        val episodes = parseEpisodeCandidates(
            """{"episodes":[{"id":9,"number":1,"episodeTitle":"第1集","source":"local","filename":"更衣人偶坠入爱河-合并.ass","url":"local:resource-key"}]}"""
        )

        assertEquals("第1集", episodes.single().title)
        assertEquals("local", episodes.single().source)
    }

    @Test
    fun `non-local episode keeps API title when filename is present`() {
        val episodes = parseEpisodeCandidates(
            """{"episodes":[{"id":9,"number":1,"episodeTitle":"正式集名","source":"bilibili","filename":"raw.ass"}]}"""
        )

        assertEquals("正式集名", episodes.single().title)
    }

    @Test
    fun `local episode resolves source filename from local library`() {
        val episode = parseEpisodeCandidates(
            """{"episodes":[{"id":9,"number":1,"episodeTitle":"第1集","source":"local","url":"local:resource-key"}]}"""
        )
        val enriched = preserveLocalEpisodeFilenames(
            episode,
            listOf(LocalDanmuResource("resource-key", title = "更衣人偶坠入爱河", year = 2016,
                type = "tv", season = 1, episode = 1, filename = "更衣人偶坠入爱河-合并.ass"))
        )

        assertEquals("更衣人偶坠入爱河-合并", enriched.single().title)
        assertEquals(
            "更衣人偶坠入爱河-合并.ass",
            renderDownloadFileName(LOCAL_DANMU_ORIGINAL_FILENAME_TEMPLATE, DanmuDownloadFormat.Ass,
                animeTitle = "更衣人偶坠入爱河", episodeTitle = enriched.single().title,
                episodeNo = 1, episodeId = 9, source = "local")
        )
    }

    @Test
    fun `ordinary core bangumi placeholders are unavailable in download and push`() {
        val raw = """{"episodes":[
            {"id":11,"title":"【hongguo】 第1集","url":"hongguo:v1:123:345:60"},
            {"id":22,"title":"【hongguo】 第2集","url":"hongguo:v1:123:__unresolved__:0"},
            {"id":33,"title":"【hongguo】 第3集","url":"hongguo:v1:123:v1_web:60"},
            {"id":44,"title":"【hongguo】 第4集（视频ID待解析）"}]}"""
        for (rows in listOf(parseEpisodeCandidates(raw), parsePushEpisodeCandidates(raw))) {
            assertEquals(listOf(2, 4), rows.filter { it.unavailable }.map { it.episodeNumber })
            assertEquals(listOf(1, 3), missingDownloadedEpisodes(rows, emptyList()).map { it.episodeNumber })
        }
    }

}
