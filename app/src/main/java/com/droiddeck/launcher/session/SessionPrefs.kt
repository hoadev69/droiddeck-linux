package com.droiddeck.launcher.session

import android.content.Context
import android.content.SharedPreferences

object SessionPrefs {
    private const val PREFS_NAME = "droiddeck_chroot_prefs"

    const val DE_KDE = "kde"
    const val DE_XFCE4 = "xfce4"
    const val DE_LXQT = "lxqt"
    const val DE_CUSTOM = "custom"

    const val DEFAULT_ROOTFS_PATH = "/data/local/linux-desktop"
    const val DEFAULT_LINUX_USER = "user"
    const val DEFAULT_DE = DE_KDE
    const val DEFAULT_CUSTOM_DE_CMD = "startxfce4"
    const val DEFAULT_SHM_MB = 1024

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Theme & UI ---
    fun appTheme(context: Context): String = prefs(context).getString("appTheme", "deck") ?: "deck"
    fun setAppTheme(context: Context, theme: String) = prefs(context).edit().putString("appTheme", theme).apply()

    // --- Display & Compositor ---
    fun vsyncThread(context: Context): Boolean = prefs(context).getBoolean("vsyncThread", true)
    fun setVsyncThread(context: Context, on: Boolean) = prefs(context).edit().putBoolean("vsyncThread", on).apply()

    fun renderOnCommit(context: Context): Boolean = prefs(context).getBoolean("renderOnCommit", true)
    fun setRenderOnCommit(context: Context, on: Boolean) = prefs(context).edit().putBoolean("renderOnCommit", on).apply()

    fun blackFrameInsertion(context: Context): Boolean = prefs(context).getBoolean("blackFrameInsertion", false)
    fun setBlackFrameInsertion(context: Context, on: Boolean) = prefs(context).edit().putBoolean("blackFrameInsertion", on).apply()

    fun displayDriverFromAuto(context: Context): Boolean = prefs(context).getBoolean("displayDriverFromAuto", true)
    fun layerFrameRate(layerFpsLimit: Int, refreshHz: Float, @Suppress("UNUSED_PARAMETER") blackFrameInsertion: Boolean): Float =
        if (layerFpsLimit > 0) layerFpsLimit.toFloat() else refreshHz

    fun fpsLimit(context: Context): Int = prefs(context).getInt("fpsLimit", 0)
    fun setFpsLimit(context: Context, fps: Int) = prefs(context).edit().putInt("fpsLimit", fps).apply()

    fun resolutionWidth(context: Context): Int = prefs(context).getInt("resWidth", 0)
    fun resolutionHeight(context: Context): Int = prefs(context).getInt("resHeight", 0)
    fun setResolution(context: Context, w: Int, h: Int) =
        prefs(context).edit().putInt("resWidth", w).putInt("resHeight", h).apply()

    // --- Chroot Container ---
    fun isCustomRootfs(context: Context): Boolean =
        !prefs(context).getString("rootfsPath", null)?.trim().isNullOrEmpty()

    fun clearCustomRootfs(context: Context) {
        prefs(context).edit().remove("rootfsPath").apply()
    }

    fun rootfsPath(context: Context): String {
        val custom = prefs(context).getString("rootfsPath", null)?.trim()
        return if (custom.isNullOrEmpty()) {
            com.droiddeck.launcher.runtime.RuntimeProvisioner.defaultRootfsDir(context).absolutePath
        } else {
            custom
        }
    }

    fun setRootfsPath(context: Context, path: String) {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == com.droiddeck.launcher.runtime.RuntimeProvisioner.defaultRootfsDir(context).absolutePath) {
            clearCustomRootfs(context)
        } else {
            prefs(context).edit().putString("rootfsPath", trimmed).apply()
        }
    }

    fun linuxUser(context: Context): String =
        prefs(context).getString("linuxUser", DEFAULT_LINUX_USER)?.trim()?.ifEmpty { DEFAULT_LINUX_USER }
            ?: DEFAULT_LINUX_USER

    fun setLinuxUser(context: Context, user: String) =
        prefs(context).edit().putString("linuxUser", user.trim().ifEmpty { DEFAULT_LINUX_USER }).apply()

    fun desktopEnv(context: Context): String =
        prefs(context).getString("desktopEnv", DEFAULT_DE) ?: DEFAULT_DE

    fun setDesktopEnv(context: Context, de: String) =
        prefs(context).edit().putString("desktopEnv", de).apply()

    fun customDeCommand(context: Context): String =
        prefs(context).getString("customDeCommand", DEFAULT_CUSTOM_DE_CMD)?.trim()?.ifEmpty { DEFAULT_CUSTOM_DE_CMD }
            ?: DEFAULT_CUSTOM_DE_CMD

    fun setCustomDeCommand(context: Context, cmd: String) =
        prefs(context).edit().putString("customDeCommand", cmd.trim()).apply()

    fun autoBootOnLaunch(context: Context): Boolean = prefs(context).getBoolean("autoBootOnLaunch", false)
    fun setAutoBootOnLaunch(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("autoBootOnLaunch", on).apply()

    // --- Hardware & Graphics Optimization ---
    fun turnipZinkEnabled(context: Context): Boolean = prefs(context).getBoolean("turnipZinkEnabled", false)
    fun setTurnipZinkEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("turnipZinkEnabled", on).apply()

    fun shmSizeMb(context: Context): Int = prefs(context).getInt("shmSizeMb", DEFAULT_SHM_MB)
    fun setShmSizeMb(context: Context, mb: Int) =
        prefs(context).edit().putInt("shmSizeMb", mb.coerceIn(512, 4096)).apply()

    fun mitShmEnabled(context: Context): Boolean = prefs(context).getBoolean("mitShmEnabled", true)
    fun setMitShmEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("mitShmEnabled", on).apply()

    fun audioUnixSocketEnabled(context: Context): Boolean = prefs(context).getBoolean("audioUnixSocketEnabled", true)
    fun setAudioUnixSocketEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("audioUnixSocketEnabled", on).apply()
}
