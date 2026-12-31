package com.example.danmuapiapp.data.parser

import android.content.Context
import com.example.danmuapiapp.data.service.NodeProjectManager
import com.example.danmuapiapp.data.service.RootShell
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.data.util.DotEnvCodec
import com.example.danmuapiapp.data.util.ShellUtils.shellQuote
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.domain.model.EnvType
import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import com.example.danmuapiapp.domain.model.EnvVarDef
import java.io.File

object EnvVarConfigLoader {

    // Metadata reads are also used while constructing the launcher repositories.
    // They must not unpack dependencies or wait for the extraction lock. The
    // warmup/service paths prepare the project explicitly on an IO dispatcher.


    // envs.js imports these executable metadata values, so the lightweight parser
    // resolves the identifier from the core's output-format protocol here.
    private val DAN_ANY_OUTPUT_FORMATS = listOf(
        "artplayer.json",
        "baha.json",
        "bili.xml",
        "danuni.json",
        "danuni.binpb",
        "ddplay.json",
        "dplayer.json",
        "vod.json",
    )

    fun loadCatalog(context: Context, env: Map<String, String> = emptyMap()): List<EnvVarDef> {
        val variant = selectedVariant(context)
        val content = readEnvsJs(context, variant) ?: return emptyList()
        val usesV3 = usesAdapterCatalog(NodeProjectManager.coreDir(context, variant))
        return runCatching { parseCatalogContent(content, env, usesV3) }.getOrElse { emptyList() }
    }

    // Earlier PR installs could have a generated package.json unrelated to the converter.
    private fun usesAdapterCatalog(directory: File): Boolean {
        val converter = File(directory, "utils/dan-any.js")
        val header = runCatching {
            converter.bufferedReader().use { it.readLinesPrefix() }
        }.getOrNull().orEmpty()
        return when {
            "@dan-uni/dan-any/adapters/catalog" in header -> true
            "@dan-uni/dan-any/core/main/pure" in header -> false
            else -> "@ani-uni/dan-any" in NodeProjectManager.readCoreDependencies(directory)
        }
    }

    private fun java.io.Reader.readLinesPrefix(): String {
        val buffer = CharArray(4096)
        return String(buffer, 0, read(buffer).coerceAtLeast(0))
    }

    internal val basicFormats = listOf(DanmuDownloadFormat.Json, DanmuDownloadFormat.Xml)

    internal fun exportFormats(directory: File): List<DanmuDownloadFormat> {
        val root = listOf(File(directory, "danmu_api"), File(directory, "danmu-api"), directory)
            .firstOrNull { File(it, "configs/envs.js").isFile } ?: directory
        val v3 = usesAdapterCatalog(root)
        val declared = runCatching {
            val source = File(root, "configs/envs.js").readText()
            parseCatalogContent(source, usesV3 = v3).firstOrNull { it.key == "DANMU_OUTPUT_FORMAT" }
                ?.options?.mapNotNull(DanmuDownloadFormat::fromValueOrNull)
        }.getOrNull()
        if (!declared.isNullOrEmpty()) return DanmuDownloadFormat.entries.filter { it in declared }
        if (v3) return DanmuDownloadFormat.entries
        val dependencies = NodeProjectManager.readCoreDependencies(root)
        if (NodeProjectManager.DAN_ANY !in dependencies) return basicFormats
        return DanmuDownloadFormat.entries.filter {
            !it.requiresV3 && (it != DanmuDownloadFormat.Ass || "@dan-uni/dan-any-ext-ass" in dependencies)
        }
    }

    fun loadDefaultValues(context: Context): Map<String, String> {
        val variant = selectedVariant(context)
        val content = readEnvsJs(context, variant) ?: return emptyMap()
        return runCatching { parseDefaultValues(content) }.getOrElse { emptyMap() }
    }

    fun loadDefaultValue(context: Context, key: String): String? {
        if (key.isBlank()) return null
        val target = key.trim()
        return loadDefaultValues(context)[target]
    }

    private fun selectedVariant(context: Context): String {
        val prefs = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val raw = prefs.getString("variant", null)
        val fromPrefs = normalizeVariant(raw)
        if (fromPrefs != null) return fromPrefs

        return readVariantFromEnv(context) ?: "stable"
    }

