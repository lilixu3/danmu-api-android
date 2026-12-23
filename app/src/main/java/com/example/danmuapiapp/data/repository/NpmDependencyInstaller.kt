package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.data.service.NodeProjectManager
import com.example.danmuapiapp.data.service.NpmVersionRange
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Package names come from the core and verified package manifests, never a list of bundled names. */
internal object NpmDependencyPolicy {
    private const val NUMBER = "(?:0|[1-9][0-9]{0,5})"
    private const val VERSION = "$NUMBER[.]$NUMBER[.]$NUMBER"
    private val stable = Regex(VERSION)
    private val exact = Regex("=?($VERSION)")
    private val minimum = Regex("[~^]?($VERSION)")
    private val comparator = Regex("(?:[~^]|>=?|<=?|=)?$VERSION|(?:>=|<|~)?$NUMBER(?:[.]$NUMBER)?|$NUMBER(?:[.]$NUMBER)?[.][xX*]")
    private val whitespace = Regex("\\s+")
    private val bundled = NodeProjectManager.bundledRuntimeDependencyManifest()
    // Stable v1.22.4 cores require the v6 line. Keep that compatibility floor
    // installable in a core-local overlay while the shared runtime uses v7.
    private val compatibilityRanges = mapOf("undici" to listOf("^6.29.2"))

    fun checkName(name: String) {
        if (!NodeProjectManager.isValidPackageName(name)) throw IOException("npm 包名无效")
    }

    private fun allowedVersion(name: String, version: String): Boolean {
        val baseline = bundled[name]
        return stable.matches(version) &&
            (baseline == null || NpmVersionRange.isSatisfied(">=$baseline", version) ||
                compatibilityRanges[name].orEmpty().any { NpmVersionRange.isSatisfied(it, version) })
    }

    fun checkVersion(name: String, version: String) {
        checkName(name)
        if (!allowedVersion(name, version)) throw IOException("npm 版本无效或低于内置版本：$name@$version")
    }

    private fun supportedRange(range: String): Boolean =
        range.length in 1..128 && range.split("||").all { branch ->
            branch.trim().split(whitespace).all { comparator.matches(it) }
        }

    // Exact requests are immutable. Keep the deterministic floor for bundled upgrades.
    // New packages with ranges may have no published version at the lower bound.
    fun pinnedVersion(name: String, ranges: Collection<String>): String? {
        checkName(name)
        if (ranges.isEmpty() || !ranges.all(::supportedRange)) {
            throw IOException("不支持的 npm 版本范围：$name")
        }
        val pinned = ranges.firstNotNullOfOrNull { exact.matchEntire(it)?.groupValues?.get(1) }
        if (pinned != null) {
            checkVersion(name, pinned)
            if (ranges.any { !NpmVersionRange.isSatisfied(it, pinned) }) throw IOException("npm 版本冲突：$name")
            return pinned
        }
        if (name !in bundled) return null
        return ranges.mapNotNull { minimum.matchEntire(it)?.groupValues?.get(1) }
            .firstOrNull { v -> allowedVersion(name, v) && ranges.all { NpmVersionRange.isSatisfied(it, v) } }
    }

    fun select(name: String, ranges: Collection<String>, versions: Sequence<String>): String? =
        NpmVersionRange.highest(versions.filter { version ->
            allowedVersion(name, version) && ranges.all { NpmVersionRange.isSatisfied(it, version) }
        })

