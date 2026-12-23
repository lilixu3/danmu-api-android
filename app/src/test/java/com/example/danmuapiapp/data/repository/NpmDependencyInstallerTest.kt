package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.data.service.NodeProjectManager
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class NpmDependencyInstallerTest {
    private val name = "@dan-uni/dan-any"
    private val progress: DependencyProgress = { _, _, _, _ -> }

    @Test fun pinsExactVersionsAndReusesBundledUpgradePolicy() {
        assertEquals("3.6.6", NpmDependencyPolicy.pinnedVersion(name, listOf("^3.4.2", "^3.6.6")))
        assertEquals("1.0.1", NpmDependencyPolicy.pinnedVersion("unbundled", listOf("=1.0.1")))
        assertEquals("4.0.0", NpmDependencyPolicy.pinnedVersion(name, listOf("^4.0.0")))
        assertEquals("6.29.2", NpmDependencyPolicy.pinnedVersion("undici", listOf("^6.29.2")))
        assertEquals("7.30.5", NpmDependencyPolicy.pinnedVersion("undici", listOf("^7.30.5")))
        assertNull(NpmDependencyPolicy.pinnedVersion("@other/feature", listOf("^7.0.0")))
        for (range in listOf("latest", "file:../../pkg", "npm:other", "https://example.org", "3.4.0",
            "^3.6.6-beta.1", "*", "1.0.0 || latest", "^1.2.3+dev", "workspace:*")) {
            assertThrows(IOException::class.java) { NpmDependencyPolicy.pinnedVersion(name, listOf(range)) }
        }
        assertThrows(IOException::class.java) { NpmDependencyPolicy.pinnedVersion(name, listOf("3.4.2", "3.6.6")) }
    }

    @Test fun resolvesUnbundledRangesFromRegistryAndChecksAllConstraints() {
        val dir = Files.createTempDirectory("index").toFile()
        try {
            var calls = 0
            val registry = NpmRegistry(dir, OkHttpClient()) { url, _, output, accept ->
                calls++
                assertEquals("https://registry.npmjs.org/@new%2fmodule", url)
                assertEquals("application/vnd.npm.install-v1+json", accept)
                output.write("""{"versions":{"2.0.0":{},"1.10.0":{},"1.9.9":{},"1.11.0":{"deprecated":"old"},"1.11.1-alpha":{},"1.12.0/../..":{}}}""".toByteArray())
            }
            runBlocking {
                assertEquals("1.10.0", registry.resolve("@new/module", listOf("^1.0.0", ">=1.9.0 <1.12.0", ">=1 <2")))
                assertEquals("1.9.9", registry.resolve("@new/module", listOf("1.9.x")))
            }
            assertThrows(IOException::class.java) {
                runBlocking { registry.resolve("@new/module", listOf("^1.0.0", "^2.0.0")) }
            }
            assertEquals(3, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun rejectsInvalidNamesBeforeReadingSharedModulesOrCallingRegistry() {
        val dir = Files.createTempDirectory("names").toFile()
        try {
            val registry = NpmRegistry(dir, OkHttpClient()) { _, _, _, _ -> fail("Unexpected request") }
            for (bad in listOf("..", "../foo", "foo/bar", "@../x", "@ok/..", "@ok/a/b", "//host",
                "file:xyz", ".hidden", "node_modules", "x%2fy", "a?b", "x#y", "a".repeat(215))) {
                dir.resolve("package.json").writeText("""{"dependencies":{"$bad":"1.0.0"}}""")
                assertThrows(IOException::class.java) {
                    NodeProjectManager.collectMissingRuntimeDepsForCore(dir, dir.resolve("shared"))
                }
                assertThrows(IOException::class.java) { runBlocking { registry.resolve(bad, listOf("^1.0.0")) } }
                assertThrows(IOException::class.java) { runBlocking { registry.fetch(bad, "1.0.0", progress) } }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun followsNewTransitivePackagesAndRequiredPeersOnly() {
        val dir = Files.createTempDirectory("policy").toFile()
        try {
            val pkg = dir.resolve("package.json")
            pkg.writeText("""{"name":"$name","version":"3.6.5",
                "dependencies":{"new-package":"^1.0.0"},
                "peerDependencies":{"@other/plugin":"~2.0.0","optional":"*"},
                "peerDependenciesMeta":{"optional":{"optional":true}},
                "devDependencies":{"build-tool":"1.0.0"}}""")
            assertEquals(listOf("new-package" to "^1.0.0", "@other/plugin" to "~2.0.0"),
                NpmDependencyPolicy.inspect(dir, name, "3.6.5"))
            for (field in listOf(""""scripts":{"install":"test"}""", """"cpu":["arm"]""",
                """"dependencies":{"../unsafe":"^1.0.0"}""", """"scripts":{"postinstall":"test"}""",
                """"engines":{"node":">=30.0.0"}""")) {
                pkg.writeText("""{"name":"$name","version":"3.6.5",$field}""")
                assertThrows(IOException::class.java) { NpmDependencyPolicy.inspect(dir, name, "3.6.5") }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownPackageSignatureFailurePreservesInstalledModules() {
        val dir = Files.createTempDirectory("unknown").toFile()
        try {
            val core = dir.resolve("core").apply { mkdir() }
            core.resolve("package.json").writeText("""{"dependencies":{"new-package":"1.0.0"}}""")
            val old = core.resolve("node_modules/previous").apply { mkdirs() }
            val registry = NpmRegistry(dir.resolve("cache"), OkHttpClient()) { url, _, out, _ ->
                assertEquals("https://registry.npmjs.org/new-package/1.0.0", url)
                out.write("""{"name":"new-package","version":"1.0.0","dist":{
                  "tarball":"https://registry.npmjs.org/new-package/-/new-package-1.0.0.tgz",
                  "integrity":"sha512-${"A".repeat(86)}==","signatures":[]}}""".toByteArray())
            }
            assertThrows(IOException::class.java) {
                runBlocking {
                    installAndProbeDependencies(core, {
                        NpmDependencyInstaller(registry).install(it, dir.resolve("shared"), progress)
                    }) { fail("Unsigned package reached the probe") }
                }
            }
            assertTrue(old.isDirectory)
            assertFalse(core.resolve(NpmDependencyInstaller.RECEIPT).exists())
        } finally { dir.deleteRecursively() }
    }

    private fun GZIPOutputStream.entry(path: String, content: String = "", type: String = "0") {
        val data = content.toByteArray()
        val header = ByteArray(512)
        fun field(offset: Int, value: String) { value.toByteArray().copyInto(header, offset) }
        field(0, path)
        field(124, data.size.toString(8).padStart(11, '0'))
        field(148, "        ")
        field(156, type)
        field(257, "ustar")
        field(148, header.sumOf { it.toInt() }.toString(8).padStart(6, '0') + "\u0000 ")
        write(header)
        write(data)
        write(ByteArray((512 - data.size % 512) % 512))
    }

    @Test fun skipsEmptyGitkeepWithoutLosingFollowingFilesOrBypassingEntryLimit() {
        val dir = Files.createTempDirectory("gitkeep").toFile()
        try {
            val archive = dir.resolve("undici.tgz")
            GZIPOutputStream(archive.outputStream()).use {
                it.entry("package/lib/llhttp/.gitkeep")
                it.entry("package/lib/llhttp/constants.js", "ok")
                it.entry("package/package.json", "{}")
                it.write(ByteArray(1024))
            }
            val pkg = dir.resolve("pkg")
            val budget = NpmPackageArchive.Budget()
            runBlocking { NpmPackageArchive.extract(archive, pkg, budget) }
            assertFalse(pkg.resolve("lib/llhttp/.gitkeep").exists())
            assertEquals("ok", pkg.resolve("lib/llhttp/constants.js").readText())
            assertEquals("{}", pkg.resolve("package.json").readText())
            assertEquals(3, budget.entries)
            assertEquals(4L, budget.bytes)
            val full = NpmPackageArchive.Budget(entries = 6000)
            assertThrows(IOException::class.java) {
                runBlocking { NpmPackageArchive.extract(archive, dir.resolve("limit"), full) }
            }
            assertEquals(6001, full.entries)
            assertFalse(dir.resolve("limit/lib").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun rejectsTraversalNativeCodeLinksAndRepeatedNames() {
        val dir = Files.createTempDirectory("archives").toFile()
        try {
            val archive = dir.resolve("bad.tgz")
            listOf("package/../evil.js", "package/native.node", "package/a.so", "package/node_modules/x.js",
                "package/link.js", "package/dup.js", "package/lib/.env", "package/.git/config.js",
                "package/lib/../.gitkeep", "package/node_modules/.gitkeep", "package/.private/.gitkeep",
                "other/.gitkeep", "package/.gitkeep/foo.js", "package/link/.gitkeep",
                "package/nonempty/.gitkeep").forEachIndexed { index, path ->
                GZIPOutputStream(archive.outputStream()).use {
                    when (path) {
                        "package/link.js", "package/link/.gitkeep" -> it.entry(path, type = "2")
                        "package/dup.js" -> repeat(2) { _ -> it.entry(path) }
                        "package/nonempty/.gitkeep" -> it.entry(path, "x")
                        else -> it.entry(path)
                    }
                    it.write(ByteArray(1024))
                }
                assertThrows(IOException::class.java) {
                    runBlocking { NpmPackageArchive.extract(archive, dir.resolve("pkg$index"), NpmPackageArchive.Budget()) }
                }
                assertFalse(dir.resolve("evil.js").exists())
            }
        } finally { dir.deleteRecursively() }
    }

    /** Opt-in only. Use a disposable fixture workspace, never an installed App project. */
    @Test fun liveRegistryAndEmbeddedNodeTrial() {
        if (System.getenv("DANMU_LIVE_NPM_TEST") != "1") return
        val fixtures = File(requireNotNull(System.getenv("DANMU_NPM_TEST_DIR")))
        val probe = File(requireNotNull(System.getenv("DANMU_PROBE_SCRIPT"))).readText()
        val client = OkHttpClient()
        val temp = Files.createTempDirectory("live-npm").toFile()
        try {
            val shared = temp.resolve("node_modules")
            fixtures.resolve("sample/node_modules").copyRecursively(shared)
            val candidate = temp.resolve("danmu_api_dev.staging-test")
            val source = fixtures.resolve("pr").listFiles()!!.single()
            source.resolve("danmu_api").copyRecursively(candidate)
            source.resolve("package.json").copyTo(candidate.resolve("package.json"))
            val installer = NpmDependencyInstaller(NpmRegistry(temp.resolve("cache"), client))
            assertEquals(2, NodeProjectManager.collectMissingRuntimeDepsForCore(candidate, shared).size)
            runBlocking {
                installAndProbeDependencies(candidate, { installer.install(it, shared, progress) }) {
                    val trial = ProcessBuilder(
                        "node", "--no-addons", "--permission", "--allow-fs-read=$candidate",
                        "--allow-fs-read=$shared", "--input-type=module", "-e", probe, candidate.path
                    ).redirectErrorStream(true).start()
                    try {
                        assertTrue(trial.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
                        assertEquals(trial.inputStream.bufferedReader().readText(), 0, trial.exitValue())
                    } finally { trial.destroy() }
                }
            }
            assertTrue(NodeProjectManager.collectMissingRuntimeDepsForCore(candidate, shared).isEmpty())
            assertEquals("3.4.2", NodeProjectManager.readInstalledPackageVersion(shared, name))
            assertEquals("3.6.6", NodeProjectManager.readInstalledPackageVersion(candidate.resolve("node_modules"), name))
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            temp.deleteRecursively()
        }
    }

    @Test fun liveNewDirectScopedAndTransitivePackagesWithOfflineRetry() {
        if (System.getenv("DANMU_LIVE_NPM_TEST") != "1") return
        val temp = Files.createTempDirectory("live-new-packages").toFile()
        val client = OkHttpClient()
        try {
            val shared = temp.resolve("node_modules").apply { mkdir() }
            val cache = temp.resolve("cache")
            val online = NpmRegistry(cache, client)
            val offline = NpmRegistry(cache, client) { _, _, _, _ -> fail("Verified cache was not reused") }
            for ((id, registry) in listOf("online" to online, "offline" to offline)) {
                val core = temp.resolve(id).apply { mkdir() }
                core.resolve("package.json").writeText("""{"type":"module","dependencies":{
                    "p-locate":"7.0.0","@sindresorhus/is":"^8.1.0"}}""")
                val packages = listOf("p-locate", "p-limit", "yocto-queue", "@sindresorhus/is")
                assertTrue(packages.none { it in NodeProjectManager.bundledRuntimeDependencyNames() })
                assertEquals(2, NodeProjectManager.collectMissingRuntimeDepsForCore(core, shared).size)
                runBlocking {
                    installAndProbeDependencies(core, { NpmDependencyInstaller(registry).install(it, shared, progress) }) {
                        val script = """import locate from 'p-locate'; import is from '@sindresorhus/is';
                            if (await locate([1, 2, 3], n => is.number(n) && n === 2) !== 2) process.exit(1);"""
                        val trial = ProcessBuilder("node", "--no-addons", "--permission", "--allow-fs-read=$core",
                            "--input-type=module", "-e", script).directory(core).redirectErrorStream(true).start()
                        try {
                            assertTrue(trial.waitFor(15, java.util.concurrent.TimeUnit.SECONDS))
                            assertEquals(trial.inputStream.bufferedReader().readText(), 0, trial.exitValue())
                        } finally { trial.destroy() }
                    }
                }
                assertTrue(NodeProjectManager.collectMissingRuntimeDepsForCore(core, shared).isEmpty())
                for (pkg in packages) assertTrue(core.resolve("node_modules/$pkg/package.json").isFile)
                assertTrue(shared.listFiles()!!.isEmpty())
            }
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            temp.deleteRecursively()
        }
    }

    @Test fun realSignedPairOfflineReuseTamperingAndRollback() {
        val fixtures = System.getenv("DANMU_NPM_TEST_DIR")?.let(::File) ?: return
        val temp = Files.createTempDirectory("npm-repair").toFile()
        try {
            val cache = temp.resolve("cache")
            val shared = fixtures.resolve("sample/node_modules")
            var calls = 0
            var corrupt = false
            val registry = NpmRegistry(cache, OkHttpClient()) { url, limit, output, _ ->
                calls++
                val scope = if (url.contains("@ani-uni")) "ani-uni" else "dan-uni"
                val suffix = if (url.endsWith(".tgz")) "tgz" else "json"
                val bytes = fixtures.resolve("$scope.$suffix").readBytes()
                assertTrue(bytes.size <= limit)
                if (corrupt && suffix == "tgz") bytes[0] = 0
                output.write(bytes)
            }
            val installer = NpmDependencyInstaller(registry)
            fun core(id: String) = temp.resolve(id).apply {
                mkdirs()
                fixtures.resolve("sample/next/package.json").copyTo(resolve("package.json"))
            }
            suspend fun install(candidate: File, probe: suspend () -> Unit = {}) {
                installAndProbeDependencies(candidate, { installer.install(it, shared, progress) }, probe)
            }
            val first = core("pr")
            assertEquals(2, NodeProjectManager.collectMissingRuntimeDepsForCore(first, shared).size)
            runBlocking { install(first) }
            assertEquals(4, calls)
            assertTrue(NodeProjectManager.collectMissingRuntimeDepsForCore(first, shared).isEmpty())
            assertEquals("3.4.2", NodeProjectManager.readInstalledPackageVersion(shared, name))
            val second = core("upgrade")
            runBlocking { install(second) }
            assertEquals(4, calls)
            second.resolve("node_modules/@ani-uni/dan-any/moonbit-dist/lite/dan-any-lite.wasm").delete()
            assertEquals(listOf("@ani-uni/dan-any@^3.6.6"), NodeProjectManager.collectMissingRuntimeDepsForCore(second, shared))
            val retry = core("retry")
            val original = retry.resolve("node_modules/old")
            original.mkdirs()
            assertThrows(IOException::class.java) {
                runBlocking { install(retry) {
                    assertFalse(original.exists())
                    assertTrue(retry.resolve(NpmDependencyInstaller.RECEIPT).isFile)
                    throw IOException("trial failed")
                } }
            }
            assertTrue(original.isDirectory)
            assertFalse(retry.resolve(NpmDependencyInstaller.RECEIPT).exists())
            runBlocking { install(retry) }
            assertEquals(4, calls)
            assertTrue(NodeProjectManager.collectMissingRuntimeDepsForCore(retry, shared).isEmpty())
            cache.listFiles()!!.filter { it.extension == "tgz" }.forEach { it.writeText("corrupt") }
            corrupt = true
            val broken = core("failed")
            val previous = broken.resolve("node_modules/previous")
            previous.mkdirs()
            assertThrows(IOException::class.java) { runBlocking { install(broken) } }
            assertTrue(previous.isDirectory)
            assertFalse(broken.resolve(NpmDependencyInstaller.RECEIPT).exists())
            assertFalse(broken.listFiles()!!.any { it.name.startsWith(".dependencies-staging-") })
            assertFalse(cache.listFiles()!!.any { it.extension == "part" })
            assertTrue(NodeProjectManager.collectMissingRuntimeDepsForCore(first, shared).isEmpty())
        } finally { temp.deleteRecursively() }
    }
}
