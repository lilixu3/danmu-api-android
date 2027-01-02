package com.example.danmuapiapp.data.service

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.danmuapiapp.data.util.DotEnvCodec
import com.example.danmuapiapp.data.util.RuntimeTokenNormalizer
import com.example.danmuapiapp.data.util.safeGetInt
import com.example.danmuapiapp.data.util.safeGetString
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.domain.model.RuntimeListenMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 统一管理 Node 运行目录与核心目录结构。
 */
object NodeProjectManager {

    private const val TAG = "NodeProjectManager"
    private const val APP_VERSION_FILE = ".app_version"
    private const val LEGACY_NODE_HANDLER_PATCH_MARK = "DanmuApiApp env path compatibility"
    private const val BUNDLED_PACKAGE_LOCK_ASSET = "nodejs-project/package-lock.json"
    private const val BUNDLED_PACKAGE_JSON_ASSET = "nodejs-project/package.json"
    private const val BUNDLED_RUNTIME_LAYOUT_ASSET = "nodejs-project/runtime_asset_layout.txt"
    private const val OPTIONAL_REDIS_ENV_KEY = "LOCAL_REDIS_URL"
    private const val OPTIONAL_REDIS_ASSET_BASE = "nodejs-optional/redis/node_modules"
    const val CORE_RUNTIME_REQUIREMENTS_FILE = ".danmuapiapp-required-dependencies"
    internal const val DAN_ANY = "@dan-uni/dan-any"
    internal const val LEGACY_DAN_ANY = "@dan-uni/dan-any-ext-ass/node_modules/@dan-uni/dan-any"
    private const val DAN_ANY_VERSION = "3.6.8"
    private const val NATIVE_DOWNGRADE = "dist/exports/lite/plugins/native-downgrade/index.js"
    internal const val LEGACY_VERSION = "2.3.9"

    // Only releases with verified compatibility exports can satisfy old v2 cores.
    internal fun hasDanAnyBridge(version: String?): Boolean =
        version in setOf("3.4.1", "3.4.2", "3.5.1", "3.6.5", "3.6.6", "3.6.8")

