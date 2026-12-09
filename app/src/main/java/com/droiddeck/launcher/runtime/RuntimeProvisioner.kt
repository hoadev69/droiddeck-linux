package com.droiddeck.launcher.runtime

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.core.ArchivePaths
import com.droiddeck.launcher.core.Downloader
import com.droiddeck.launcher.core.FileUtils
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

object RuntimeProvisioner {
    private const val TAG = "RuntimeProvisioner"
    private const val ROOTFS_CATALOG_URL =
        "https://raw.githubusercontent.com/Droid-Deck/DroidDeck-Components/main/linuxfs-ubuntu.json"
    private const val KDE_TAG = "desktop-kde-r3"
    private const val KDE_URL =
        "https://github.com/Droid-Deck/DroidDeck-Components/releases/download/desktop-kde-r3/desktop-kde.tar.zst"
    private const val KDE_SHA256 =
        "8b7142fcec8d86143ae39fc14ffc86907d30d9a5b5a45f49cb1b55109d6fc4eb"
    private const val L2S_PREFIX = ".l2s."

    private data class RootfsRelease(
        val version: String,
        val url: String,
        val sha256: String,
        val size: Long,
    )

    fun defaultRootfsDir(context: Context): File = File(context.filesDir, "linuxfs")

    fun isRootfsReady(rootfs: File): Boolean =
        File(rootfs, "usr/bin/env").exists() || File(rootfs, "bin/sh").exists()

    fun isKdeDesktopReady(rootfs: File): Boolean =
        File(rootfs, "usr/bin/kwin_wayland").exists() ||
            File(rootfs, "usr/bin/startplasma-wayland").exists()

