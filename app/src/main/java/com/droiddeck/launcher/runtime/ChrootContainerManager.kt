package com.droiddeck.launcher.runtime

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionState
import java.io.File

object ChrootContainerManager {
    private const val TAG = "ChrootContainerMgr"
    private const val IMG_MOUNT_DIR = "/data/local/tmp/droiddeck-rootfs-mnt"

    @Volatile
    var activeRootfsMount: String? = null
        private set

    @Volatile
    var activeProcess: Process? = null
        private set

    data class MountInspection(
        val rootStatus: RootShellExecutor.RootStatus,
        val configuredPath: String,
        val targetExists: Boolean,
        val isImageFile: Boolean,
        val activeMounts: List<String>,
    )

    private fun shellQuote(arg: String): String =
        "'" + arg.replace("'", "'\"'\"'") + "'"

    private fun workDir(context: Context): File =
        File(context.noBackupFilesDir, "chroot-runtime").apply { mkdirs() }

    private fun resolveDeCommand(context: Context): String = when (SessionPrefs.desktopEnv(context)) {
        SessionPrefs.DE_KDE ->
            "if command -v startplasma-wayland >/dev/null 2>&1; then exec dbus-run-session startplasma-wayland; elif command -v kwin_wayland >/dev/null 2>&1; then exec kwin_wayland --xwayland; else exec startxfce4; fi"
        SessionPrefs.DE_LXQT -> "if command -v dbus-launch >/dev/null 2>&1; then exec dbus-launch --exit-with-session startlxqt; else exec startlxqt; fi"
        SessionPrefs.DE_CUSTOM -> SessionPrefs.customDeCommand(context)
        else -> "if command -v dbus-launch >/dev/null 2>&1; then exec dbus-launch --exit-with-session startxfce4; else exec startxfce4; fi"
    }

