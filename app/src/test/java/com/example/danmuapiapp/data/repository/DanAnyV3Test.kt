package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DanAnyV3Test {
    @Test fun liteAndFullDownloadScanningAndPreviewAcceptBothEnvelopes() {
        val cases = listOf(
            DanmuDownloadFormat.HongguoJson to
                """{"data":{"data_list":[{"comment":{"common":{"content":{"text":"甲\b🙂"}},"expand":{"offset_time":1250}}}]}}""",
            DanmuDownloadFormat.HongguoJson to
                """{"data":{"items":[{"content":"甲\b🙂","offset_time_ms":"1250"}]}}""",
            DanmuDownloadFormat.LanercJson to
                """{"old_barrages":[{"second":1.25,"content":"甲\b🙂"}],"new_barrages":[]}""",
            DanmuDownloadFormat.LanercJson to
                """{"new_barrages":[{"second":1.25,"content":"甲\b🙂"}]}"""
        )
        for ((format, json) in cases) {
            val bytes = json.toByteArray()
            val result = DanmuPayloadInspector.inspect(bytes, format)
            assertTrue(result.error, result.valid)
            assertEquals(1, result.count)
            assertTrue(DownloadDirectoryScanner.isPlausiblePrefix(bytes, format))
            val preview = DanmuFilePreviewParser.parse(bytes.inputStream(), format, "test", "", bytes.size.toLong(), 1)
            assertEquals(1, preview.count)
            assertEquals("甲\b🙂", preview.items.single().text)
            assertEquals(1.25, preview.items.single().timeSeconds)
        }
    }

    @Test fun lanercCountsBothArraysEvenWhenThePreviewIsLimited() {
        val bytes = """{"old_barrages":[{"content":"old"}],"new_barrages":[{"content":"new"}]}""".toByteArray()
        val format = DanmuDownloadFormat.LanercJson
        val preview = DanmuFilePreviewParser.parse(bytes.inputStream(), format, "test", "", bytes.size.toLong(), 1)
        assertEquals(2, DanmuPayloadInspector.inspect(bytes, format).count)
        assertEquals(2, preview.count)
        assertEquals("old", preview.items.single().text)
        assertTrue(preview.truncated)
    }

    @Test fun v3RejectsFallbackJsonAndAcceptsPlatformPayloads() {
        val fallback = """{"comments":[{"p":"1,1,1","m":"x"}]}""".toByteArray()
        DanmuDownloadFormat.entries.filter { it.requiresV3 }.forEach { format ->
            assertFalse(format.value, DanmuPayloadInspector.inspect(fallback, format, "application/json").valid)
            assertTrue(format.extension, LocalDanmuDirectoryListing.supports("test." + format.extension))
        }
        val samples = mapOf(
            DanmuDownloadFormat.MaiduiduiJson to """{"data":[{"barrageList":[{"times":1,"content":"a"},{"times":2,"content":"b"}]}]}""",
            DanmuDownloadFormat.IqiyiXml to "<danmu><bulletInfo><content>a</content><showTime>1</showTime></bulletInfo></danmu>",
            DanmuDownloadFormat.TencentJson to """{"barrage_list":[{"content":"a","time_offset":"1000"}]}""",
            DanmuDownloadFormat.AnimekoJson to """{"danmakuList":[{"danmakuInfo":{"playTime":1000,"text":"a"}}]}""",
            DanmuDownloadFormat.Delimited to "1,a,b\n"
        )
        samples.forEach { (format, value) ->
            val bytes = value.toByteArray()
            val expected = if (format == DanmuDownloadFormat.MaiduiduiJson) 2 else 1
            val result = DanmuPayloadInspector.inspect(bytes, format)
            assertTrue(result.error, result.valid)
            assertEquals(expected, result.count)
            assertTrue(DownloadDirectoryScanner.isPlausiblePrefix(bytes, format))
            val preview = DanmuFilePreviewParser.parse(bytes.inputStream(), format, "test", "", bytes.size.toLong(), 1)
            assertEquals(expected, preview.count)
            assertEquals(if (format == DanmuDownloadFormat.Delimited) "a,b" else "a", preview.items.single().text)
            assertEquals(1.0, preview.items.single().timeSeconds)
        }
    }

    @Test fun signedPackUsesOnlyTheReviewedNestedLegacyVersion() {
        val root = "@dan-uni/dan-any"
        val ext = "@dan-uni/dan-any-ext-ass"
        val manifest = RuntimePackManifest(packages = listOf(
            RuntimePackPackage(name = root, version = "3.4.1", path = "node_modules/$root"),
            RuntimePackPackage(name = ext, version = "2.2.3", path = "node_modules/$ext"),
            RuntimePackPackage(name = root, version = "2.3.9", path = "node_modules/$ext/node_modules/$root")
        ))
        val legacy = mapOf(root to "^2.3.9", ext to "2.2.3")
        assertTrue(RuntimeDependencyPackManager.uncoveredDependencies(manifest, legacy).isEmpty())
        val preAss = legacy - ext
        fun withVersion(version: String) = manifest.copy(packages = manifest.packages.map {
            if (it.path == "node_modules/$root") it.copy(version = version) else it
        })
        for (pack in listOf(manifest, withVersion("3.4.2"))) {
            assertTrue(RuntimeDependencyPackManager.uncoveredDependencies(pack, preAss).isEmpty())
        }
        assertEquals(listOf("$root@^2.3.9"),
            RuntimeDependencyPackManager.uncoveredDependencies(withVersion("3.5.0"), preAss))
        assertTrue(RuntimeDependencyPackManager.uncoveredDependencies(
            withVersion("3.5.1").copy(danAnyLegacyBridge = true), preAss).isEmpty())
        assertEquals(listOf("$root@^2.3.9"), RuntimeDependencyPackManager.uncoveredDependencies(
            manifest.copy(packages = manifest.packages.take(2)), legacy))
    }

    @Test fun verifyRealCoreExportsWhenProvided() {
        val folder = System.getenv("DAN_ANY_TEST_SAMPLES")?.let(::File) ?: return
        DanmuDownloadFormat.entries.forEach { format ->
            val bytes = File(folder, format.canonicalValue).readBytes()
            val result = DanmuPayloadInspector.inspect(bytes, format, format.mimeType)
            assertTrue("${format.value} ${result.error}", result.valid)
            assertNull(format.value, result.warning)
            assertTrue(format.value, DownloadDirectoryScanner.isPlausiblePrefix(bytes, format))
            if (format.supportsPreview) {
                val preview = DanmuFilePreviewParser.parse(bytes.inputStream(), format, "test", "", bytes.size.toLong(), 1)
                assertNull(format.value, preview.parseError)
                assertEquals(format.value, 1, preview.count)
                assertTrue(format.value, preview.items.single().text.contains("测试示例"))
            }
        }
    }
}
