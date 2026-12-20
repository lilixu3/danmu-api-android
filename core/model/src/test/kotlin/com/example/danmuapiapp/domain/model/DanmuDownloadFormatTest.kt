package com.example.danmuapiapp.domain.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmuDownloadFormatTest {

    @Test
    fun `core output formats are all exposed`() {
        assertEquals(
            setOf(
                "json",
                "xml",
                "ass",
                "artplayer.json",
                "baha.json",
                "bili.xml",
                "danuni.json",
                "danuni.binpb",
                "ddplay.json",
                "dplayer.json",
                "vod.json",
                "animeko.json",
                "bili.pb",
                "bili.pb.bstar",
                "danuni.v3.bundle",
                "iqiyi.xml",
                "iqiyi.pb",
                "tencent.json",
                "tencent.pb",
                "youku.json",
                "mgtv.json",
                "sohu.json",
                "leshi.json",
                "xigua.json",
                "xigua.pb",
                "migu.json",
                "renren.json",
                "hongguo.json",
                "maiduidui.json",
                "hanjutv.json",
                "aiyifan.json",
                "tucao.xml",
                "lanerc.json",
                "5dm.json",
                "generic.delimited"
            ),
            DanmuDownloadFormat.entries.map { it.value }.toSet()
        )
    }

    @Test
    fun `v3 protocol aliases retain the persisted format and full extension`() {
        assertEquals(35, DanmuDownloadFormat.entries.size)
        DanmuDownloadFormat.entries.forEach { format ->
            assertEquals(format, DanmuDownloadFormat.fromValueOrNull(format.canonicalValue))
            assertEquals(format, DanmuDownloadFormat.fromFileName("EP01.${format.extension}"))
        }
        assertEquals(DanmuDownloadFormat.DanuniJson, DanmuDownloadFormat.fromFileName("a.danuni.v2.json"))
        assertEquals("danuni.v2.json", DanmuDownloadFormat.matchedExtension("a.DANUNI.V2.JSON"))
    }

    @Test
    fun `file name detection prefers full format suffix`() {
        assertEquals(
            DanmuDownloadFormat.ArtplayerJson,
            DanmuDownloadFormat.fromFileName("episode.artplayer.json")
        )
        assertEquals(
            DanmuDownloadFormat.BiliXml,
            DanmuDownloadFormat.fromFileName("episode.BILI.XML")
        )
        assertEquals(
            DanmuDownloadFormat.DanuniBinPb,
            DanmuDownloadFormat.fromFileName("episode.danuni.binpb")
        )
        assertEquals(DanmuDownloadFormat.Json, DanmuDownloadFormat.fromFileName("episode.json"))
        assertEquals(DanmuDownloadFormat.Ass, DanmuDownloadFormat.fromFileName("episode.ASS"))
    }

    @Test
    fun `unknown persisted values are detectable without changing settings fallback`() {
        assertNull(DanmuDownloadFormat.fromValueOrNull("future.format"))
        assertEquals(DanmuDownloadFormat.Xml, DanmuDownloadFormat.fromValue("future.format"))
    }

    @Test
    fun `multi part extension is preserved by filename template`() {
        val preview = renderFileNameTemplatePreview(
            template = "demo.{ext}",
            format = DanmuDownloadFormat.DplayerJson
        )
        assertTrue(preview.endsWith(".dplayer.json"))
    }

    @Test
    fun `old download records without anime id remain readable`() {
        val record = Json.decodeFromString<DanmuDownloadRecord>(
            """{
                "animeTitle":"测试动画",
                "episodeTitle":"第一集",
                "episodeId":1001,
                "episodeNo":1,
                "source":"bilibili",
                "format":"xml",
                "status":"success"
            }""".trimIndent()
        )

        assertEquals(0L, record.animeId)
    }

    @Test
    fun `anime id is preserved from queue task to download input`() {
        val input = DanmuDownloadTask(animeId = 9001L).toInput()

        assertEquals(9001L, input.animeId)
    }
}