    private fun readVariantFromEnv(context: Context): String? {
        val mode = currentRunMode(context)
        val envFile = File(NodeProjectManager.projectDir(context, mode), "config/.env")
        val text = if (mode == RunMode.Root) {
            rootReadText(envFile.absolutePath)
        } else {
            runCatching { if (envFile.exists()) envFile.readText(Charsets.UTF_8) else "" }.getOrNull()
        } ?: return null
        return normalizeVariant(DotEnvCodec.parse(text)["DANMU_API_VARIANT"])
    }

    private fun normalizeVariant(raw: String?): String? {
        return when (raw?.trim()?.lowercase()) {
            "dev", "develop", "development" -> "dev"
            "custom" -> "custom"
            "stable" -> "stable"
            else -> null
        }
    }

    private fun readEnvsJs(context: Context, variant: String): String? {
        val mode = currentRunMode(context)
        val base = if (mode == RunMode.Shizuku) NodeProjectManager.normalProjectDir(context)
            else NodeProjectManager.projectDir(context, mode)
        if (mode != RunMode.Root) return readLocalCoreSource(base, variant)
        for (file in coreSourceCandidates(base, variant)) {
            if (!rootFileExists(file.absolutePath)) continue
            return rootReadText(file.absolutePath)
        }
        return null
    }

    private fun coreSourceCandidates(base: File, variant: String): List<File> {
        val subdir = "danmu_api_$variant"
        return listOf(
            File(base, "$subdir/danmu_api/configs/envs.js"),
            File(base, "$subdir/danmu-api/configs/envs.js"),
            File(base, "$subdir/configs/envs.js"),
        )
    }

    internal fun readLocalCoreSource(base: File, variant: String): String? {
        // Read legacy archive layouts in place: startup must not migrate directories.
        for (file in coreSourceCandidates(base, variant)) {
            if (!file.isFile) continue
            return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        }
        return null
    }

    private fun currentRunMode(context: Context): RunMode {
        return RuntimeModePrefs.get(context)
    }

    private fun rootFileExists(path: String): Boolean {
        val script = "test -f ${shellQuote(path)}"
        return RootShell.exec(script, timeoutMs = 2500L).ok
    }

    private fun rootReadText(path: String): String? {
        val script = """
            FILE=${shellQuote(path)}
            if [ ! -f "${'$'}FILE" ]; then
              exit 1
            fi
            cat "${'$'}FILE"
        """.trimIndent()
        val result = RootShell.exec(script, timeoutMs = 4500L)
        return if (result.ok) result.stdout else null
    }