    fun inspect(directory: File, name: String, version: String): List<Pair<String, String>> {
        val pkg = Json.parseToJsonElement(directory.resolve("package.json").readText()).jsonObject
        fun field(key: String) = (pkg[key] as? JsonPrimitive)?.content
        if (field("name") != name || field("version") != version ||
            listOf("os", "cpu", "libc", "gypfile", "bundledDependencies", "bundleDependencies").any { it in pkg } ||
            listOf("preinstall", "install", "postinstall").any { pkg["scripts"]?.jsonObject?.containsKey(it) == true }
        ) throw IOException("npm 包身份不匹配或包含安装脚本、平台限制：$name")
        val engine = pkg["engines"]?.jsonObject?.get("node")?.jsonPrimitive?.content
        if (engine != null && !NpmVersionRange.isSatisfied(engine, "${RuntimeDependencyPackProtocol.EMBEDDED_NODE_MAJOR}.0.0")) {
            throw IOException("$name 与内置 Node 不兼容")
        }
        val required = mutableListOf<Pair<String, String>>()
        for (field in listOf("dependencies", "peerDependencies")) {
            for ((dep, value) in pkg[field]?.jsonObject.orEmpty()) {
                if (field == "peerDependencies" &&
                    pkg["peerDependenciesMeta"]?.jsonObject?.get(dep)?.jsonObject?.get("optional")?.jsonPrimitive?.content == "true"
                ) continue
                checkName(dep)
                if (value !is JsonPrimitive || !value.isString) throw IOException("npm 子依赖声明无效：$name → $dep")
                required += dep to value.content.trim()
            }
        }
        return required
    }
}

/** Installs a flat overlay in a disposable core. The parent node_modules is read-only. */
internal class NpmDependencyInstaller(private val registry: NpmRegistry) {
    suspend fun install(core: File, shared: File, progress: DependencyProgress) {
        check(!core.resolve("node_modules").exists()) { "npm 安装目录必须为空" }
        val required = NodeProjectManager.runtimeDependenciesForCore(core)
        val selected = linkedMapOf<String, String>()
        val constraints = required.mapValuesTo(linkedMapOf()) { linkedSetOf(it.value) }
        val missing = NodeProjectManager.collectMissingRuntimeDepsForCore(core, shared).toSet()
        val queue = linkedSetOf<String>()
        for ((name, range) in required) {
            if ("$name@$range" in missing) {
                NpmDependencyPolicy.pinnedVersion(name, listOf(range))
                queue.add(name)
            }
        }
        if (queue.isEmpty()) throw IOException("需要完整签名依赖包修复当前核心")
        val budget = NpmPackageArchive.Budget()
        val coroutine = currentCoroutineContext()
        try {
            val modules = File(core, "node_modules")
            while (queue.isNotEmpty()) {
                coroutine.ensureActive()
                val name = queue.first()
                queue.remove(name)
                val ranges = constraints.getValue(name)
                val installed = selected[name] ?: NodeProjectManager.readInstalledPackageVersion(shared, name)
                if (installed != null && ranges.all { NpmVersionRange.isSatisfied(it, installed) }) continue
                if (name in selected) throw IOException("npm 依赖版本冲突：$name")
                if (selected.size >= MAX_PACKAGES) throw IOException("npm 依赖数量超过 $MAX_PACKAGES 个")
                val version = registry.resolve(name, ranges)
                val archive = registry.fetch(name, version, progress)
                val directory = File(modules, name)
                NpmPackageArchive.extract(archive, directory, budget)
                selected[name] = version
                NpmDependencyPolicy.inspect(directory, name, version).forEach { (dep, range) ->
                    val requiredRanges = constraints.getOrPut(dep) { linkedSetOf() }
                    if (requiredRanges.add(range)) {
                        if (constraints.size > 128 || requiredRanges.size > 32) throw IOException("npm 依赖关系过多")
                        queue.add(dep)
                    }
                }
            }
            coroutine.ensureActive()
            core.resolve(RECEIPT).writeText(Json.encodeToString(selected))
            val remaining = NodeProjectManager.collectMissingRuntimeDepsForCore(core, shared)
            if (remaining.isNotEmpty()) throw IOException("npm 补齐后仍缺少：${remaining.joinToString()}")
        } finally {
            registry.trim()
        }
    }

    companion object {
        private const val MAX_PACKAGES = 32
        const val RECEIPT = ".danmuapiapp-runtime-npm.json"
    }
}