    private val runtimeBundledDependencyVersions = linkedMapOf(
        "https-proxy-agent" to "7.0.6",
        "agent-base" to "7.1.4",
        "debug" to "4.4.3",
        "ms" to "2.1.3",
        "data-uri-to-buffer" to "4.0.1",
        "fetch-blob" to "3.2.0",
        "formdata-polyfill" to "4.0.10",
        "node-domexception" to "1.0.0",
        "node-fetch" to "3.3.2",
        "undici" to "7.30.5",
        "pako" to "2.1.0",
        "brotli" to "1.3.3",
        "base64-js" to "1.5.1",
        DAN_ANY to DAN_ANY_VERSION,
        "@ani-uni/dan-any" to DAN_ANY_VERSION,
        "@bufbuild/protobuf" to "2.17.0",
        "@dan-uni/dan-any-ext-ass" to "2.2.3",
        "@bokuweb/zstd-wasm" to "0.0.27",
        "base16384" to "1.0.0",
        "opencc-js" to "1.4.1"
    )
    private val runtimeDependencySentinelFiles = mapOf(
        "https-proxy-agent" to listOf("dist/index.js"),
        "agent-base" to listOf("dist/index.js"),
        "debug" to listOf("src/index.js"),
        "ms" to listOf("index.js"),
        "data-uri-to-buffer" to listOf("dist/index.js"),
        "fetch-blob" to listOf("index.js"),
        "formdata-polyfill" to listOf("esm.min.js"),
        "node-domexception" to listOf("index.js"),
        "node-fetch" to listOf("src/index.js"),
        "undici" to listOf("index.js", "lib/dispatcher/agent.js", "lib/core/connect.js"),
        "pako" to listOf("index.js"),
        "brotli" to listOf("decompress.js", "dec/dictionary-data.js"),
        "base64-js" to listOf("index.js"),
        DAN_ANY to listOf(
            "dist/index.js", "dist/exports/adapters/catalog/index.js",
            "dist/exports/adapters/generic/ass/index.js"
        ),
        "@ani-uni/dan-any" to listOf(
            "dist/index.js", "moonbit-dist/full/dan-any-full.wasm",
            "moonbit-dist/full/dan-any-full.gc.wasm"
        ),
        "@bufbuild/protobuf" to listOf("dist/esm/index.js"),
        "@dan-uni/dan-any-ext-ass" to listOf("dist/index.js"),
        "@bokuweb/zstd-wasm" to listOf("dist/common/index.node.js", "dist/common/zstd.wasm"),
        "base16384" to listOf("lib/index.js"),
        "opencc-js" to listOf(
            "dist/esm-lib/core.js",
            "dist/esm-lib/dict/STCharacters.js",
            "dist/esm-lib/to/cn.js"
        )
    )
    private val coreDependenciesManagedOutsideBaseRuntime = setOf(
        // Android 入口不使用 Node server 的文件监听与 dotenv 加载链路。
        "chokidar",
        "dotenv",
        // 仅用于构建 ForwardWidget，不属于手机端运行时。
        "esbuild",
        // 按 LOCAL_REDIS_URL 条件从 nodejs-optional 单独补齐。
        "redis"
    )
    private val androidRuntimeExcludedDependencies = setOf(
        // 与 app/build.gradle.kts 的 androidRuntimeExcludedNodeModules 保持一致。
        "@electric-sql/pglite",
        "@electric-sql/pglite-tools",
        "drizzle-orm",
        "web-streams-polyfill"
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun bundledRuntimeDependencyNames(): List<String> = runtimeBundledDependencyVersions.keys.toList()

    internal fun bundledRuntimeDependencyManifest(): Map<String, String> =
        runtimeBundledDependencyVersions.toMap()

    internal fun bundledRuntimeDependencySentinels(): Map<String, List<String>> =
        runtimeDependencySentinelFiles.toMap()

    internal fun bundledRuntimeDependencyExclusions(): Set<String> =
        androidRuntimeExcludedDependencies.toSet()

    private val legacyBridgeFiles = listOf(
        "$DAN_ANY/compat/adapters.mjs", "$DAN_ANY/compat/pure.mjs",
        "$LEGACY_DAN_ANY/dist/adapters.mjs", "$LEGACY_DAN_ANY/dist/core/main/pure.mjs"
    )

    internal fun requiredRuntimeDependencyFiles(): List<String> = listOf(
        "data-uri-to-buffer/dist/index.js",
        "brotli/package.json",
        "brotli/decompress.js",
        "brotli/dec/dictionary-data.js",
        "@dan-uni/dan-any-ext-ass/dist/index.js",
        "@bokuweb/zstd-wasm/dist/common/index.node.js",
        "@bokuweb/zstd-wasm/dist/common/zstd.wasm",
        "base16384/lib/index.js",
        "$DAN_ANY/$NATIVE_DOWNGRADE",
        "$LEGACY_DAN_ANY/package.json"
    ) + legacyBridgeFiles + listOf(DAN_ANY, "@ani-uni/dan-any", "@bufbuild/protobuf", "undici").flatMap { name ->
        runtimeDependencySentinelFiles.getValue(name).map { "$name/$it" }
    }

    internal fun hasRequiredRuntimeDependencyFiles(targetNodeModulesDir: File): Boolean {
        if (!targetNodeModulesDir.exists() || !targetNodeModulesDir.isDirectory) return false
        return requiredRuntimeDependencyFiles().all { relativePath ->
            File(targetNodeModulesDir, relativePath).isFile
        }
    }

    private fun listAssetNodeModulePackageNames(
        context: Context,
        assetBasePath: String
    ): List<String> {
        val assetManager = context.assets
        val topLevel = runCatching { assetManager.list(assetBasePath) }
            .getOrNull()
            .orEmpty()
        return buildList {
            topLevel.sorted().forEach { name ->
                if (name.isBlank() || name.startsWith('.')) return@forEach
                val packagePath = "$assetBasePath/$name/package.json"
                if (assetSha256(context, packagePath) != null) {
                    add(name)
                    return@forEach
                }
                if (!name.startsWith('@')) return@forEach
                val scoped = runCatching { assetManager.list("$assetBasePath/$name") }
                    .getOrNull()
                    .orEmpty()
                scoped.sorted().forEach { child ->
                    if (child.isBlank() || child.startsWith('.')) return@forEach
                    val scopedName = "$name/$child"
                    val scopedPackagePath = "$assetBasePath/$scopedName/package.json"
                    if (assetSha256(context, scopedPackagePath) != null) {
                        add(scopedName)
                    }
                }
            }
        }
    }

    private fun copyAssetNodeModulePackage(
        context: Context,
        assetBasePath: String,
        targetNodeModulesDir: File,
        packageName: String
    ) {
        val packageDir = File(targetNodeModulesDir, packageName)
        runCatching { packageDir.deleteRecursively() }
        packageDir.parentFile?.mkdirs()
        copyAssetFolder(
            context = context,
            assetPath = "$assetBasePath/$packageName",
            targetDir = packageDir
        )
    }
    private val coreDirNameRegex = Regex("^danmu[-_]api$", RegexOption.IGNORE_CASE)
    private val projectDirLocks = ConcurrentHashMap<String, Any>()
    private val coreLayoutLocks = ConcurrentHashMap<String, Any>()

    @Deprecated("必须显式选择运行模式或 normalProjectDir", level = DeprecationLevel.ERROR)
    fun projectDir(context: Context): File = normalProjectDir(context)

    fun normalProjectDir(context: Context): File = RuntimePaths.normalProjectDir(context)

    fun projectDir(context: Context, mode: RunMode): File = RuntimePaths.projectDir(context, mode)

    fun coreDir(context: Context, variantKey: String): File {
        return File(normalProjectDir(context), "danmu_api_$variantKey")
    }

    fun hasSelectedCoreInstalled(context: Context, targetProjectDir: File = normalProjectDir(context)): Boolean {
        val prefs = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val variantKey = prefs.getString("variant", "stable").orEmpty().ifBlank { "stable" }
        val coreDir = File(targetProjectDir, "danmu_api_$variantKey")
        return hasValidCore(coreDir)
    }

    fun ensureProjectExtracted(context: Context, targetDir: File = normalProjectDir(context)): File {
        val lock = lockForDir(projectDirLocks, targetDir)
        synchronized(lock) {
            val versionFile = File(targetDir, APP_VERSION_FILE)
            val entryFile = File(targetDir, "main.js")
            val currentVersion = currentAppVersion(context)
            val existingVersion = if (versionFile.exists()) versionFile.readText().trim() else ""
            val projectAlreadyExists = targetDir.exists() && entryFile.exists()
            val preserveBundledNodeModules =
                projectAlreadyExists && shouldPreserveBundledNodeModules(context, targetDir)

            val nodeModulesDir = File(targetDir, "node_modules")
            if (
                targetDir.exists() &&
                existingVersion == currentVersion &&
                entryFile.exists() &&
                preserveBundledNodeModules &&
                hasRequiredRuntimeDependencyFiles(nodeModulesDir) &&
                hasCurrentOutboundHostAssets(context, targetDir)
            ) {
                RuntimeEnvDefaults.ensure(context, targetDir)
                ensureRuntimeDirs(targetDir)
                ensureOptionalRuntimeDependencies(context, targetDir)
                migrateAllCoreLayouts(targetDir)
                return targetDir
            }

            targetDir.mkdirs()
            if (projectAlreadyExists && !preserveBundledNodeModules) {
                runCatching { File(targetDir, "node_modules").deleteRecursively() }
            }
            copyAssetFolder(
                context = context,
                assetPath = "nodejs-project",
                targetDir = targetDir,
                preserveExistingRuntimeEnv = projectAlreadyExists,
                preserveExistingNodeModules = preserveBundledNodeModules
            )
            RuntimeEnvDefaults.ensure(context, targetDir)
            versionFile.writeText(currentVersion)
            if (!entryFile.exists()) {
                throw IllegalStateException("工作目录不可用，缺少 main.js：${targetDir.absolutePath}")
            }
            migrateAllCoreLayouts(targetDir)
            ensureRuntimeDirs(targetDir)
            ensureOptionalRuntimeDependencies(context, targetDir)
            return targetDir
        }
    }

    fun hasProjectEntry(targetProjectDir: File): Boolean {
        return targetProjectDir.exists() &&
            targetProjectDir.isDirectory &&
            File(targetProjectDir, "main.js").exists()
    }

    fun syncRuntimeEnvIfProjectReady(
        context: Context,
        targetProjectDir: File = normalProjectDir(context),
        preferredVariantKey: String? = null
    ): Boolean {
        if (!hasProjectEntry(targetProjectDir)) return false
        ensureRuntimeDirs(targetProjectDir)
        writeRuntimeEnv(
            context = context,
            targetProjectDir = targetProjectDir,
            preferredVariantKey = preferredVariantKey
        )
        return true
    }

    fun writeRuntimeEnv(
        context: Context,
        targetProjectDir: File = normalProjectDir(context),
        preferredVariantKey: String? = null,
        shizuku: Boolean = false
    ) {
        val prefs = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val envFile = File(targetProjectDir, "config/.env")
        RuntimeEnvDefaults.ensure(context, targetProjectDir)
        envFile.parentFile?.mkdirs()

        val lines = if (envFile.exists()) {
            runCatching { envFile.readLines(Charsets.UTF_8).toMutableList() }.getOrDefault(mutableListOf())
        } else {
            mutableListOf()
        }

        val existingEnv = DotEnvCodec.parse(lines.joinToString("\n"))

        fun normalizeVariantOrNull(raw: String?): String? {
            val value = raw?.trim()?.lowercase().orEmpty()
            return when (value) {
                "stable" -> "stable"
                "dev", "develop", "development" -> "dev"
                "custom" -> "custom"
                else -> null
            }
        }

        val variantFromPreferred = normalizeVariantOrNull(preferredVariantKey)
        val variantFromPrefs = normalizeVariantOrNull(
            if (prefs.contains("variant")) prefs.safeGetString("variant") else null
        )
        val variantFromLegacy = normalizeVariantOrNull(
            context.getSharedPreferences("danmu_api_variant", Context.MODE_PRIVATE)
                .safeGetString("variant")
        )
        val variantFromEnv = normalizeVariantOrNull(existingEnv["DANMU_API_VARIANT"])

        val variantValue =
            variantFromPreferred ?: variantFromPrefs ?: variantFromLegacy ?: variantFromEnv ?: "stable"

        val portFromEnv = existingEnv["DANMU_API_PORT"]?.toIntOrNull()?.takeIf { it in 1..65535 }
        val portValue = if (prefs.contains("port")) {
            prefs.safeGetInt("port", portFromEnv ?: 9321).coerceIn(1, 65535)
        } else {
            portFromEnv ?: 9321
        }
        // 独立服务在私有目录运行快照，核心更新后通过重启加载。
        val runtimeProfile = if (shizuku) null else NormalModeRuntimeProfiles.current(context)

        val updates = linkedMapOf<String, String>()
        updates["DANMU_API_VARIANT"] = variantValue
        updates["DANMU_API_PORT"] = portValue.toString()
        val listenModeFromPrefs = RuntimeListenMode.fromKey(
            if (prefs.contains(RuntimeListenMode.PREFERENCE_KEY)) {
                prefs.safeGetString(RuntimeListenMode.PREFERENCE_KEY)
            } else {
                null
            }
        )
        val listenHostValue = listenModeFromPrefs?.bindHost
            ?: existingEnv[RuntimeListenMode.ENV_KEY]?.trim()?.takeIf { it.isNotEmpty() }
            ?: RuntimeListenMode.Ipv4Only.bindHost
        updates[RuntimeListenMode.ENV_KEY] = listenHostValue
        val removeKeys = linkedSetOf<String>()
        val rawTokenFromPrefs = prefs.safeGetString("token")
        val tokenFromPrefs = RuntimeTokenNormalizer.normalizeInput(rawTokenFromPrefs)
        if (prefs.contains("token")) {
            if (tokenFromPrefs.isNotBlank()) {
                updates["TOKEN"] = tokenFromPrefs
            } else {
                // 用户显式清空 token，或误写 null/undefined 占位值时移除，避免生成 /null。
                removeKeys += "TOKEN"
            }
        } else {
            val rawTokenFromEnv = existingEnv["TOKEN"]
            val tokenFromEnv = RuntimeTokenNormalizer.normalizeInput(rawTokenFromEnv)
            if (tokenFromEnv.isNotBlank()) {
                updates["TOKEN"] = tokenFromEnv
            } else if (rawTokenFromEnv != null) {
                removeKeys += "TOKEN"
            }
        }
        updates["LOG_LEVEL"] = prefs.safeGetString("log_level", "info").ifBlank { "info" }
        updates["DANMU_API_WORKER"] = if (runtimeProfile?.workerEnabled != false) "1" else "0"
        updates["DANMU_API_HOT_RELOAD"] = if (runtimeProfile?.hotReloadEnabled == true) "1" else "0"
        updates.putAll(buildRuntimeEnvLogDefaults(existingEnv))

        val touched = linkedSetOf<String>()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i].trim()
            if (raw.isEmpty() || raw.startsWith("#")) {
                i++
                continue
            }
            val eq = raw.indexOf('=')
            if (eq <= 0) {
                i++
                continue
            }
            val key = raw.substring(0, eq).trim()
            if (key in removeKeys) {
                lines.removeAt(i)
                continue
            }
            val newValue = updates[key]
            if (newValue == null) {
                i++
                continue
            }
            lines[i] = "$key=${DotEnvCodec.formatValue(newValue)}"
            touched += key
            i++
        }

