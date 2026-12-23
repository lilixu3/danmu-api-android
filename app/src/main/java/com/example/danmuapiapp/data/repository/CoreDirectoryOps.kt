package com.example.danmuapiapp.data.repository

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID

internal fun copyDirectoryOrThrow(
    sourceDir: File,
    targetDir: File,
    copyBlock: (File, File) -> Boolean = { src, dst -> src.copyRecursively(dst, overwrite = true) },
    cleanupBlock: (File) -> Boolean = { dir -> dir.deleteRecursively() }
) {
    val copied = copyBlock(sourceDir, targetDir)
    if (!copied) {
        runCatching { if (targetDir.exists()) targetDir.deleteRecursively() }
        throw IOException("复制目录失败: ${sourceDir.absolutePath} -> ${targetDir.absolutePath}")
    }
    if (!cleanupBlock(sourceDir)) {
        throw IOException("无法清理目录: ${sourceDir.absolutePath}")
    }
}

// Keep extraction and activation on the same filesystem, including custom Download directories.
internal inline fun <T> withDependencyStagingDirectory(coreDir: File, install: (File) -> T): T {
    val directory = File(coreDir, ".dependencies-staging-${UUID.randomUUID()}")
    if (!directory.mkdir()) throw IOException("无法创建依赖解压目录：$directory")
    val cleanup = Closeable {
        if (!directory.deleteRecursively()) throw IOException("无法清理解压目录：$directory")
    }
    return cleanup.use { install(directory) }
}

// The trial runs against the exact module resolution layout that the candidate will use.
// Restore its previous files if the trial fails or is cancelled, so a manual retry starts clean.
internal suspend fun installAndProbeDependencies(
    candidate: File,
    prepare: suspend (File) -> Unit,
    probe: suspend () -> Unit
) {
    withDependencyStagingDirectory(candidate) { overlay ->
        candidate.resolve("package.json").copyTo(overlay.resolve("package.json"))
        prepare(overlay)
        replaceInstalledCoreDependencies(overlay, candidate) { probe() }
    }
}

internal inline fun replaceInstalledCoreDependencies(
    stagingCoreDir: File,
    installedCoreDir: File,
    afterInstall: () -> Unit = {},
    verifyInstalled: () -> Unit
) {
    val stagedNodeModules = File(stagingCoreDir, "node_modules")
    if (!stagedNodeModules.isDirectory) {
        throw IOException("待安装依赖缺少 node_modules 目录")
    }
    if (!installedCoreDir.isDirectory) {
        throw IOException("当前核心目录不存在")
    }

    val targetNodeModules = File(installedCoreDir, "node_modules")
    val backupNodeModules = File(
        installedCoreDir,
        ".node_modules-backup-${UUID.randomUUID()}"
    )
    val metadataNames = listOf(
        NpmDependencyInstaller.RECEIPT,
        RuntimeDependencyPackProtocol.INSTALLED_MANIFEST_FILE,
        LocalRuntimeDependencyArchiveImporter.LOCAL_IMPORT_AUDIT_FILE,
        RuntimeDependencyPackProtocol.LEGACY_INSTALLED_LOCK_FILE
    )
    val previousMetadata = metadataNames.associateWith { name ->
        File(installedCoreDir, name).takeIf { it.isFile }?.readBytes()
    }

    var originalMoved = false
    var installed = false
    try {
        if (targetNodeModules.exists()) {
            moveDirectory(targetNodeModules, backupNodeModules)
            originalMoved = true
        }
        moveDirectory(stagedNodeModules, targetNodeModules)
        installed = true

        metadataNames.forEach { name ->
            val target = File(installedCoreDir, name)
            if (target.exists() && !target.delete()) throw IOException("无法替换依赖记录：$target")
            val stagedMetadata = File(stagingCoreDir, name)
            if (stagedMetadata.isFile) {
                stagedMetadata.copyTo(target)
            }
        }
        verifyInstalled()
        afterInstall()
    } catch (error: Exception) {
        if (installed) runCatching { targetNodeModules.deleteRecursively() }
        if (originalMoved && backupNodeModules.exists()) {
            runCatching { moveDirectory(backupNodeModules, targetNodeModules) }
                .onFailure(error::addSuppressed)
        }
        if (installed) {
            previousMetadata.forEach { (name, bytes) ->
                val target = File(installedCoreDir, name)
                runCatching {
                    if (bytes != null) target.writeBytes(bytes)
                    else if (target.exists() && !target.delete()) throw IOException("无法撤销依赖记录：$target")
                }.onFailure(error::addSuppressed)
            }
        }
        throw error
    }
    if (originalMoved && !backupNodeModules.deleteRecursively()) {
        throw IOException("新依赖已安装，但旧依赖目录清理失败：$backupNodeModules")
    }
}

internal fun cleanupStaleCoreDirectories(
    projectDir: File,
    activeBackupPath: String?,
    now: Long = System.currentTimeMillis()
) {
    if (!projectDir.isDirectory) return
    val candidates = buildList {
        addAll(projectDir.listFiles().orEmpty().filter { it.isDirectory })
        projectDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("danmu_api_") }
            .forEach { coreDir -> addAll(coreDir.listFiles().orEmpty().filter { it.isDirectory }) }
    }
    candidates.distinctBy { it.absolutePath }.forEach { directory ->
        if (activeBackupPath != null &&
            runCatching { directory.canonicalPath }.getOrNull() == activeBackupPath
        ) return@forEach
        if (!CoreArtifactPolicy.isKnownArtifact(directory.name)) return@forEach
        val marker = CoreArtifactPolicy.markerFile(directory)
        if (CoreArtifactPolicy.isExpired(
                CoreArtifactPolicy.markerCreatedAt(directory),
                now,
                hasMarker = marker.isFile
            )
        ) {
            runCatching { directory.deleteRecursively() }
        }
    }
}

private fun moveDirectory(source: File, target: File) {
    if (!source.renameTo(target)) {
        throw IOException("无法移动核心依赖目录：$source -> $target")
    }
}