    fun ensureRootfsAndDesktop(
        context: Context,
        rootfs: File = defaultRootfsDir(context),
        installKde: Boolean,
        onProgress: (stage: String, percent: Int) -> Unit,
        cancelled: () -> Boolean = { false },
    ): Result<Unit> {
        val token = Downloader.Cancellation(cancelled)
        try {
            if (!isRootfsReady(rootfs)) {
                installRootfs(context, rootfs, onProgress, token).getOrElse { return Result.failure(it) }
            }
            if (installKde && !isKdeDesktopReady(rootfs)) {
                installKdeDesktop(context, rootfs, onProgress, token).getOrElse { return Result.failure(it) }
            }
            onProgress("Ready", 100)
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private fun installRootfs(
        context: Context,
        rootfs: File,
        onProgress: (stage: String, percent: Int) -> Unit,
        cancelled: Downloader.Cancellation,
    ): Result<Unit> {
        onProgress("1/3 Đang lấy thông tin Rootfs...", 0)
        com.droiddeck.launcher.session.SessionState.installSource = "Droid-Deck/DroidDeck-Components (linuxfs-ubuntu)"
        com.droiddeck.launcher.session.SessionState.installDownloadedBytes = 0L
        com.droiddeck.launcher.session.SessionState.installTotalBytes = 0L
        val manifestJson = Downloader.downloadString(ROOTFS_CATALOG_URL, cancelled = cancelled)
            .getOrElse { return Result.failure(it) }
        val release = parseRootfsRelease(manifestJson)
            .getOrElse { return Result.failure(it) }

        val archiveName = "linuxfs-${release.version}-${release.sha256.take(12)}.tar.zst"
        val archiveFile = File(context.cacheDir, archiveName)

        Downloader.downloadFile(
            url = release.url,
            dest = archiveFile,
            resume = true,
            expectedSha256 = release.sha256,
            cancelled = cancelled,
        ) { downloaded, total ->
            val denom = if (total > 0L) total else release.size
            com.droiddeck.launcher.session.SessionState.installDownloadedBytes = downloaded
            com.droiddeck.launcher.session.SessionState.installTotalBytes = denom
            val pct = if (denom > 0L) ((downloaded * 100L) / denom).toInt().coerceIn(0, 100) else 0
            onProgress("1/3 Đang tải Linux Rootfs (${release.version})", pct)
        }.getOrElse { return Result.failure(it) }

        if (cancelled.isCancelled()) {
            return Result.failure(IOException("Provisioning cancelled"))
        }

        val parentDir = rootfs.parentFile ?: context.filesDir
        val staging = File(parentDir, "${rootfs.name}.new")
        val backup = File(parentDir, "${rootfs.name}.old")
        FileUtils.delete(staging)
        staging.mkdirs()

        extractTarZst(archiveFile, staging, "Extracting rootfs", onProgress, cancelled)
            .getOrElse {
                FileUtils.delete(staging)
                return Result.failure(it)
            }

        if (!FileUtils.writeString(File(staging, ".version"), release.version)) {
            FileUtils.delete(staging)
            return Result.failure(IOException("Failed to write rootfs .version"))
        }

        if (rootfs.exists()) {
            FileUtils.delete(backup)
            if (!rootfs.renameTo(backup)) {
                FileUtils.delete(staging)
                return Result.failure(IOException("Failed to move existing rootfs to ${backup.absolutePath}"))
            }
        }
        if (!staging.renameTo(rootfs)) {
            if (backup.exists() && !rootfs.exists()) {
                backup.renameTo(rootfs)
            }
            FileUtils.delete(staging)
            return Result.failure(IOException("Failed to activate staged rootfs at ${rootfs.absolutePath}"))
        }
        FileUtils.delete(backup)
        archiveFile.delete()
        return Result.success(Unit)
    }

    private fun installKdeDesktop(
        context: Context,
        rootfs: File,
        onProgress: (stage: String, percent: Int) -> Unit,
        cancelled: Downloader.Cancellation,
    ): Result<Unit> {
        val archiveFile = File(context.cacheDir, "$KDE_TAG.tar.zst")

        Downloader.downloadFile(
            url = KDE_URL,
            dest = archiveFile,
            resume = true,
            expectedSha256 = KDE_SHA256,
            cancelled = cancelled,
        ) { downloaded, total ->
            val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            onProgress("Downloading KDE desktop", pct)
        }.getOrElse { return Result.failure(it) }

        if (cancelled.isCancelled()) {
            return Result.failure(IOException("Provisioning cancelled"))
        }

        extractTarZst(archiveFile, rootfs, "Extracting KDE desktop", onProgress, cancelled)
            .getOrElse { return Result.failure(it) }

        FileUtils.writeString(File(rootfs, ".droiddeck-pkg-desktop-kde"), KDE_TAG)
        archiveFile.delete()
        return Result.success(Unit)
    }

    private fun parseRootfsRelease(json: String): Result<RootfsRelease> = runCatching {
        val obj = JSONObject(json)
        val version = obj.getString("version").trim()
        val url = obj.getString("url").trim()
        val sha256 = obj.getString("sha256").trim()
        val size = obj.optLong("size", -1L)
        require(version.isNotEmpty()) { "Missing rootfs version" }
        require(url.isNotEmpty()) { "Missing rootfs url" }
        require(sha256.length == 64) { "Invalid rootfs sha256" }
        RootfsRelease(version = version, url = url, sha256 = sha256, size = size)
    }

    private fun extractTarZst(
        archive: File,
        destination: File,
        stage: String,
        onProgress: (stage: String, percent: Int) -> Unit,
        cancelled: Downloader.Cancellation,
    ): Result<Unit> {
        destination.mkdirs()
        val totalBytes = archive.length().coerceAtLeast(1L)
        val symlinks = ArrayList<Pair<File, String>>()
        val hardlinks = ArrayList<Pair<File, File>>()
        val buffer = ByteArray(64 * 1024)
        var lastPct = -1

        try {
            CountingInputStream(FileInputStream(archive)).use { counting ->
                BufferedInputStream(counting, 64 * 1024).use { buffered ->
                    ZstdCompressorInputStream(buffered).use { zstd ->
                        TarArchiveInputStream(zstd).use { tar ->
                            while (true) {
                                if (cancelled.isCancelled()) {
                                    return Result.failure(IOException("Extraction cancelled"))
                                }
                                val entry: TarArchiveEntry = tar.nextEntry ?: break
                                val pct = ((counting.bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(stage, pct)
                                }

                                val entryName = entry.name
                                if (isUnsafePath(entryName)) continue

                                val file = resolveEntryFile(destination, entryName) ?: continue

                                when {
                                    entry.isDirectory -> {
                                        if (Files.isSymbolicLink(file.toPath())) {
                                            Files.deleteIfExists(file.toPath())
                                        }
                                        file.mkdirs()
                                        applyMode(file, entry.mode or 0b111_101_101, isDir = true)
                                    }

                                    entry.isSymbolicLink -> {
                                        symlinks.add(file to entry.linkName)
                                    }

                                    entry.isLink -> {
                                        if (!isUnsafePath(entry.linkName)) {
                                            val target = resolveEntryFile(destination, entry.linkName)
                                            if (target != null) {
                                                hardlinks.add(file to target)
                                            }
                                        }
                                    }

                                    entry.isFile -> {
                                        file.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
                                        if (Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                                            Files.deleteIfExists(file.toPath())
                                        }
                                        FileOutputStream(file).use { out ->
                                            while (true) {
                                                if (cancelled.isCancelled()) {
                                                    return Result.failure(IOException("Extraction cancelled"))
                                                }
                                                val n = tar.read(buffer)
                                                if (n < 0) break
                                                out.write(buffer, 0, n)
                                            }
                                        }
                                        applyMode(file, entry.mode, isDir = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for ((link, target) in hardlinks) {
                if (cancelled.isCancelled()) {
                    return Result.failure(IOException("Extraction cancelled"))
                }
                if (!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
                link.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
                Files.deleteIfExists(link.toPath())
                try {
                    Files.createLink(link.toPath(), target.toPath())
                } catch (e: Exception) {
                    if (!l2sLink(target, link, destination) && target.isFile) {
                        Files.copy(target.toPath(), link.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            }

            for ((link, linkTarget) in symlinks) {
                if (cancelled.isCancelled()) {
                    return Result.failure(IOException("Extraction cancelled"))
                }
                link.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
                try {
                    Files.deleteIfExists(link.toPath())
                    Files.createSymbolicLink(link.toPath(), Paths.get(linkTarget))
                } catch (e: IOException) {
                    Log.w(TAG, "symlink $link -> $linkTarget: ${e.message}")
                }
            }

            onProgress(stage, 100)
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(IOException("Failed extracting ${archive.name}: ${e.message}", e))
        }
    }

    private fun isUnsafePath(name: String): Boolean {
        if (name.isBlank()) return true
        val normalized = name.replace('\\', '/')
        if (normalized.startsWith("/")) return true
        for (segment in normalized.split('/')) {
            if (segment == "..") return true
        }
        return false
    }

    private fun resolveEntryFile(destination: File, name: String): File? {
        val path = Paths.get(name).normalize()
        val fileName = path.fileName?.toString() ?: return null
        if (fileName.isEmpty() || fileName == "." || fileName == "..") return null
        val parent = path.parent
        val dir = if (parent == null) {
            destination
        } else {
            ArchivePaths.inside(destination, parent.toString()) ?: return null
        }
        return ArchivePaths.inside(destination, File(dir, fileName).relativeTo(destination).path)
            ?: File(dir, fileName).takeIf {
                val base = destination.canonicalPath
                val parentCanonical = dir.canonicalPath
                parentCanonical == base || parentCanonical.startsWith("$base${File.separator}")
            }
    }

    private fun applyMode(file: File, mode: Int, isDir: Boolean = false) {
        val base = if (isDir) 0b111_101_101 else 0b110_100_100
        val perm = (mode and 0x1FF) or base
        if ((perm and 0b001_001_001) != 0) {
            file.setExecutable(true, false)
        }
        FileUtils.chmod(file, perm)
    }

    private fun l2sLink(target: File, link: File, root: File): Boolean {
        return try {
            val targetPath = target.toPath().toAbsolutePath().normalize()
            val linkPath = link.toPath().toAbsolutePath().normalize()
            val rootPath = root.toPath().toAbsolutePath().normalize()

            val intermediate: Path
            if (Files.isSymbolicLink(targetPath)) {
                val resolved = targetPath.parent.resolve(Files.readSymbolicLink(targetPath)).normalize()
                if (!resolved.startsWith(rootPath)) return false
                intermediate = resolved
            } else {
                val hash = shortSha256(targetPath.toString())
                val l2sName = "$L2S_PREFIX${target.name}.$hash"
                intermediate = targetPath.parent.resolve(l2sName)
                if (!Files.exists(intermediate, LinkOption.NOFOLLOW_LINKS)) {
                    Files.move(targetPath, intermediate, StandardCopyOption.REPLACE_EXISTING)
                }
                Files.deleteIfExists(targetPath)
                Files.createSymbolicLink(targetPath, Paths.get(l2sName))
            }

            val rel = linkPath.parent.relativize(intermediate)
            Files.deleteIfExists(linkPath)
            Files.createSymbolicLink(linkPath, rel)
            true
        } catch (e: Exception) {
            Log.w(TAG, "l2s link $link -> $target: ${e.message}")
            false
        }
    }

    private fun shortSha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.take(4).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
    }
}
