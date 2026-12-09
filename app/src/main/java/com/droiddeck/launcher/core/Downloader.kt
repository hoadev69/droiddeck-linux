package com.droiddeck.launcher.core

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object Downloader {
    private const val TAG = "Downloader"
    private const val TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 8
    private const val HTTP_RANGE_NOT_SATISFIABLE = 416
    private const val USER_AGENT = "DroidDeck/1.0"
    private val SHA256_REGEX = Regex("(?i)[0-9a-f]{64}")

    private val cancelExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "download-cancel").apply { isDaemon = true }
    }

    class Cancellation(private val external: (() -> Boolean)? = null) {
        private val cancelled = AtomicBoolean(false)
        private val connection = AtomicReference<HttpURLConnection?>()
        private val input = AtomicReference<InputStream?>()

        fun cancel() {
            cancelled.set(true)
            connection.get()?.let { conn ->
                cancelExecutor.execute {
                    try {
                        conn.disconnect()
                    } catch (_: RuntimeException) {
                    }
                }
            }
            input.get()?.let { stream ->
                cancelExecutor.execute {
                    try {
                        stream.close()
                    } catch (_: IOException) {
                    } catch (_: IllegalStateException) {
                    }
                }
            }
        }

        fun isCancelled(): Boolean = cancelled.get() || (external?.invoke() == true)

        internal fun attach(conn: HttpURLConnection) {
            connection.set(conn)
            if (isCancelled()) {
                cancelExecutor.execute {
                    try {
                        conn.disconnect()
                    } catch (_: RuntimeException) {
                    }
                }
            }
        }

        internal fun detach(conn: HttpURLConnection) {
            connection.compareAndSet(conn, null)
        }

        internal fun attach(stream: InputStream) {
            input.set(stream)
            if (isCancelled()) {
                cancelExecutor.execute {
                    try {
                        stream.close()
                    } catch (_: IOException) {
                    } catch (_: IllegalStateException) {
                    }
                }
            }
        }

        internal fun detach(stream: InputStream) {
            input.compareAndSet(stream, null)
        }
    }

    fun downloadString(
        url: String,
        headers: Map<String, String> = emptyMap(),
        cancelled: Cancellation? = null,
    ): Result<String> {
        if (cancelled?.isCancelled() == true) {
            return Result.failure(IOException("Download cancelled"))
        }
        var currentUrl = url
        for (hop in 0..MAX_REDIRECTS) {
            if (cancelled?.isCancelled() == true) {
                return Result.failure(IOException("Download cancelled"))
            }
            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(currentUrl, headers)
                cancelled?.attach(conn)
                val code = conn.responseCode
                if (isRedirect(code)) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank()) {
                        return Result.failure(IOException("Redirect $code without Location from $currentUrl"))
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    return Result.failure(IOException("HTTP $code from $currentUrl"))
                }
                conn.inputStream.use { raw ->
                    cancelled?.attach(raw)
                    try {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            if (cancelled?.isCancelled() == true) {
                                return Result.failure(IOException("Download cancelled"))
                            }
                            val n = raw.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        return Result.success(out.toString(StandardCharsets.UTF_8.name()))
                    } finally {
                        cancelled?.detach(raw)
                    }
                }
            } catch (e: Exception) {
                if (cancelled?.isCancelled() == true) {
                    return Result.failure(IOException("Download cancelled", e))
                }
                return Result.failure(IOException("Failed fetching $currentUrl: ${e.message}", e))
            } finally {
                if (conn != null) {
                    cancelled?.detach(conn)
                    conn.disconnect()
                }
            }
        }
        return Result.failure(IOException("Too many redirects from $url"))
    }

    fun downloadFile(
        url: String,
        dest: File,
        resume: Boolean = true,
        expectedSha256: String? = null,
        cancelled: Cancellation? = null,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): Result<File> {
        if (expectedSha256 != null && !expectedSha256.matches(SHA256_REGEX)) {
            return Result.failure(IllegalArgumentException("Expected SHA-256 must be 64 hex characters"))
        }
        if (cancelled?.isCancelled() == true) {
            return Result.failure(IOException("Download cancelled"))
        }

        val resumePropsFile = resumePropertiesFile(dest)
        dest.parentFile?.mkdirs()

        if (expectedSha256 != null && dest.isFile) {
            val actual = runCatching { Hashes.sha256(dest) }.getOrNull()
            if (actual != null && actual.equals(expectedSha256, ignoreCase = true)) {
                resumePropsFile.delete()
                val size = dest.length()
                onProgress?.invoke(size, size)
                return Result.success(dest)
            }
        }

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val result = downloadOnce(url, dest, resumePropsFile, resume, expectedSha256, cancelled, onProgress)
            if (result.isSuccess) return result
            val err = result.exceptionOrNull()
            if (err is RangeRestartException && attempt < 2) {
                dest.delete()
                resumePropsFile.delete()
                continue
            }
            return result
        }
        return Result.failure(IOException("Download failed for $url"))
    }

    private class RangeRestartException : IOException("Range restart required")

    private fun downloadOnce(
        url: String,
        dest: File,
        resumePropsFile: File,
        resume: Boolean,
        expectedSha256: String?,
        cancelled: Cancellation?,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)?,
    ): Result<File> {
        var haveBytes = 0L
        var savedEtag: String? = null

        if (resume && dest.isFile && dest.length() > 0L && resumePropsFile.isFile) {
            val props = loadProperties(resumePropsFile)
            val savedUrl = props.getProperty("url")
            val savedSha = props.getProperty("sha256")
            val shaCompatible = savedSha.isNullOrEmpty() ||
                expectedSha256 == null ||
                savedSha.equals(expectedSha256, ignoreCase = true)
            if (savedUrl == url && shaCompatible) {
                haveBytes = dest.length()
                savedEtag = props.getProperty("etag")?.takeIf { isStrongEtag(it) }
            } else {
                dest.delete()
                resumePropsFile.delete()
            }
        } else if (!resume || !dest.isFile) {
            if (!resume) dest.delete()
            resumePropsFile.delete()
        }

        val headers = LinkedHashMap<String, String>()
        if (haveBytes > 0L) {
            headers["Range"] = "bytes=$haveBytes-"
            if (!savedEtag.isNullOrEmpty()) {
                headers["If-Range"] = savedEtag
            }
        }

        var currentUrl = url
        for (hop in 0..MAX_REDIRECTS) {
            if (cancelled?.isCancelled() == true) {
                return Result.failure(IOException("Download cancelled"))
            }
            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(currentUrl, headers)
                cancelled?.attach(conn)
                val code = conn.responseCode
                if (isRedirect(code)) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank()) {
                        return Result.failure(IOException("Redirect $code without Location from $currentUrl"))
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }

                if (code == HTTP_RANGE_NOT_SATISFIABLE) {
                    if (expectedSha256 != null && dest.isFile) {
                        val actual = runCatching { Hashes.sha256(dest) }.getOrNull()
                        if (actual != null && actual.equals(expectedSha256, ignoreCase = true)) {
                            resumePropsFile.delete()
                            val size = dest.length()
                            onProgress?.invoke(size, size)
                            return Result.success(dest)
                        }
                    }
                    return Result.failure(RangeRestartException())
                }

                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    return Result.failure(IOException("HTTP $code from $currentUrl"))
                }

                val append = code == HttpURLConnection.HTTP_PARTIAL && haveBytes > 0L
                val existingBytes = if (append) haveBytes else 0L
                val contentLength = conn.contentLengthLong
                val totalBytes = parseTotalBytes(conn, existingBytes, contentLength)

                val etag = conn.getHeaderField("ETag")?.takeIf { isStrongEtag(it) }
                saveProperties(resumePropsFile, url, etag, expectedSha256)

                var downloaded = existingBytes
                onProgress?.invoke(downloaded, totalBytes)

                conn.inputStream.use { raw ->
                    cancelled?.attach(raw)
                    try {
                        BufferedInputStream(raw, 64 * 1024).use { input ->
                            FileOutputStream(dest, append).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var lastReported = downloaded
                                while (true) {
                                    if (cancelled?.isCancelled() == true) {
                                        return Result.failure(IOException("Download cancelled"))
                                    }
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    downloaded += n
                                    if (downloaded - lastReported >= 128 * 1024 ||
                                        (totalBytes > 0L && downloaded >= totalBytes)
                                    ) {
                                        lastReported = downloaded
                                        onProgress?.invoke(downloaded, totalBytes)
                                    }
                                }
                                output.flush()
                            }
                        }
                    } finally {
                        cancelled?.detach(raw)
                    }
                }
                onProgress?.invoke(downloaded, if (totalBytes > 0L) totalBytes else downloaded)

                if (expectedSha256 != null) {
                    val actual = Hashes.sha256(dest)
                    if (!actual.equals(expectedSha256, ignoreCase = true)) {
                        dest.delete()
                        resumePropsFile.delete()
                        return Result.failure(
                            IOException("SHA-256 mismatch for ${dest.name}: expected $expectedSha256, got $actual")
                        )
                    }
                }

                resumePropsFile.delete()
                return Result.success(dest)
            } catch (e: Exception) {
                if (cancelled?.isCancelled() == true) {
                    return Result.failure(IOException("Download cancelled", e))
                }
                Log.w(TAG, "download failed for $currentUrl", e)
                return Result.failure(IOException("Download failed: ${e.message}", e))
            } finally {
                if (conn != null) {
                    cancelled?.detach(conn)
                    conn.disconnect()
                }
            }
        }
        return Result.failure(IOException("Too many redirects from $url"))
    }

    private fun openConnection(url: String, headers: Map<String, String>): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", USER_AGENT)
            for ((k, v) in headers) {
                setRequestProperty(k, v)
            }
        }
        conn.connect()
        return conn
    }

    private fun isRedirect(code: Int): Boolean =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 ||
            code == 308

    private fun parseTotalBytes(
        conn: HttpURLConnection,
        existingBytes: Long,
        contentLength: Long,
    ): Long {
        val contentRange = conn.getHeaderField("Content-Range")
        if (!contentRange.isNullOrBlank()) {
            val slash = contentRange.lastIndexOf('/')
            if (slash >= 0 && slash + 1 < contentRange.length) {
                contentRange.substring(slash + 1).trim().toLongOrNull()?.let { return it }
            }
        }
        return if (contentLength >= 0L) existingBytes + contentLength else -1L
    }

    private fun isStrongEtag(etag: String): Boolean {
        val trimmed = etag.trim()
        return trimmed.isNotEmpty() && !trimmed.startsWith("W/", ignoreCase = false)
    }

    private fun resumePropertiesFile(dest: File): File =
        File(dest.parentFile, "${dest.name}.resume.properties")

    private fun loadProperties(file: File): Properties = Properties().apply {
        runCatching {
            FileInputStream(file).use { load(it) }
        }
    }

    private fun saveProperties(
        file: File,
        url: String,
        etag: String?,
        sha256: String?,
    ) {
        val props = Properties().apply {
            setProperty("url", url)
            if (!etag.isNullOrEmpty()) setProperty("etag", etag)
            if (!sha256.isNullOrEmpty()) setProperty("sha256", sha256)
        }
        runCatching {
            FileOutputStream(file).use { props.store(it, null) }
        }
    }
}