    internal fun parseCatalogContent(
        content: String,
        env: Map<String, String> = emptyMap(),
        usesV3: Boolean = false
    ): List<EnvVarDef> {
        val allowedSources = extractStaticArray(content, "ALLOWED_SOURCES")
        val allowedPlatforms = extractStaticArray(content, "ALLOWED_PLATFORMS")
        val vodPlatforms = extractStaticArray(content, "VOD_ALLOWED_PLATFORMS")
        val mergeSources = extractStaticArray(content, "MERGE_ALLOWED_SOURCES")

        val identifiers = mutableMapOf<String, Any>(
            "this.ALLOWED_SOURCES" to allowedSources,
            "this.ALLOWED_PLATFORMS" to allowedPlatforms,
            "this.VOD_ALLOWED_PLATFORMS" to vodPlatforms,
            "this.MERGE_ALLOWED_SOURCES" to mergeSources,
            "danAnyFormats" to if (usesV3) {
                DanmuDownloadFormat.entries.filter { it.requiresV3 || it.value in DAN_ANY_OUTPUT_FORMATS }
                    .map { it.canonicalValue }
            } else DAN_ANY_OUTPUT_FORMATS,
            "platformOptions" to titlePlatformOptions(allowedPlatforms, mergeSources, env),
        )

        val start = content.indexOf("const envVarConfig")
        if (start < 0) return emptyList()
        val brace = content.indexOf('{', start)
        if (brace < 0) return emptyList()

        val parser = EnvVarConfigJsLiteParser(content, brace, identifiers)
        val root = parser.parseValue()
        val map = root as? LinkedHashMap<*, *> ?: return emptyList()

        return map.mapNotNull { (kAny, vAny) ->
            val key = kAny?.toString()?.trim().orEmpty()
            val obj = vAny as? Map<*, *> ?: return@mapNotNull null
            val category = (obj["category"] as? String)?.trim().orEmpty().ifBlank { "other" }
            val typeRaw = (obj["type"] as? String)?.trim().orEmpty().ifBlank { "text" }
            val desc = (obj["description"] as? String)?.trim().orEmpty().ifBlank { key }
            val parsedOptions = when (val o = obj["options"]) {
                is List<*> -> o.mapNotNull { it?.toString() }
                else -> emptyList()
            }
            val options = resolveOptionsByKey(
                key = key,
                parsedOptions = parsedOptions,
                allowedSources = allowedSources,
                allowedPlatforms = allowedPlatforms,
                mergeSources = mergeSources,
            )
            val min = (obj["min"] as? Number)?.toInt()
            val max = (obj["max"] as? Number)?.toInt()
            val type = when (typeRaw.lowercase()) {
                "text", "string" -> EnvType.TEXT
                "number", "int", "integer" -> EnvType.NUMBER
                "boolean", "bool" -> EnvType.BOOLEAN
                "select" -> EnvType.SELECT
                "multi-select", "multiselect" -> EnvType.MULTI_SELECT
                "map" -> EnvType.MAP
                "color-list", "colorlist" -> EnvType.COLOR_LIST
                "custom-merge-rules", "custommergerules" -> EnvType.CUSTOM_MERGE_RULES
                "timeline-offset", "timelineoffset" -> EnvType.TIMELINE_OFFSET
                else -> EnvType.TEXT
            }
            val description = if (key == "DAN_ANY_MODE" && "lite" in options) {
                "弹幕解析与转换模式。App 默认使用 lite，减少内存占用和切集等待。auto 由核心选择，dual 先轻量返回再按需后台全量转换，full 直接全量转换，弹幕较多时可能超出内存预算。"
            } else desc
            EnvVarDef(key, category, type, description, options, min, max, inferSensitive(key))
        }
    }

    /** Mirrors the core's platformOptions in Envs.load, including configured groups in declaration order. */
    private fun titlePlatformOptions(
        platforms: List<String>,
        mergeSources: List<String>,
        env: Map<String, String>,
    ): List<String> = buildSet {
        addAll(platforms)

        fun addGroup(parts: List<String>) {
            val normalized = parts.map { part ->
                when (val source = part.trim().lowercase()) {
                    "tencent" -> "qq"
                    "iqiyi" -> "qiyi"
                    "bilibili" -> "bilibili1"
                    else -> source
                }
            }
            if (normalized.isNotEmpty() && normalized.all { it in platforms }) {
                add(normalized.distinct().joinToString("&"))
            }
        }

        for (group in env["MERGE_SOURCE_PAIRS"].orEmpty().split(',', ';')) {
            val sources = group.split('&').map(String::trim).filter(String::isNotEmpty)
            if (sources.firstOrNull() in mergeSources) addGroup(sources.filter { it in mergeSources })
        }
        for (group in env["PLATFORM_ORDER"].orEmpty().split(',')) {
            addGroup(group.split('&', '＆'))
        }
    }.toList()

    private fun inferSensitive(key: String): Boolean {
        val u = key.uppercase()
        return u.contains("TOKEN") || u.contains("COOKIE") || u.contains("API_KEY") ||
            u.endsWith("_KEY") || u.contains("PASSWORD") || u.contains("SECRET")
    }

    private fun resolveOptionsByKey(
        key: String,
        parsedOptions: List<String>,
        allowedSources: List<String>,
        allowedPlatforms: List<String>,
        mergeSources: List<String>,
    ): List<String> {
        val cleanedParsed = sanitizeOptions(parsedOptions)
        val upperKey = key.trim().uppercase()

        return when (upperKey) {
            "SOURCE_ORDER" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(allowedSources)
            }

            "MERGE_SOURCE_PAIRS" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(mergeSources)
            }

