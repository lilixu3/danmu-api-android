package com.example.danmuapiapp.data.service

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RootRuntimeWarmStartTest {
    @get:Rule val temp = TemporaryFolder()
    private val source by lazy { temp.newFolder("source with spaces") }
    private val target by lazy { temp.newFolder("target's files") }
    private val nested = "server/worker's script.js"
    private val paths = listOf("main.js", nested)
    private val sync by lazy {
        RootRuntimeScripts.buildRootProjectIncrementalSyncShell(source.path, target.path, paths)
    }

    private fun shell(script: String, expected: Int = 0): String {
        val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(output, expected, process.waitFor())
        return output
    }

    private fun prepare() {
        source.resolve("main.js").writeText("main")
        source.resolve(nested).apply { checkNotNull(parentFile).mkdirs() }.writeText("v1")
        source.resolve(".app_version").writeText("218")
        shell(sync)
    }

    @Test fun unchangedFilesSkipAllCopiesAndPerFileComparisons() {
        prepare()
        // 只断言执行路径，避免把设备速度写成测试门槛。
        shell("cp() { exit 41; }\ncat() { exit 42; }\ncmp() { exit 43; }\n" + sync)
        assertEquals("v1", target.resolve(nested).readText())
    }

    @Test fun sameVersionRepairsOnlyChangedOrMissingFiles() {
        prepare()
        val main = target.resolve("main.js")
        assertTrue(main.setLastModified(1_600_000_000_000L))
        val before = main.lastModified()
        source.resolve(nested).writeText("v2")
        shell(sync)
        assertEquals("v2", target.resolve(nested).readText())
        assertTrue(target.resolve(nested).delete())
        target.resolve(".app_version").writeText("old")
        shell(sync)
        assertEquals("v2", target.resolve(nested).readText())
        assertEquals("218", target.resolve(".app_version").readText())
        assertEquals(before, main.lastModified())
    }

    @Test fun unavailableChecksumToolAndFailedChecksumWithPartialOutputFallBackToComparison() {
        prepare()
        for (stub in listOf("return 127", "echo partial; return 1", "return 0")) {
            target.resolve("main.js").writeText("stale")
            shell("sha256sum() { $stub; }\n" + sync)
            assertEquals("main", target.resolve("main.js").readText())
        }
    }

    @Test fun invalidSourceOrDirectoryCollisionLeavesExistingRuntimeIntact() {
        prepare()
        source.resolve("main.js").writeText("next")
        assertTrue(source.resolve(nested).delete())
        shell(sync, expected = 2)
        assertEquals("main", target.resolve("main.js").readText())
        source.resolve(nested).writeText("next")
        assertTrue(target.resolve(nested).delete())
        assertTrue(target.resolve(nested).mkdir())
        shell(sync, expected = 2)
        assertEquals("main", target.resolve("main.js").readText())
        assertTrue(target.resolve(nested).listFiles()!!.isEmpty())
    }

    @Test fun identicalSymlinkIsReplacedWithoutChangingItsTarget() {
        prepare()
        val path = target.resolve("main.js").toPath()
        Files.delete(path)
        val original = temp.newFile("unmanaged").apply { writeText("main") }
        Files.createSymbolicLink(path, original.toPath())
        shell(sync)
        assertFalse(Files.isSymbolicLink(path))
        assertEquals("main", Files.readString(path))
        assertEquals("main", original.readText())
    }

    @Test fun permissionsRecoverFromBatchFailureAndLeaveUnmanagedFilesAlone() {
        prepare()
        val env = target.resolve("config/.env").apply { writeText("CUSTOM=1\n") }
        val unrelated = target.resolve("custom.js").apply { writeText("unchanged") }
        fun mode(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))
        val original = mode(unrelated)
        val normalize = RootRuntimeScripts.buildRootProjectPermissionNormalizeShell(
            target.path, false, paths + "absent.js"
        )
        for (prefix in listOf("", "chmod() { [ \"\$#\" -le 2 ] || return 1; command chmod \"\$@\"; }\n")) {
            val managed = (paths + ".app_version").map(target::resolve)
            for (file in managed) Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
            shell(prefix + normalize)
            for (file in managed) assertEquals("rw-r--r--", mode(file))
            assertEquals("rw-r-----", mode(env))
            assertEquals("CUSTOM=1\n", env.readText())
            assertEquals(original, mode(unrelated))
        }
    }

    @Test fun dependencyCheckPreservesCrLfScopedNamesAndInvalidNameDiagnostics() {
        val core = target.resolve("danmu_api_stable").apply { mkdirs() }
        val requirements = core.resolve(NodeProjectManager.CORE_RUNTIME_REQUIREMENTS_FILE)
        val probe = RootRuntimeScripts.buildRootRuntimeDependencyProbeShell(target.path, "stable")
        shell(probe)
        for ((dir, name) in listOf(core to "@group/name-2", target to "Pkg_1.test")) {
            dir.resolve("node_modules/$name").apply { mkdirs() }.resolve("package.json").writeText("{}")
        }
        requirements.writeText("\r\n@group/name-2\r\nPkg_1.test")
        assertEquals("", shell(probe))
        val invalid = listOf("@/pkg", "@scope/", "@scope/pkg/nested", "a/b", "bad name", "a*", "x?y", "@bad", "a+")
        requirements.writeText((invalid + listOf("missing", "@scope/absent")).joinToString("\n"))
        val output = shell(probe, expected = 1).trimEnd().lines()
        assertEquals(List(invalid.size) { "__invalid_dependency_name__" } + listOf("missing", "@scope/absent"), output)
    }
}
