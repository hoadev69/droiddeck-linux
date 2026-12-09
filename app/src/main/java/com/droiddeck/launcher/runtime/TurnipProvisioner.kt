package com.droiddeck.launcher.runtime

import android.content.Context
import com.droiddeck.launcher.core.ArchivePaths
import com.droiddeck.launcher.core.Downloader
import com.droiddeck.launcher.core.FileUtils
import com.droiddeck.launcher.core.Hashes
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object TurnipProvisioner {
    private const val RELEASES_URL =
        "https://api.github.com/repos/Droid-Deck/Drivers-CI/releases?per_page=15"
    private val ASSET_NAME_REGEX = Regex("DD-Turnip-v.*\\.zip")

    private data class TurnipAsset(
        val name: String,
        val url: String,
        val sha256: String,
        val size: Long,
    )

    fun androidDriverDir(context: Context): File =
        File(context.filesDir, "graphics_driver/turnip")

    fun linuxVulkanDir(context: Context): File =
        File(context.filesDir, "linux_vulkan_drivers/turnip")

    fun isInstalled(context: Context): Boolean =
        File(androidDriverDir(context), "meta.json").isFile &&
            File(linuxVulkanDir(context), "icd.json").isFile

    fun androidLibraryName(context: Context): String? {
        val metaFile = File(androidDriverDir(context), "meta.json")
        if (!metaFile.isFile) return null
        val content = FileUtils.readString(metaFile) ?: return null
        return runCatching {
            JSONObject(content).optString("libraryName").trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun androidDriverPath(context: Context): String? {
        val dir = androidDriverDir(context)
        val libName = androidLibraryName(context) ?: return null
        if (!File(dir, libName).isFile) return null
        return "${dir.absolutePath}/"
    }

    fun ensureTurnip(
        context: Context,
        onProgress: (stage: String, percent: Int) -> Unit,
        cancelled: () -> Boolean = { false },
    ): Result<Unit> {
        if (isInstalled(context)) {
            onProgress("Turnip driver ready", 100)
            return Result.success(Unit)
        }

        val token = Downloader.Cancellation(cancelled)
        onProgress("Fetching Turnip releases", 0)
        val releasesJson = Downloader.downloadString(
            url = RELEASES_URL,
            headers = mapOf("Accept" to "application/vnd.github+json"),
            cancelled = token,
        ).getOrElse { return Result.failure(it) }

        val asset = findLatestAsset(releasesJson)
            ?: return Result.failure(IOException("No matching DD-Turnip release asset with SHA-256 found"))

        val zipFile = File(context.cacheDir, asset.name)
        com.droiddeck.launcher.session.SessionState.installSource = "Droid-Deck/Drivers-CI (${asset.name})"
        Downloader.downloadFile(
            url = asset.url,
            dest = zipFile,
            resume = true,
            expectedSha256 = asset.sha256,
            cancelled = token,
        ) { downloaded, total ->
            val denom = if (total > 0L) total else asset.size
            com.droiddeck.launcher.session.SessionState.installDownloadedBytes = downloaded
            com.droiddeck.launcher.session.SessionState.installTotalBytes = denom
            val pct = if (denom > 0L) ((downloaded * 100L) / denom).toInt().coerceIn(0, 100) else 0
            onProgress("3/3 Đang tải Turnip GPU Driver", pct)
        }.getOrElse { return Result.failure(it) }

        if (token.isCancelled()) {
            return Result.failure(IOException("Turnip provisioning cancelled"))
        }

        onProgress("Extracting Turnip driver", 0)
        extractBundle(context, zipFile).getOrElse { return Result.failure(it) }

        if (!isInstalled(context)) {
            return Result.failure(IOException("Turnip driver extraction incomplete: missing meta.json or icd.json"))
        }

        zipFile.delete()
        onProgress("Turnip driver ready", 100)
        return Result.success(Unit)
    }

    private fun findLatestAsset(releasesJson: String): TurnipAsset? {
        val releases = runCatching { JSONArray(releasesJson) }.getOrNull() ?: return null
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            val assets = release.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name")
                if (!ASSET_NAME_REGEX.matches(name)) continue
                val sha256 = Hashes.githubSha256(asset.optString("digest", "")) ?: continue
                val url = asset.optString("browser_download_url")
                if (url.isBlank()) continue
                val size = asset.optLong("size", -1L)
                return TurnipAsset(name = name, url = url, sha256 = sha256, size = size)
            }
        }
        return null
    }

    private fun extractBundle(context: Context, zipFile: File): Result<Unit> = runCatching {
        val androidDir = androidDriverDir(context)
        val linuxDir = linuxVulkanDir(context)
        FileUtils.delete(androidDir)
        FileUtils.delete(linuxDir)
        androidDir.mkdirs()
        linuxDir.mkdirs()

        ZipFile(zipFile).use { zip ->
            val manifestEntry = zip.getEntry("manifest.json")
            val manifestPaths = if (manifestEntry != null) parseManifestPaths(zip, manifestEntry) else null

            if (manifestPaths != null) {
                val (androidPrefix, linuxPrefix) = manifestPaths
                extractSubtree(zip, androidPrefix, androidDir)
                extractSubtree(zip, linuxPrefix, linuxDir)
            } else {
                extractFallback(zip, androidDir, linuxDir)
            }
        }
        ensureLinuxIcdJson(linuxDir)
    }

    private fun ensureLinuxIcdJson(linuxDir: File) {
        val icdFile = File(linuxDir, "icd.json")
        if (icdFile.isFile) return
        val soFile = linuxDir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".so") } ?: return
        val icd = JSONObject()
            .put("file_format_version", "1.0.0")
            .put(
                "ICD",
                JSONObject()
                    .put("library_path", "/usr/share/droiddeck-vulkan/${soFile.name}")
                    .put("api_version", "1.3.0"),
            )
        icdFile.writeText(icd.toString(2))
    }

    private fun parseManifestPaths(zip: ZipFile, entry: ZipEntry): Pair<String, String>? {
        val text = zip.getInputStream(entry).use {
            String(it.readBytes(), StandardCharsets.UTF_8)
        }
        return runCatching {
            val drivers = JSONObject(text).optJSONObject("drivers") ?: return null
            val androidPath = drivers.optJSONObject("android")?.optString("path")?.trim()?.trim('/')
                ?.takeIf { it.isNotEmpty() } ?: return null
            val linuxPath = drivers.optJSONObject("linux")?.optString("path")?.trim()?.trim('/')
                ?.takeIf { it.isNotEmpty() } ?: return null
            androidPath to linuxPath
        }.getOrNull()
    }

    private fun extractSubtree(zip: ZipFile, prefix: String, destDir: File) {
        val cleanPrefix = prefix.trim('/')
        val prefixSlash = if (cleanPrefix.isEmpty()) "" else "$cleanPrefix/"
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            val name = entry.name.replace('\\', '/').trimStart('/')
            val rel = when {
                prefixSlash.isEmpty() -> name
                name.startsWith(prefixSlash) -> name.removePrefix(prefixSlash)
                else -> continue
            }
            if (rel.isEmpty() || isUnsafePath(rel)) continue
            val outFile = ArchivePaths.inside(destDir, rel) ?: continue
            writeZipEntry(zip, entry, outFile)
        }
    }

    private fun extractFallback(zip: ZipFile, androidDir: File, linuxDir: File) {
        val allEntries = zip.entries().toList().filter { !it.isDirectory && !isUnsafePath(it.name) }
        val metaParent = allEntries
            .firstOrNull { File(it.name).name == "meta.json" }
            ?.let { parentPrefix(it.name) }
        val icdParent = allEntries
            .firstOrNull { File(it.name).name == "icd.json" }
            ?.let { parentPrefix(it.name) }

        if (metaParent != null && icdParent != null && metaParent != icdParent) {
            extractSubtree(zip, metaParent, androidDir)
            extractSubtree(zip, icdParent, linuxDir)
            return
        }

        for (entry in allEntries) {
            val baseName = File(entry.name).name
            if (baseName.isEmpty() || baseName == "." || baseName == "..") continue
            if (baseName == "meta.json" || baseName.endsWith(".so")) {
                ArchivePaths.inside(androidDir, baseName)?.let { writeZipEntry(zip, entry, it) }
            }
            if (baseName == "icd.json" || baseName.endsWith(".so")) {
                ArchivePaths.inside(linuxDir, baseName)?.let { writeZipEntry(zip, entry, it) }
            }
        }
    }

    private fun parentPrefix(entryName: String): String {
        val normalized = entryName.replace('\\', '/').trim('/')
        val idx = normalized.lastIndexOf('/')
        return if (idx <= 0) "" else normalized.substring(0, idx)
    }

    private fun writeZipEntry(zip: ZipFile, entry: ZipEntry, outFile: File) {
        outFile.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        zip.getInputStream(entry).use { input ->
            FileOutputStream(outFile).use { output ->
                FileUtils.copy(input, output)
            }
        }
        if (outFile.name.endsWith(".so")) {
            outFile.setExecutable(true, false)
        }
    }

    private fun isUnsafePath(name: String): Boolean {
        if (name.isBlank()) return true
        val normalized = name.replace('\\', '/')
        if (normalized.startsWith("/")) return true
        return normalized.split('/').any { it == ".." }
    }
}