    private fun buildGuestEnvironment(context: Context): String {
        val user = SessionPrefs.linuxUser(context)
        val home = if (user == "root") "/root" else "/home/$user"
        val env = linkedMapOf(
            "HOME" to home,
            "USER" to user,
            "LOGNAME" to user,
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM" to "xterm-256color",
            "XDG_RUNTIME_DIR" to "/tmp/droiddeck-runtime",
            "WAYLAND_DISPLAY" to SessionState.waylandDisplay,
            "DISPLAY" to ":0",
        )
        if (SessionPrefs.audioUnixSocketEnabled(context)) {
            env["PULSE_SERVER"] = "unix:/tmp/droiddeck-pulse/PS0"
        }
        if (SessionPrefs.turnipZinkEnabled(context)) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
            env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            env["MESA_GLSL_VERSION_OVERRIDE"] = "460"
            if (TurnipProvisioner.isInstalled(context) &&
                File(TurnipProvisioner.linuxVulkanDir(context), "icd.json").isFile
            ) {
                env["VK_ICD_FILENAMES"] = "/usr/share/droiddeck-vulkan/icd.json"
            }
        }
        if (!SessionPrefs.mitShmEnabled(context)) {
            env["QT_X11_NO_MITSHM"] = "1"
            env["GDK_SHM_DISABLE"] = "1"
        }
        return env.entries.joinToString(" ") { (k, v) -> "$k=${shellQuote(v)}" }
    }

    private fun writeStartScript(
        context: Context,
        configuredPath: String,
        runtimeDir: File,
        pulseDir: File?,
    ): File {
        val shmMb = SessionPrefs.shmSizeMb(context)
        val user = SessionPrefs.linuxUser(context)
        val deCmd = resolveDeCommand(context)
        val guestEnv = buildGuestEnvironment(context)
        val turnip = SessionPrefs.turnipZinkEnabled(context)
        val vulkanDir = if (turnip && TurnipProvisioner.isInstalled(context)) {
            TurnipProvisioner.linuxVulkanDir(context).absolutePath
        } else {
            ""
        }
        val waylandName = SessionState.waylandDisplay

        val script = File(workDir(context), "chroot-start.sh")
        script.writeText(
            """
            #!/system/bin/sh
            set -e
            TARGET=${shellQuote(configuredPath)}
            RUNTIME_DIR=${shellQuote(runtimeDir.absolutePath)}
            PULSE_DIR=${shellQuote(pulseDir?.absolutePath ?: "")}
            VULKAN_DIR=${shellQuote(vulkanDir)}
            IMG_MNT=${shellQuote(IMG_MOUNT_DIR)}
            SHM_MB=$shmMb
            LINUX_USER=${shellQuote(user)}
            WAYLAND_NAME=${shellQuote(waylandName)}

            is_mounted() {
                grep -qF " ${'$'}1 " /proc/mounts 2>/dev/null
            }

            mount -o remount,dev,suid /data 2>/dev/null || true

            ROOTFS="${'$'}TARGET"
            if [ -f "${'$'}TARGET" ]; then
                mkdir -p "${'$'}IMG_MNT"
                if ! is_mounted "${'$'}IMG_MNT"; then
                    mount -o loop,rw,suid,dev "${'$'}TARGET" "${'$'}IMG_MNT"
                fi
                ROOTFS="${'$'}IMG_MNT"
            elif [ ! -d "${'$'}TARGET" ]; then
                echo "ERR: Rootfs path not found: ${'$'}TARGET" >&2
                exit 2
            fi

            ${if (turnip) "chmod 666 /dev/kgsl-3d0 2>/dev/null || true" else ""}

            # Wait up to 5s for Wayland compositor socket and open permissions for non-root chroot user
            i=0
            while [ ! -S "${'$'}RUNTIME_DIR/${'$'}WAYLAND_NAME" ] && [ "${'$'}i" -lt 50 ]; do
                sleep 0.1
                i=${'$'}((i + 1))
            done
            chmod 0777 "${'$'}RUNTIME_DIR" 2>/dev/null || true
            chmod 0777 "${'$'}RUNTIME_DIR/${'$'}WAYLAND_NAME" 2>/dev/null || true
            if [ -n "${'$'}PULSE_DIR" ] && [ -d "${'$'}PULSE_DIR" ]; then
                chmod 0777 "${'$'}PULSE_DIR" 2>/dev/null || true
                chmod 0777 "${'$'}PULSE_DIR/PS0" 2>/dev/null || true
            fi

            mkdir -p "${'$'}ROOTFS/proc" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/dev" "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/tmp/droiddeck-runtime" "${'$'}ROOTFS/tmp/.X11-unix"
            chmod 1777 "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/tmp/.X11-unix" 2>/dev/null || true

            is_mounted "${'$'}ROOTFS/proc" || mount -t proc proc "${'$'}ROOTFS/proc"
            is_mounted "${'$'}ROOTFS/sys" || mount -t sysfs sysfs "${'$'}ROOTFS/sys"
            is_mounted "${'$'}ROOTFS/dev" || mount --bind /dev "${'$'}ROOTFS/dev"
            is_mounted "${'$'}ROOTFS/dev/pts" || mount -t devpts -o gid=5,mode=620 devpts "${'$'}ROOTFS/dev/pts" 2>/dev/null || mount --bind /dev/pts "${'$'}ROOTFS/dev/pts"
            is_mounted "${'$'}ROOTFS/dev/shm" || mount -t tmpfs -o "size=${'$'}{SHM_MB}M,mode=1777" tmpfs "${'$'}ROOTFS/dev/shm"
            is_mounted "${'$'}ROOTFS/tmp/droiddeck-runtime" || mount --bind "${'$'}RUNTIME_DIR" "${'$'}ROOTFS/tmp/droiddeck-runtime"
            if [ -n "${'$'}PULSE_DIR" ] && [ -d "${'$'}PULSE_DIR" ]; then
                mkdir -p "${'$'}ROOTFS/tmp/droiddeck-pulse"
                is_mounted "${'$'}ROOTFS/tmp/droiddeck-pulse" || mount --bind "${'$'}PULSE_DIR" "${'$'}ROOTFS/tmp/droiddeck-pulse"
            fi
            if [ -n "${'$'}VULKAN_DIR" ] && [ -d "${'$'}VULKAN_DIR" ]; then
                mkdir -p "${'$'}ROOTFS/usr/share/droiddeck-vulkan"
                is_mounted "${'$'}ROOTFS/usr/share/droiddeck-vulkan" || mount --bind "${'$'}VULKAN_DIR" "${'$'}ROOTFS/usr/share/droiddeck-vulkan"
            fi

            if [ "${'$'}LINUX_USER" != "root" ] && [ -f "${'$'}ROOTFS/etc/passwd" ] && ! grep -q "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/passwd"; then
                chroot "${'$'}ROOTFS" useradd -m -s /bin/bash "${'$'}LINUX_USER" 2>/dev/null || true
            fi

            SU_BIN="/bin/su"
            [ -x "${'$'}ROOTFS/bin/su" ] || SU_BIN="/usr/bin/su"

            XWAYLAND_BOOT="if command -v Xwayland >/dev/null 2>&1 && [ ! -S /tmp/.X11-unix/X0 ]; then Xwayland :0 -nolisten tcp >/tmp/xwayland.log 2>&1 & sleep 0.6; fi"
            GUEST_CMD="export $guestEnv; ${'$'}XWAYLAND_BOOT; $deCmd"
            exec chroot "${'$'}ROOTFS" "${'$'}SU_BIN" - "${'$'}LINUX_USER" -c "${'$'}GUEST_CMD"
            """.trimIndent() + "\n",
        )
        script.setExecutable(true, false)
        return script
    }

    private fun writeStopScript(context: Context, rootfsMount: String): File {
        val script = File(workDir(context), "chroot-stop.sh")
        script.writeText(
            """
            #!/system/bin/sh
            ROOTFS=${shellQuote(rootfsMount)}
            IMG_MNT=${shellQuote(IMG_MOUNT_DIR)}

            for p in /proc/[0-9]*; do
                pid="${'$'}{p##*/}"
                r="${'$'}(readlink "${'$'}p/root" 2>/dev/null)"
                if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                    kill -TERM "${'$'}pid" 2>/dev/null || true
                fi
            done
            sleep 0.4
            for p in /proc/[0-9]*; do
                pid="${'$'}{p##*/}"
                r="${'$'}(readlink "${'$'}p/root" 2>/dev/null)"
                if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                    kill -KILL "${'$'}pid" 2>/dev/null || true
                fi
            done

            for mp in "${'$'}ROOTFS/usr/share/droiddeck-vulkan" "${'$'}ROOTFS/tmp/droiddeck-pulse" "${'$'}ROOTFS/tmp/droiddeck-runtime" "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/proc"; do
                if grep -qF " ${'$'}mp " /proc/mounts 2>/dev/null; then
                    umount -lf "${'$'}mp" 2>/dev/null || true
                fi
            done

            grep -F " ${'$'}ROOTFS/" /proc/mounts 2>/dev/null | cut -d' ' -f2 | sort -r | while IFS= read -r extra; do
                umount -lf "${'$'}extra" 2>/dev/null || true
            done

            if [ "${'$'}ROOTFS" = "${'$'}IMG_MNT" ] && grep -qF " ${'$'}IMG_MNT " /proc/mounts 2>/dev/null; then
                umount -lf "${'$'}IMG_MNT" 2>/dev/null || true
            fi
            """.trimIndent() + "\n",
        )
        script.setExecutable(true, false)
        return script
    }

    fun startContainer(
        context: Context,
        runtimeDir: File,
        pulseDir: File?,
        onExit: (Int, String) -> Unit,
    ): Boolean {
        val configuredPath = SessionPrefs.rootfsPath(context)
        val rootCheck = RootShellExecutor.checkRootStatus()
        if (!rootCheck.granted) {
            SessionState.errorMessage = "Không có quyền Root / KernelSU: ${rootCheck.detail}"
            return false
        }
        val checkTarget = RootShellExecutor.exec(
            "if [ -f ${shellQuote(configuredPath)} ]; then echo IMG; elif [ -d ${shellQuote(configuredPath)} ]; then echo DIR; else echo MISSING; fi",
        )
        val kind = checkTarget.stdout.trim()
        if (kind == "MISSING") {
            SessionState.errorMessage = "Không tìm thấy Rootfs tại: $configuredPath"
            return false
        }
        activeRootfsMount = if (kind == "IMG") IMG_MOUNT_DIR else configuredPath

        val startScript = writeStartScript(context, configuredPath, runtimeDir, pulseDir)
        val su = RootShellExecutor.findSuBinary()
        val process = try {
            ProcessBuilder(su, "-c", "sh ${shellQuote(startScript.absolutePath)}")
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch chroot process", e)
            SessionState.errorMessage = e.message ?: "Không thể khởi chạy su chroot"
            return false
        }
        activeProcess = process
        Thread({
            val output = runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("")
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            activeProcess = null
            onExit(code, output.trim())
        }, "chroot-proc-wait").start()
        return true
    }

    fun stopContainer(context: Context): RootShellExecutor.ShellResult {
        val proc = activeProcess
        activeProcess = null
        proc?.destroy()

        val configuredPath = SessionPrefs.rootfsPath(context)
        val targetMount = activeRootfsMount ?: if (configuredPath.endsWith(".img")) IMG_MOUNT_DIR else configuredPath
        activeRootfsMount = null

        val stopScript = writeStopScript(context, targetMount)
        return RootShellExecutor.exec("sh ${shellQuote(stopScript.absolutePath)}", timeoutMs = 15_000L)
    }

    fun terminalCommand(context: Context): List<String> {
        val configuredPath = SessionPrefs.rootfsPath(context)
        val targetMount = activeRootfsMount ?: if (configuredPath.endsWith(".img")) IMG_MOUNT_DIR else configuredPath
        val user = SessionPrefs.linuxUser(context)
        val guestEnv = buildGuestEnvironment(context)
        val inner = "SU=/bin/su; [ -x ${shellQuote("$targetMount/bin/su")} ] || SU=/usr/bin/su; exec chroot ${shellQuote(targetMount)} \"\$SU\" - ${shellQuote(user)} -c ${shellQuote("export $guestEnv; exec /bin/bash -i || exec /bin/sh -i")}"
        return listOf(RootShellExecutor.findSuBinary(), "-c", inner)
    }

    fun inspectMountStatus(context: Context): MountInspection {
        val rootStatus = RootShellExecutor.checkRootStatus()
        val configuredPath = SessionPrefs.rootfsPath(context)
        if (!rootStatus.granted) {
            return MountInspection(rootStatus, configuredPath, targetExists = false, isImageFile = false, activeMounts = emptyList())
        }
        val probe = RootShellExecutor.exec(
            "if [ -f ${shellQuote(configuredPath)} ]; then echo IMG; elif [ -d ${shellQuote(configuredPath)} ]; then echo DIR; else echo MISSING; fi",
        )
        val kind = probe.stdout.trim()
        val effectiveMount = if (kind == "IMG") IMG_MOUNT_DIR else configuredPath
        val mountsRes = RootShellExecutor.exec("grep -F ${shellQuote(" $effectiveMount")} /proc/mounts 2>/dev/null | cut -d' ' -f2")
        val mounts = if (mountsRes.success) mountsRes.stdout.lines().filter { it.isNotBlank() } else emptyList()
        return MountInspection(
            rootStatus = rootStatus,
            configuredPath = configuredPath,
            targetExists = kind != "MISSING",
            isImageFile = kind == "IMG",
            activeMounts = mounts,
        )
    }

    fun forceUnmount(context: Context): RootShellExecutor.ShellResult =
        stopContainer(context)
}