        val missing = updates.filterKeys { it !in touched }
        if (missing.isNotEmpty()) {
            if (lines.isNotEmpty() && lines.last().isNotBlank()) {
                lines += ""
            }
            lines += "# App 运行时关键配置"
            missing.forEach { (key, value) ->
                lines += "$key=${DotEnvCodec.formatValue(value)}"
            }
        }

        // 先写临时文件再原子替换，避免写入中途被杀产生半个 .env，
        // 也缩小与主进程并发读改写的丢失更新窗口。
        val finalContent = lines.joinToString("\n").trimEnd() + "\n"
        val tempFile = File(envFile.parentFile, ".env.tmp-${android.os.Process.myPid()}")
        runCatching {
            tempFile.writeText(finalContent, Charsets.UTF_8)
            if (!tempFile.renameTo(envFile)) {
                // renameTo 在目标已存在时部分文件系统会失败，退化为先删后改。
                envFile.delete()
                if (!tempFile.renameTo(envFile)) {
                    error("rename failed")
                }
            }
        }.onFailure {
            runCatching { tempFile.delete() }
            // 兜底直接写回，保证功能不因原子替换失败而中断。
            envFile.writeText(finalContent, Charsets.UTF_8)
        }
        ensureOptionalRuntimeDependencies(context, targetProjectDir)
        cleanupLegacyLogFiles(targetProjectDir)
    }

    fun migrateAllCoreLayouts(projectDir: File) {
        listOf("stable", "dev", "custom").forEach { key ->
            normalizeCoreLayout(File(projectDir, "danmu_api_$key"))
        }
    }

    internal fun buildRuntimeEnvLogDefaults(existingEnv: Map<String, String>): Map<String, String> {
        val defaults = linkedMapOf<String, String>()
        if (!existingEnv.containsKey("DANMU_API_LOG_TO_FILE")) {
            defaults["DANMU_API_LOG_TO_FILE"] = "0"
        }
        if (!existingEnv.containsKey("DANMU_API_LOG_MAX_BYTES")) {
            defaults["DANMU_API_LOG_MAX_BYTES"] = "1048576"
        }
        if (!existingEnv.containsKey("APP_LOG_TO_FILE")) {
            defaults["APP_LOG_TO_FILE"] = "0"
        }
        if (!existingEnv.containsKey("APP_LOG_MAX_BYTES")) {
            defaults["APP_LOG_MAX_BYTES"] = "1048576"
        }
        return defaults
    }

    /**
     * 兼容不同仓库目录名：danmu_api / danmu-api。
     */
    fun normalizeCoreLayout(coreDir: File): Boolean {
        val lock = lockForDir(coreLayoutLocks, coreDir)
        synchronized(lock) {
            if (!coreDir.exists() || !coreDir.isDirectory) return false

            if (File(coreDir, "worker.js").exists()) {
                ensureCorePackageJson(coreDir)
                cleanupLegacyNodeHandlerPatch(coreDir)
                return true
            }

            val nested = coreDir.listFiles()?.firstOrNull { child ->
                child.isDirectory && coreDirNameRegex.matches(child.name) && File(child, "worker.js").exists()
            } ?: return false

            return runCatching {
                nested.listFiles()?.forEach { child ->
                    val target = File(coreDir, child.name)
                    if (target.exists()) {
                        target.deleteRecursively()
                    }
                    if (!child.renameTo(target)) {
                        if (child.isDirectory) {
                            child.copyRecursively(target, overwrite = true)
                            child.deleteRecursively()
                        } else {
                            child.copyTo(target, overwrite = true)
                            child.delete()
                        }
                    }
                }
                nested.deleteRecursively()
                ensureCorePackageJson(coreDir)
                cleanupLegacyNodeHandlerPatch(coreDir)
                true
            }.getOrElse {
                Log.w(TAG, "normalizeCoreLayout failed: ${coreDir.absolutePath}", it)
                false
            }
        }
    }

    fun hasValidCore(coreDir: File): Boolean {
        if (!coreDir.exists() || !coreDir.isDirectory) return false
        if (hasRequiredCoreFiles(coreDir)) return true
        return normalizeCoreLayout(coreDir) && hasRequiredCoreFiles(coreDir)
    }

    fun readCoreVersion(coreDir: File): String? {
        val globalsCandidates = listOf(
            File(coreDir, "configs/globals.js"),
            File(coreDir, "config/globals.js"),
            File(coreDir, "globals.js")
        )

        for (globals in globalsCandidates) {
            if (!globals.exists()) continue
            val text = runCatching { globals.readText() }.getOrNull().orEmpty()
            val version = CoreVersionParser.extractSourceVersion(text)
            if (!version.isNullOrBlank()) return version.removePrefix("v")
        }

        val pkgVersion = readVersionFromPackageJson(coreDir)
        if (!pkgVersion.isNullOrBlank()) return pkgVersion.removePrefix("v")
        return null
    }

    fun ensureCorePackageJson(coreDir: File, version: String? = null) {
        val pkg = File(coreDir, "package.json")
        val normalizedVersion = version?.trim()?.removePrefix("v").orEmpty()

        if (!pkg.exists()) {
            val body = buildCorePackageJsonText(version = normalizedVersion)
            pkg.writeText(body)
            return
        }

        runCatching {
            val obj = json.parseToJsonElement(pkg.readText()).jsonObject
            val existingType = runCatching { obj["type"]?.jsonPrimitive?.content?.trim() }.getOrNull()
            val existingVersion = runCatching { obj["version"]?.jsonPrimitive?.content?.trim() }.getOrNull().orEmpty()
            val dependencies = obj["dependencies"] as? JsonObject
            val shouldRewrite =
                existingType != "module" ||
                    (normalizedVersion.isNotBlank() && existingVersion.isBlank()) ||
                    (dependencies == null && looksLikeCoreDir(coreDir))

            if (shouldRewrite) {
                val merged = buildJsonObject {
                    put("type", "module")
                    val versionValue = existingVersion.ifBlank { normalizedVersion }
                    if (versionValue.isNotBlank()) {
                        put("version", versionValue)
                    }
                    if (dependencies != null) {
                        put("dependencies", dependencies)
                    } else if (looksLikeCoreDir(coreDir)) {
                        put("dependencies", buildCoreBundledDependenciesJson())
                    }
                    obj.forEach { (key, value) ->
                        if (key !in setOf("type", "version", "dependencies")) {
                            put(key, value)
                        }
                    }
                }
                pkg.writeText(json.encodeToString(JsonObject.serializer(), merged) + "\n")
            }
        }
    }

    fun collectMissingRuntimeDepsForCore(coreDir: File, runtimeNodeModulesDir: File): List<String> {
        return collectMissingRuntimeDepsForCore(coreDir) { name ->
            val coreNodeModulesDir = File(coreDir, "node_modules")
            val resolvedNodeModulesDir = if (File(coreNodeModulesDir, name).exists()) {
                coreNodeModulesDir
            } else {
                runtimeNodeModulesDir
            }
            availableVersions(resolvedNodeModulesDir, name)
        }
    }

    /**
     * Used before a newly selected work directory has extracted the App runtime.
     * Core-local packages take precedence; the bundled versions model what extraction will provide.
     */
    fun collectMissingRuntimeDepsForCoreAgainstBundledRuntime(coreDir: File): List<String> {
        return collectMissingRuntimeDepsForCore(coreDir) { name ->
            val coreNodeModulesDir = File(coreDir, "node_modules")
            if (File(coreNodeModulesDir, name).exists()) {
                availableVersions(coreNodeModulesDir, name)
            } else {
                if (name == DAN_ANY) listOf(DAN_ANY_VERSION, LEGACY_VERSION)
                else listOfNotNull(runtimeBundledDependencyVersions[name])
            }
        }
    }

    // A core-local package shadows the entire parent package. Never borrow
    // legacy subpaths from a different installation when the bridge is absent.
    private fun availableVersions(modules: File, name: String): List<String> {
        val installed = readInstalledPackageVersion(modules, name) ?: return emptyList()
        if (name == DAN_ANY && installed.startsWith("3.") &&
            (hasDanAnyBridge(installed) || hasLegacyExports(modules)) &&
            legacyBridgeFiles.all { File(modules, it).isFile } &&
            readInstalledPackageVersion(modules, LEGACY_DAN_ANY) == LEGACY_VERSION
        ) return listOf(installed, LEGACY_VERSION)
        return listOf(installed)
    }

    private fun collectMissingRuntimeDepsForCore(
        coreDir: File,
        installedVersions: (String) -> List<String>
    ): List<String> {
        val dependencies = runtimeDependenciesForCore(coreDir)
        if (dependencies.isEmpty()) return emptyList()
        return dependencies.mapNotNull { (name, version) ->
            // Pre-1.22.2 cores import the same legacy modules without declaring the ASS plug-in.
            if (installedVersions(name).any { NpmVersionRange.isSatisfied(version, it) }) null
            else "$name@$version"
        }.sorted()
    }

    private fun hasLegacyExports(modules: File): Boolean = runCatching {
        val pkg = json.parseToJsonElement(File(modules, "$DAN_ANY/package.json").readText()).jsonObject
        val exports = pkg.getValue("exports").jsonObject
        exports["./adapters"]?.jsonPrimitive?.content == "./compat/adapters.mjs" &&
            exports["./core/main/pure"]?.jsonPrimitive?.content == "./compat/pure.mjs"
    }.getOrDefault(false)

    internal fun readInstalledPackageVersion(nodeModulesDir: File, name: String): String? {
        val pkgFile = File(nodeModulesDir, "$name/package.json")
        if (!pkgFile.isFile) return null
        val installedVersion = runCatching {
            json.parseToJsonElement(pkgFile.readText())
                .jsonObject["version"]
                ?.jsonPrimitive
                ?.content
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
        val danAny = name == DAN_ANY || name == "@ani-uni/dan-any"
        if (installedVersion == null) return null
        if (installedVersion == runtimeBundledDependencyVersions[name] || (danAny && installedVersion.startsWith("3."))) {
            val packageDir = File(nodeModulesDir, name)
            if (name == DAN_ANY && NpmVersionRange.isSatisfied(">=3.6.8", installedVersion) &&
                !packageDir.resolve(NATIVE_DOWNGRADE).isFile
            ) return null
            if (danAny && NpmVersionRange.isSatisfied(">=3.5.1", installedVersion)) {
                if (!packageDir.resolve("dist/lite.js").isFile) return null
                if (name == "@ani-uni/dan-any" && listOf("wasm", "gc.wasm").any {
                        !packageDir.resolve("moonbit-dist/lite/dan-any-lite.$it").isFile
                    }
                ) return null
            }
            if (runtimeDependencySentinelFiles[name].orEmpty().any { relativePath ->
                    !File(packageDir, relativePath).isFile
                }
            ) {
                return null
            }
        }
        return installedVersion
    }

    // Validate before using a declaration in a local path, a registry URL or the Root requirements file.
    private val packageName = Regex("(?:@[A-Za-z0-9-][A-Za-z0-9._-]*/)?[A-Za-z0-9-][A-Za-z0-9._-]*")

    internal fun isValidPackageName(name: String): Boolean =
        name.length in 1..214 && packageName.matches(name) &&
            !name.substringAfter('/').equals("node_modules", ignoreCase = true)

    fun runtimeDependenciesForCore(coreDir: File): Map<String, String> =
        readCoreDependencies(coreDir).filterKeys { name ->
            if (!isValidPackageName(name)) throw IOException("核心声明的 npm 包名无效")
            name !in coreDependenciesManagedOutsideBaseRuntime &&
                name !in androidRuntimeExcludedDependencies
        }

    fun runtimeDependencyRequirementForCore(coreDir: File, packageName: String?): String? {
        val normalized = packageName?.trim()?.takeIf(::isValidPackageName) ?: return null
        val version = runtimeDependenciesForCore(coreDir)[normalized]
            ?.trim()
            ?.takeIf(String::isNotBlank)
            ?: return null
        return "$normalized@$version"
    }

    fun writeRuntimeDependencyRequirements(coreDir: File) {
        if (!coreDir.isDirectory) return
        val requirements = runtimeDependenciesForCore(coreDir).keys
            .sorted()
            .joinToString(separator = "\n", postfix = "\n")
        val target = File(coreDir, CORE_RUNTIME_REQUIREMENTS_FILE)
        if (target.isFile && runCatching { target.readText(Charsets.UTF_8) }.getOrNull() == requirements) {
            return
        }
        val temporary = File(coreDir, "$CORE_RUNTIME_REQUIREMENTS_FILE.tmp-${System.nanoTime()}")
        temporary.writeText(requirements, Charsets.UTF_8)
        if (!temporary.renameTo(target)) {
            try {
                temporary.copyTo(target, overwrite = true)
            } finally {
                temporary.delete()
            }
        }
    }

    fun readCoreDependencies(coreDir: File): Map<String, String> {
        val pkgJson = File(coreDir, "package.json")
        if (!pkgJson.exists() || !pkgJson.isFile) return emptyMap()
        return runCatching {
            val obj = json.parseToJsonElement(pkgJson.readText()).jsonObject
            buildMap {
                listOf("dependencies", "optionalDependencies").forEach { field ->
                    val dependencies = obj[field] as? JsonObject ?: return@forEach
                    dependencies.forEach { (key, value) ->
                        val version = (value as? JsonPrimitive)?.content?.trim().orEmpty()
                        if (key.isNotBlank() && version.isNotBlank()) {
                            put(key, version)
                        }
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun buildCorePackageJsonText(version: String): String {
        val obj = buildJsonObject {
            put("type", "module")
            if (version.isNotBlank()) {
                put("version", version)
            }
            put("dependencies", buildCoreBundledDependenciesJson())
        }
        return json.encodeToString(JsonObject.serializer(), obj) + "\n"
    }

    private fun buildCoreBundledDependenciesJson(): JsonObject {
        return buildJsonObject {
            runtimeBundledDependencyVersions.forEach { (name, version) ->
                put(name, version)
            }
        }
    }

    private fun looksLikeCoreDir(coreDir: File): Boolean {
        return File(coreDir, "worker.js").exists() ||
            File(coreDir, "server.js").exists() ||
            File(coreDir, "configs").exists() ||
            File(coreDir, "utils").exists()
    }

    private fun readVersionFromPackageJson(coreDir: File): String? {
        val pkgJson = File(coreDir, "package.json")
        if (!pkgJson.exists()) return null
        return runCatching {
            val obj = json.parseToJsonElement(pkgJson.readText()).jsonObject
            obj["version"]?.jsonPrimitive?.content?.trim()
        }.getOrNull()
    }

    private fun currentAppVersion(context: Context): String {
        return runCatching {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkg.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode.toLong()
            }
            "$code-${pkg.lastUpdateTime}"
        }.getOrElse { "0" }
    }

    private fun ensureRuntimeDirs(projectDir: File) {
        runCatching { File(projectDir, "config").mkdirs() }
        runCatching { File(projectDir, "logs").mkdirs() }
        // 核心本地缓存目录，缺失会导致缓存不可持久化
        runCatching { File(projectDir, ".cache").mkdirs() }
    }

    private fun cleanupLegacyLogFiles(projectDir: File) {
        val logsDir = File(projectDir, "logs")
        if (!logsDir.exists() || !logsDir.isDirectory) return
        runCatching {
            logsDir.listFiles()?.forEach { file ->
                val name = file.name
                if (name.startsWith("danmuapi.log") || name.startsWith("root_node_boot.log")) {
                    file.delete()
                }
            }
        }
    }

    private fun cleanupLegacyNodeHandlerPatch(coreDir: File) {
        val candidates = listOf(
            File(coreDir, "configs/handlers/node-handler.js"),
            File(coreDir, "config/handlers/node-handler.js")
        )
        candidates.forEach { file ->
            if (!file.exists() || !file.isFile) return@forEach
            cleanupSingleLegacyNodeHandlerPatch(file)
        }
    }

    private fun cleanupSingleLegacyNodeHandlerPatch(handlerFile: File) {
        val source = runCatching { handlerFile.readText(Charsets.UTF_8) }
            .getOrElse {
                Log.w(TAG, "读取 node-handler 失败：${handlerFile.absolutePath}", it)
                return
            }
        if (!source.contains(LEGACY_NODE_HANDLER_PATCH_MARK)) return

        val legacyHelperRegex = Regex(
            """(?s)\n*// DanmuApiApp env path compatibility\s*function resolveEnvPath\(importMetaUrl\) \{.*?\n\}\n\n"""
        )

        val withoutHelper = source.replace(legacyHelperRegex, "\n")
        val cleaned = withoutHelper.replace(
            "const envPath = resolveEnvPath(import.meta.url);",
            "const envPath = path.join(__dirname, '..', '..', '..', 'config', '.env');"
        )
        if (cleaned == source) return

        runCatching {
            handlerFile.writeText(cleaned, Charsets.UTF_8)
        }.onFailure {
            Log.w(TAG, "回滚 node-handler 兼容补丁失败：${handlerFile.absolutePath}", it)
        }
    }



    private fun ensureOptionalRedisDependency(context: Context, targetProjectDir: File) {
        if (!hasOptionalRedisConfigured(targetProjectDir)) return

        val optionalPackages = listAssetNodeModulePackageNames(context, OPTIONAL_REDIS_ASSET_BASE)
        if (optionalPackages.isEmpty()) return

        val nodeModulesDir = File(targetProjectDir, "node_modules")
        nodeModulesDir.mkdirs()
        val missingPackages = optionalPackages.filter { name ->
            val assetPkg = "$OPTIONAL_REDIS_ASSET_BASE/$name/package.json"
            val assetSignature = assetSha256(context, assetPkg) ?: return@filter false
            val runtimeSignature = fileSha256(File(nodeModulesDir, "$name/package.json"))
            runtimeSignature != assetSignature
        }
        if (missingPackages.isEmpty()) return

        missingPackages.forEach { name ->
            copyAssetNodeModulePackage(
                context = context,
                assetBasePath = OPTIONAL_REDIS_ASSET_BASE,
                targetNodeModulesDir = nodeModulesDir,
                packageName = name
            )
        }
    }

    // Runtime scripts can change in a same-version local APK. Refresh host
    // assets without deleting core directories, .env or compatible node_modules.
    private fun hasCurrentOutboundHostAssets(context: Context, targetDir: File): Boolean {
        return runCatching { AppRuntimeAssets.names(context).all { name ->
            val expected = assetSha256(context, "nodejs-project/$name")
            expected != null && expected == fileSha256(File(targetDir, name))
        } }.getOrDefault(false)
    }

    private fun shouldPreserveBundledNodeModules(context: Context, targetDir: File): Boolean {
        val nodeModulesDir = File(targetDir, "node_modules")
        if (!nodeModulesDir.exists() || !nodeModulesDir.isDirectory) return false
        if (!hasRequiredRuntimeDependencyFiles(nodeModulesDir)) return false

        val assetLayoutSignature = assetSha256(context, BUNDLED_RUNTIME_LAYOUT_ASSET)
            ?: return false
        val runtimeLayoutSignature = fileSha256(File(targetDir, "runtime_asset_layout.txt"))
            ?: return false
        if (assetLayoutSignature != runtimeLayoutSignature) return false

        val assetPackageSignature = assetSha256(context, BUNDLED_PACKAGE_LOCK_ASSET)
            ?: assetSha256(context, BUNDLED_PACKAGE_JSON_ASSET)
            ?: return false
        val runtimePackageSignature = fileSha256(File(targetDir, "package-lock.json"))
            ?: fileSha256(File(targetDir, "package.json"))
            ?: return false
        return assetPackageSignature == runtimePackageSignature
    }

    private fun hasOptionalRedisConfigured(targetProjectDir: File): Boolean {
        val value = readEnvValue(File(targetProjectDir, "config/.env"), OPTIONAL_REDIS_ENV_KEY)
        return !value.isNullOrBlank()
    }

    private fun readEnvValue(envFile: File, key: String): String? {
        if (!envFile.exists() || !envFile.isFile) return null
        return runCatching {
            DotEnvCodec.parse(envFile.readText(Charsets.UTF_8))[key]
        }.getOrNull()
    }

    private fun assetSha256(context: Context, assetPath: String): String? {
        return runCatching {
            context.assets.open(assetPath).use(::sha256Hex)
        }.getOrNull()
    }

    private fun fileSha256(file: File): String? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.inputStream().use(::sha256Hex)
        }.getOrNull()
    }

    private fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun ensureOptionalRuntimeDependencies(
        context: Context,
        targetProjectDir: File = normalProjectDir(context)
    ) {
        ensureBundledRuntimeDependencies(context, targetProjectDir)
        ensureOptionalRedisDependency(context, targetProjectDir)
    }

    private fun ensureBundledRuntimeDependencies(
        context: Context,
        targetProjectDir: File
    ) {
        val nodeModulesDir = File(targetProjectDir, "node_modules")
        nodeModulesDir.mkdirs()

        val bundledPackages = listAssetNodeModulePackageNames(context, "nodejs-project/node_modules")
        val missingBasePackages = bundledPackages.filter { name ->
            val assetPkg = "nodejs-project/node_modules/$name/package.json"
            val assetSignature = assetSha256(context, assetPkg) ?: return@filter false
            val runtimeSignature = fileSha256(File(nodeModulesDir, "$name/package.json"))
            runtimeSignature != assetSignature
        }
        if (missingBasePackages.isEmpty()) return

        missingBasePackages.forEach { name ->
            copyAssetNodeModulePackage(
                context = context,
                assetBasePath = "nodejs-project/node_modules",
                targetNodeModulesDir = nodeModulesDir,
                packageName = name
            )
        }
    }

    private fun copyAssetFolder(
        context: Context,
        assetPath: String,
        targetDir: File,
        preserveExistingRuntimeEnv: Boolean = false,
        preserveExistingNodeModules: Boolean = false
    ) {
        if (
            preserveExistingNodeModules &&
            assetPath.replace('\\', '/').endsWith("nodejs-project/node_modules")
        ) {
            return
        }

        val assetManager = context.assets
        val files = assetManager.list(assetPath) ?: return

        targetDir.mkdirs()

        for (file in files) {
            val subAssetPath = "$assetPath/$file"
            val subFiles = assetManager.list(subAssetPath)

            if (!subFiles.isNullOrEmpty()) {
                copyAssetFolder(
                    context = context,
                    assetPath = subAssetPath,
                    targetDir = File(targetDir, file),
                    preserveExistingRuntimeEnv = preserveExistingRuntimeEnv,
                    preserveExistingNodeModules = preserveExistingNodeModules
                )
            } else {
                val outFile = File(targetDir, file)
                val shouldKeepRuntimeEnv = preserveExistingRuntimeEnv &&
                    subAssetPath.replace('\\', '/').endsWith("config/.env") &&
                    outFile.exists()
                if (shouldKeepRuntimeEnv) continue
                assetManager.open(subAssetPath).use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    private fun lockForDir(store: ConcurrentHashMap<String, Any>, dir: File): Any {
        val key = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
        return store.getOrPut(key) { Any() }
    }
}

internal fun hasRequiredCoreFiles(coreDir: File): Boolean {
    if (!coreDir.exists() || !coreDir.isDirectory) return false
    if (!File(coreDir, "worker.js").exists()) return false
    val globalsCandidates = listOf(
        File(coreDir, "configs/globals.js"),
        File(coreDir, "config/globals.js"),
        File(coreDir, "globals.js")
    )
    return globalsCandidates.any { it.exists() }
}
