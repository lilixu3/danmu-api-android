package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.data.network.newOutboundCall
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString

@Serializable
internal data class NpmRelease(val name: String, val version: String, val dist: Distribution) {
    @Serializable
    data class Distribution(val tarball: String, val integrity: String, val signatures: List<RegistrySignature>)

    @Serializable
    data class RegistrySignature(val keyid: String, val sig: String)

    fun verify(expectedName: String, expectedVersion: String) {
        val url = "https://registry.npmjs.org/$expectedName/-/${expectedName.substringAfterLast('/')}-$expectedVersion.tgz"
        if (name != expectedName || version != expectedVersion || dist.tarball != url ||
            !dist.integrity.matches(Regex("sha512-[A-Za-z0-9+/]{86}=="))
        ) throw IOException("npm 包名、版本、来源或摘要不匹配")
        val valid = dist.signatures.any { signature ->
            signature.keyid == KEY_ID && runCatching {
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(publicKey)
                verifier.update("$name@$version:${dist.integrity}".toByteArray())
                verifier.verify(signature.sig.decodeBase64()!!.toByteArray())
            }.getOrDefault(false)
        }
        if (!valid) throw IOException("npm 官方签名校验失败：$name@$version")
    }

    fun matches(file: File): Boolean {
        if (!file.isFile || file.length() !in 1L..MAX_TARBALL_BYTES) return false
        val digest = MessageDigest.getInstance("SHA-512")
        file.inputStream().use { stream ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "sha512-" + digest.digest().toByteString().base64() == dist.integrity
    }

    companion object {
        const val MAX_TARBALL_BYTES = 12L * 1024 * 1024
        // Pinned registry verification key from /-/npm/v1/keys. Never trust a key returned by a package.
        private const val KEY_ID = "SHA256:DhQ8wR5APBvFHLF/+Tc+AYvPOdTpcIDqOhxsBHRwC7U"
        private const val PUBLIC_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEY6Ya7W++7aUPzvMTrezH6Ycx3c+HOKYCcNGybJZSCJq/fd7Qa8uuAKtdIkUQtQiEKERhAmE5lMMJhP8OkDOa2g=="
        private val publicKey by lazy {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(PUBLIC_KEY.decodeBase64()!!.toByteArray()))
        }
    }
}

internal typealias DependencyProgress = (String, Float?, Long, Long) -> Unit