            "CUSTOM_MERGE_RULES" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(mergeSources)
            }

            "PLATFORM_ORDER" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(allowedPlatforms)
            }

            "MATCH_PLATFORM_RULES" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(allowedPlatforms)
            }

            "AUTO_MATCH_MAPPING_TABLE" -> sanitizeOptions(allowedPlatforms)

            "DANMU_OFFSET" -> {
                val parsedWithoutAll = cleanedParsed.filterNot { it.equals("all", ignoreCase = true) }
                val sourceOptions = if (parsedWithoutAll.isNotEmpty()) {
                    parsedWithoutAll
                } else {
                    sanitizeOptions(allowedSources)
                }
                withAllFirst(sourceOptions)
            }

            "SOURCE_DETAIL_CONCURRENCY_BY_SOURCE" -> {
                if (cleanedParsed.isNotEmpty()) cleanedParsed else sanitizeOptions(allowedSources)
            }

            "TITLE_PLATFORM_OFFSET_TABLE" -> {
                val parsedWithoutAll = cleanedParsed.filterNot { it.equals("all", ignoreCase = true) }
                val sourcePlatforms = if (parsedWithoutAll.isNotEmpty()) {
                    parsedWithoutAll
                } else {
                    sanitizeOptions(allowedPlatforms)
                }
                withAllFirst(sourcePlatforms)
            }

            else -> cleanedParsed
        }
    }

    private fun sanitizeOptions(raw: List<String>): List<String> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        val seen = linkedSetOf<String>()
        raw.map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { option ->
                val normalized = if (option == "*") "all" else option
                val key = normalized.lowercase()
                if (seen.add(key)) out += normalized
            }
        return out
    }

    private fun withAllFirst(platforms: List<String>): List<String> {
        val cleaned = sanitizeOptions(platforms)
        if (cleaned.isEmpty()) return listOf("all")
        val withoutAll = cleaned.filterNot { it.equals("all", ignoreCase = true) }
        return listOf("all") + withoutAll
    }

    private fun extractStaticArray(content: String, field: String): List<String> {
        val r = Regex("static\\s+$field\\s*=\\s*(\\[[\\s\\S]*?\\])\\s*;", setOf(RegexOption.IGNORE_CASE))
        val m = r.find(content) ?: return emptyList()
        val raw = m.groupValues.getOrNull(1) ?: return emptyList()
        return Regex("['\"]([^'\"\\\\]*(?:\\\\.[^'\"\\\\]*)*)['\"]").findAll(raw)
            .mapNotNull { it.groupValues.getOrNull(1) }.toList()
    }

    private data class ParsedGetCall(
        val key: String,
        val defaultExpr: String,
        val nextIndex: Int
    )

    internal fun parseDefaultValues(content: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val constLiterals = parseConstLiteralMap(content)
        var cursor = 0
        while (cursor < content.length) {
            val idx = content.indexOf("this.get(", startIndex = cursor)
            if (idx < 0) break
            val parsed = parseGetCall(content, idx + "this.get".length)
            if (parsed == null) {
                cursor = idx + 1
                continue
            }
            cursor = parsed.nextIndex.coerceAtLeast(idx + 1)
            if (parsed.key.isBlank() || out.containsKey(parsed.key)) continue
            val value = evalDefaultExpr(parsed.defaultExpr, constLiterals) ?: continue
            out[parsed.key] = value
        }
        // Match the host's per-core default without turning it into a saved user setting.
        if ("DAN_ANY_MODE" in content) {
            val catalog = runCatching { parseCatalogContent(content) }.getOrDefault(emptyList())
            if (catalog.any { it.key == "DAN_ANY_MODE" && "lite" in it.options }) {
                out["DAN_ANY_MODE"] = "lite"
            }
        }
        return out
    }

    private fun parseConstLiteralMap(content: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val regex = Regex("(?m)^\\s*const\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*([^;\\n]+);")
        regex.findAll(content).forEach { m ->
            val name = m.groupValues.getOrNull(1)?.trim().orEmpty()
            val expr = m.groupValues.getOrNull(2)?.trim().orEmpty()
            if (name.isBlank() || expr.isBlank()) return@forEach
            val value = evalSimpleLiteral(expr) ?: return@forEach
            out[name] = value
        }
        return out
    }

    private fun parseGetCall(source: String, parenIndex: Int): ParsedGetCall? {
        if (parenIndex !in source.indices || source[parenIndex] != '(') return null
        var i = skipSpaces(source, parenIndex + 1)
        val keyParsed = parseQuoted(source, i) ?: return null
        val key = keyParsed.first
        i = skipSpaces(source, keyParsed.second)
        if (i !in source.indices || source[i] != ',') return null

        i = skipSpaces(source, i + 1)
        val exprStart = i
        var depth = 0
        var quote: Char? = null
        var escape = false

        while (i < source.length) {
            val ch = source[i]
            if (quote != null) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == quote) {
                    quote = null
                }
                i++
                continue
            }

            when (ch) {
                '\'', '"', '`' -> {
                    quote = ch
                    i++
                }

                '(', '[', '{' -> {
                    depth++
                    i++
                }

                ')', ']', '}' -> {
                    if (depth == 0) {
                        val expr = source.substring(exprStart, i).trim()
                        return ParsedGetCall(key = key, defaultExpr = expr, nextIndex = i + 1)
                    }
                    depth--
                    i++
                }

                ',' -> {
                    if (depth == 0) {
                        val expr = source.substring(exprStart, i).trim()
                        return ParsedGetCall(key = key, defaultExpr = expr, nextIndex = i + 1)
                    }
                    i++
                }

                else -> i++
            }
        }
        return null
    }

    private fun evalDefaultExpr(
        expr: String,
        constLiterals: Map<String, String>,
        depth: Int = 0
    ): String? {
        if (depth > 8) return null
        val raw = expr.trim()
        if (raw.isEmpty()) return ""

        evalSimpleLiteral(raw)?.let { return it }
        constLiterals[raw]?.let { return it }

        if (raw.startsWith("this.get(")) {
            val openIdx = raw.indexOf('(')
            if (openIdx < 0) return null
            val nested = parseGetCall(raw, openIdx) ?: return null
            return evalDefaultExpr(nested.defaultExpr, constLiterals, depth + 1)
        }
        return null
    }

    private fun evalSimpleLiteral(rawExpr: String): String? {
        val raw = rawExpr.trim()
        if (raw.equals("true", ignoreCase = true)) return "true"
        if (raw.equals("false", ignoreCase = true)) return "false"
        if (raw.equals("null", ignoreCase = true)) return ""
        if (raw.equals("undefined", ignoreCase = true)) return ""

        if (raw.toLongOrNull() != null || raw.toDoubleOrNull() != null) {
            return raw
        }

        if ((raw.startsWith('"') && raw.endsWith('"') && raw.length >= 2) ||
            (raw.startsWith('\'') && raw.endsWith('\'') && raw.length >= 2)
        ) {
            return unescapeJsString(raw.substring(1, raw.length - 1))
        }
        return null
    }

    private fun parseQuoted(source: String, start: Int): Pair<String, Int>? {
        if (start !in source.indices) return null
        val quote = source[start]
        if (quote != '\'' && quote != '"') return null
        val sb = StringBuilder()
        var i = start + 1
        var escape = false
        while (i < source.length) {
            val ch = source[i]
            if (escape) {
                sb.append('\\').append(ch)
                escape = false
                i++
                continue
            }
            if (ch == '\\') {
                escape = true
                i++
                continue
            }
            if (ch == quote) {
                return unescapeJsString(sb.toString()) to (i + 1)
            }
            sb.append(ch)
            i++
        }
        return null
    }

    private fun skipSpaces(source: String, start: Int): Int {
        var i = start
        while (i < source.length && source[i].isWhitespace()) i++
        return i
    }

    private fun unescapeJsString(raw: String): String {
        if (raw.isEmpty()) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                val n = raw[i + 1]
                when (n) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    '\\' -> out.append('\\')
                    '\'' -> out.append('\'')
                    '"' -> out.append('"')
                    else -> out.append(n)
                }
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }
}
