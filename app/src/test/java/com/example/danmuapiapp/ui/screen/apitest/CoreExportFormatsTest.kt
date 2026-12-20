package com.example.danmuapiapp.ui.screen.apitest

import com.example.danmuapiapp.data.parser.EnvVarConfigLoader
import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.DanmuDownloadSettings
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CoreExportFormatsTest {
    private fun verifyMenus(formats: List<DanmuDownloadFormat>, count: Int) {
        assertEquals(count, formats.size)
        val groups = ApiTestExportCatalog.groupsFor(formats)
        assertEquals(formats.toSet(), groups.values.flatten().map { it.format }.toSet())
        assertEquals(count == 35, DanmuExportGroup.Platform in groups)
        val selectors = ApiTestCatalog.endpointsFor(formats).flatMap { it.params }.filter { it.name == "format" }
        assertEquals(3, selectors.size)
        selectors.forEach { assertEquals(formats.map { it.value }, it.options) }
    }

    @Test fun switchingCoreReevaluatesFormatsWithoutReplacingTheSavedPreference() {
        val dir = Files.createTempDirectory("core-formats").toFile()
        try {
            val settings = DanmuDownloadSettings(defaultFormat = "tencent.pb")
            val env = dir.resolve("configs/envs.js").also { it.parentFile!!.mkdirs() }
            val code = dir.resolve("utils/dan-any.js").also { it.parentFile!!.mkdirs() }
            fun catalog(options: String) = env.writeText(
                "const envVarConfig = {'DANMU_OUTPUT_FORMAT': {type:'select', options:[$options]}};"
            )
            catalog("'json', 'xml', 'ass', ...danAnyFormats")
            dir.resolve("package.json").writeText("""{"dependencies":{"@dan-uni/dan-any":"2.3.9"}}""")
            repeat(2) {
                code.writeText("import { adapterCatalog } from '@dan-uni/dan-any/adapters/catalog';")
                val all = EnvVarConfigLoader.exportFormats(dir)
                verifyMenus(all, 35)
                assertEquals(DanmuDownloadFormat.TencentPb, settings.formatFor(all))
                code.writeText("import { UniDB } from '@dan-uni/dan-any/core/main/pure';")
                val old = EnvVarConfigLoader.exportFormats(dir)
                verifyMenus(old, 11)
                assertFalse(old.any { it.requiresV3 })
                assertEquals(DanmuDownloadFormat.Xml, settings.formatFor(old))
            }
            catalog("'json', 'xml', ...danAnyFormats")
            val preAss = EnvVarConfigLoader.exportFormats(dir)
            verifyMenus(preAss, 10)
            assertFalse(DanmuDownloadFormat.Ass in preAss)
            catalog("'json', 'xml'")
            verifyMenus(EnvVarConfigLoader.exportFormats(dir), 2)
            assertEquals("tencent.pb", settings.defaultFormat)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun verifyInstalledCoreSamplesWhenProvided() {
        val base = System.getenv("DANMU_TEST_CORES")?.let(::File) ?: return
        for ((name, count) in mapOf("v1215" to 10, "v1220" to 10, "v1221" to 10, "v1222" to 11,
            "dev" to 11, "main" to 11, "merged" to 35)) {
            val dir = base.resolve(name)
            assertTrue(dir.resolve("danmu_api/configs/envs.js").isFile)
            val formats = EnvVarConfigLoader.exportFormats(dir)
            assertEquals(name, count, formats.size)
            verifyMenus(formats, count)
        }
    }
}
