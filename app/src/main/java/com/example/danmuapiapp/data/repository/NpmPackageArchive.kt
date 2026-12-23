package com.example.danmuapiapp.data.repository

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only the regular-file USTAR subset produced by npm pack. Never delegate to a shell. */
internal object NpmPackageArchive {
    private const val BLOCK = 512
    private val segment = Regex("[a-zA-Z0-9_@+.-]{1,128}")
    private val extensions = setOf("js", "mjs", "cjs", "json", "wasm", "ts", "md", "txt", "map", "mts", "cts")
    private val documents = setOf("license", "licence", "notice", "authors", "readme", "changelog", "history")

    class Budget(var bytes: Long = 0, var entries: Int = 0)

    private fun ByteArray.field(offset: Int, count: Int): String {
        val end = (offset until offset + count).firstOrNull { this[it] == 0.toByte() } ?: (offset + count)
        if ((end until offset + count).any { this[it] != 0.toByte() }) throw IOException("npm 文件头格式不支持")
        return String(this, offset, end - offset, Charsets.US_ASCII)
    }

    private fun ByteArray.octal(offset: Int, count: Int): Long =
        String(this, offset, count, Charsets.US_ASCII).trim(' ', '\u0000')
            .takeIf { it.matches(Regex("[0-7]+")) }?.toLongOrNull(8) ?: throw IOException("npm 文件头数字无效")

    private fun relativePath(header: ByteArray, size: Long): String? {
        val checksum = header.indices.sumOf { if (it in 148..155) 32L else (header[it].toLong() and 255) }
        if (header.octal(148, 8) != checksum || header.field(257, 6) != "ustar" ||
            header[156] != '0'.code.toByte() || header.field(157, 100).isNotEmpty()
        ) throw IOException("npm 仅允许校验通过的普通文件")
        val prefix = header.field(345, 155)
        val name = (if (prefix.isEmpty()) "" else "$prefix/") + header.field(0, 100)
        val relative = name.removePrefix("package/")
        val parts = relative.split('/')
        // undici ships an empty lib/llhttp/.gitkeep. Validate its parents and count
        // the entry against the archive budget, but never extract the placeholder.
        val placeholder = parts.last() == ".gitkeep" && size == 0L
        val checkedParts = if (placeholder) parts.dropLast(1) else parts
        val leaf = parts.last().lowercase()
        if (relative == name || parts.size > 24 ||
            checkedParts.any { !segment.matches(it) || it.startsWith('.') ||
                it.lowercase() in setOf("node_modules", "prebuilds", "binding.gyp") } ||
            (!placeholder && leaf.substringAfterLast('.') !in extensions && leaf !in documents) ||
            (leaf == "package.json" && relative != "package.json")
        ) throw IOException("npm 包含未允许的路径或文件类型：$name")
        return if (placeholder) null else relative
    }

    suspend fun extract(archive: File, destination: File, budget: Budget) {
        if (!destination.mkdirs()) throw IOException("无法创建独立 npm 目录")
        val root = destination.canonicalFile
        val header = ByteArray(BLOCK)
        val buffer = ByteArray(32 * 1024)
        val coroutine = currentCoroutineContext()
        DataInputStream(GZIPInputStream(archive.inputStream().buffered()).buffered()).use { input ->
            while (true) {
                coroutine.ensureActive()
                input.readFully(header)
                if (header.all { it == 0.toByte() }) {
                    input.readFully(header)
                    if (header.any { it != 0.toByte() } || input.read() != -1) throw IOException("npm 包尾部异常")
                    return
                }
                val size = header.octal(124, 12)
                val relative = relativePath(header, size)
                budget.bytes += size
                if (++budget.entries > 6000 || size > 24L * 1024 * 1024 ||
                    budget.bytes > 64L * 1024 * 1024 || (relative == "package.json" && size > 256 * 1024)
                ) throw IOException("npm 依赖超过解压限制")
                if (relative == null) continue
                val file = File(root, relative)
                if (file.canonicalFile != file) throw IOException("npm 路径无效")
                file.parentFile?.mkdirs()
                if (!file.createNewFile()) throw IOException("npm 文件重复：$relative")
                file.outputStream().buffered().use { out ->
                    var left = size
                    while (left > 0) {
                        coroutine.ensureActive()
                        val count = minOf(left, buffer.size.toLong()).toInt()
                        input.readFully(buffer, 0, count)
                        out.write(buffer, 0, count)
                        left -= count
                    }
                }
                input.readFully(buffer, 0, ((BLOCK - size % BLOCK) % BLOCK).toInt())
            }
        }
    }
}