/** Only accepts names and exact versions selected by the local policy. Never sends GitHub credentials. */
internal class NpmRegistry(
    private val cache: File,
    client: OkHttpClient,
    private val download: suspend (String, Long, OutputStream, String) -> Unit = registryDownload(client)
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class VersionIndex(val versions: Map<String, Entry>) {
        @Serializable
        data class Entry(val deprecated: String? = null)
    }

    // Cache entries only suggest versions. fetch() still verifies the signature and bytes.
    private val cachedVersions by lazy {
        cache.listFiles().orEmpty().asSequence()
            .filter { it.extension == "json" && it.length() in 1L..MAX_METADATA_BYTES &&
                File(cache, it.nameWithoutExtension + ".tgz").isFile }
            .take(MAX_CACHED_PACKAGES)
            .mapNotNull { runCatching { json.decodeFromString<NpmRelease>(it.readText()) }.getOrNull() }
            .groupBy({ it.name }, { it.version })
    }

    suspend fun resolve(name: String, ranges: Collection<String>): String {
        NpmDependencyPolicy.pinnedVersion(name, ranges)?.let { return it }
        NpmDependencyPolicy.select(name, ranges, cachedVersions[name].orEmpty().asSequence())?.let { return it }

        // Use only the version labels. Never follow URLs or dependency declarations from the index.
        val index = ByteArrayOutputStream().use { buffer ->
            download(packageUrl(name), MAX_INDEX_BYTES, buffer, "application/vnd.npm.install-v1+json")
            try {
                json.decodeFromString<VersionIndex>(buffer.toString("UTF-8"))
            } catch (error: IllegalArgumentException) {
                throw IOException("npm 版本列表无效：$name", error)
            }
        }
        if (index.versions.size > 4096) throw IOException("npm 版本数量过多：$name")
        val candidates = index.versions.asSequence().filter { it.value.deprecated.isNullOrBlank() }.map { it.key }
        return NpmDependencyPolicy.select(name, ranges, candidates)
            ?: throw IOException("找不到符合要求的 npm 稳定版本：$name")
    }

    private fun packageUrl(name: String) = "https://registry.npmjs.org/${name.replace("/", "%2f")}"

    suspend fun fetch(name: String, version: String, progress: DependencyProgress): File {
        NpmDependencyPolicy.checkVersion(name, version)
        val id = RuntimeDependencyPackProtocol.sha256("$name@$version".toByteArray())
        cache.mkdirs()
        val metadata = File(cache, "$id.json")
        val archive = File(cache, "$id.tgz")
        fun parse(bytes: ByteArray): NpmRelease = try {
            json.decodeFromString<NpmRelease>(bytes.decodeToString()).also { it.verify(name, version) }
        } catch (error: IllegalArgumentException) {
            throw IOException("npm 版本信息无效或缺少签名：$name@$version", error)
        }

        if (metadata.isFile && metadata.length() in 1L..MAX_METADATA_BYTES && archive.isFile &&
            runCatching { parse(metadata.readBytes()).matches(archive) }.getOrDefault(false)
        ) {
            progress("复用已验证的依赖 $name@$version", 1f, archive.length(), archive.length())
            archive.setLastModified(System.currentTimeMillis())
            return archive
        }

        progress("从 npm 下载 $name@$version", null, 0, -1)
        val bytes = ByteArrayOutputStream().use {
            download("${packageUrl(name)}/$version", MAX_METADATA_BYTES, it, "application/json")
            it.toByteArray()
        }
        val release = parse(bytes)
        val tmp = File.createTempFile("npm-", ".part", cache)
        try {
            tmp.outputStream().buffered().use { download(release.dist.tarball, NpmRelease.MAX_TARBALL_BYTES, it, "*/*") }
            if (!release.matches(tmp)) throw IOException("npm 内容校验失败：$name@$version")
            currentCoroutineContext().ensureActive()
            if (!tmp.renameTo(archive)) throw IOException("无法保存 npm 缓存")
            metadata.writeBytes(bytes)
            return archive
        } finally {
            tmp.delete()
        }
    }

    fun trim() {
        var total = 0L
        val files = cache.listFiles().orEmpty()
        val stale = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)
        files.filter { it.isFile && it.lastModified() < stale &&
            (it.extension == "part" || (it.extension == "json" && !File(cache, it.nameWithoutExtension + ".tgz").exists()))
        }.forEach { it.delete() }
        files.filter { it.isFile && it.extension == "tgz" }
            .sortedByDescending { it.lastModified() }.forEachIndexed { index, file ->
                total += file.length()
                if (total > 48L * 1024 * 1024 || index >= MAX_CACHED_PACKAGES) {
                    file.delete()
                    File(cache, file.nameWithoutExtension + ".json").delete()
                }
            }
    }

    companion object {
        private const val MAX_CACHED_PACKAGES = 32
        private const val MAX_INDEX_BYTES = 2L * 1024 * 1024
        private const val MAX_METADATA_BYTES = 256L * 1024

        private fun registryDownload(client: OkHttpClient): suspend (String, Long, OutputStream, String) -> Unit {
            val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS).build()
            return { url, limit, output, accept ->
                val request = Request.Builder().url(url).header("Accept", accept)
                    .header("Accept-Encoding", "identity").build()
                http.newOutboundCall(request).useCancellableResponse { response ->
                    if (response.code != 200) throw IOException("npm 下载失败，HTTP ${response.code}")
                    if (response.body.contentLength() > limit) throw IOException("npm 响应过大")
                    val buffer = ByteArray(32 * 1024)
                    var count = 0L
                    response.body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            count += read
                            if (count > limit) throw IOException("npm 响应过大")
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }
}
