package com.droiddeck.launcher.runtime

import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

object RootShellExecutor {
    private const val TAG = "RootShellExecutor"

    private val SU_CANDIDATES = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/su/bin/su",
        "/vendor/bin/su",
    )

    data class ShellResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    ) {
        val success: Boolean get() = exitCode == 0
    }

    data class RootStatus(
        val granted: Boolean,
        val suPath: String?,
        val detail: String,
    )

    fun findSuBinary(): String {
        SU_CANDIDATES.firstOrNull { File(it).exists() }?.let { return it }
        return "su"
    }

    fun exec(command: String, timeoutMs: Long = 15_000L): ShellResult {
        val su = findSuBinary()
        return try {
            val process = ProcessBuilder(su, "-c", command).start()
            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()
            val outThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { r ->
                        stdoutBuilder.append(r.readText())
                    }
                }
            }.apply { start() }
            val errThread = Thread {
                runCatching {
                    process.errorStream.bufferedReader().use { r ->
                        stderrBuilder.append(r.readText())
                    }
                }
            }.apply { start() }

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(500)
                errThread.join(500)
                return ShellResult(-1, stdoutBuilder.toString().trim(), "Timeout after ${timeoutMs}ms")
            }
            outThread.join(1000)
            errThread.join(1000)
            ShellResult(
                exitCode = process.exitValue(),
                stdout = stdoutBuilder.toString().trim(),
                stderr = stderrBuilder.toString().trim(),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Root exec failed: $command", e)
            ShellResult(-1, "", e.message ?: e.toString())
        }
    }

    fun checkRootStatus(): RootStatus {
        val su = SU_CANDIDATES.firstOrNull { File(it).exists() }
        val res = exec("id", timeoutMs = 5_000L)
        return if (res.success && res.stdout.contains("uid=0")) {
            RootStatus(
                granted = true,
                suPath = su ?: "su",
                detail = res.stdout,
            )
        } else {
            val err = res.stderr.ifEmpty { res.stdout }.ifEmpty { "Không có quyền Root / KernelSU" }
            RootStatus(
                granted = false,
                suPath = su,
                detail = err,
            )
        }
    }

    fun disablePhantomProcessKiller(): ShellResult =
        exec("settings put global settings_enable_monitor_phantom_procs false && settings get global settings_enable_monitor_phantom_procs")

    fun isPhantomProcessKillerDisabled(): Boolean? {
        val res = exec("settings get global settings_enable_monitor_phantom_procs", timeoutMs = 4_000L)
        if (!res.success) return null
        return res.stdout.trim() == "false"
    }
}
