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
            "if command -v startplasma-wayland >/dev/null 2>&1; then " +
                "dbus-run-session -- startplasma-wayland || " +
                "dbus-run-session -- kwin_wayland --socket wayland-1 --xwayland --exit-with-session=\"plasmashell\" || " +
                "(unset MESA_LOADER_DRIVER_OVERRIDE LIBGL_KOPPER_DRI2 MESA_GL_VERSION_OVERRIDE MESA_GLSL_VERSION_OVERRIDE; " +
                "export KWIN_COMPOSE=Q QT_QUICK_BACKEND=software LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe; " +
                "exec dbus-run-session -- kwin_wayland --socket wayland-1 --xwayland --exit-with-session=\"plasmashell\"); " +
                "elif command -v kwin_wayland >/dev/null 2>&1; then " +
                "dbus-run-session -- kwin_wayland --socket wayland-1 --xwayland --exit-with-session=\"plasmashell\" || " +
                "(unset MESA_LOADER_DRIVER_OVERRIDE LIBGL_KOPPER_DRI2 MESA_GL_VERSION_OVERRIDE MESA_GLSL_VERSION_OVERRIDE; " +
                "export KWIN_COMPOSE=Q QT_QUICK_BACKEND=software LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe; " +
                "exec dbus-run-session -- kwin_wayland --socket wayland-1 --xwayland --exit-with-session=\"plasmashell\"); " +
                "else exec startxfce4; fi"
        SessionPrefs.DE_LXQT ->
            "if command -v Xwayland >/dev/null 2>&1 && [ ! -S /tmp/.X11-unix/X0 ]; then Xwayland :0 -nolisten tcp >/tmp/xwayland.log 2>&1 & sleep 0.6; fi; " +
                "if command -v dbus-launch >/dev/null 2>&1; then exec dbus-launch --exit-with-session startlxqt; else exec startlxqt; fi"
        SessionPrefs.DE_CUSTOM ->
            "if command -v Xwayland >/dev/null 2>&1 && [ ! -S /tmp/.X11-unix/X0 ]; then Xwayland :0 -nolisten tcp >/tmp/xwayland.log 2>&1 & sleep 0.6; fi; " +
                SessionPrefs.customDeCommand(context)
        else ->
            "if command -v Xwayland >/dev/null 2>&1 && [ ! -S /tmp/.X11-unix/X0 ]; then Xwayland :0 -nolisten tcp >/tmp/xwayland.log 2>&1 & sleep 0.6; fi; " +
                "if command -v dbus-launch >/dev/null 2>&1; then exec dbus-launch --exit-with-session startxfce4; else exec startxfce4; fi"
    }

    private fun buildGuestEnvironment(context: Context): String {
        val user = SessionPrefs.linuxUser(context)
        val home = if (user == "root") "/root" else "/home/$user"
        val isKde = SessionPrefs.desktopEnv(context) == SessionPrefs.DE_KDE
        val env = linkedMapOf(
            "HOME" to home,
            "USER" to user,
            "LOGNAME" to user,
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "SHELL" to "/bin/bash",
            "TERM" to "xterm-256color",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            "TMPDIR" to "/tmp",
            "TEMP" to "/tmp",
            "TMP" to "/tmp",
            "XDG_RUNTIME_DIR" to "/tmp/droiddeck-runtime",
            "WAYLAND_DISPLAY" to SessionState.waylandDisplay,
            "DISPLAY" to ":0",
        )
        if (isKde) {
            env["XDG_SESSION_TYPE"] = "wayland"
            env["XDG_CURRENT_DESKTOP"] = "KDE"
            env["XDG_SESSION_DESKTOP"] = "KDE"
            env["DESKTOP_SESSION"] = "plasma"
            env["KDE_FULL_SESSION"] = "true"
            env["KDE_SESSION_VERSION"] = "6"
            env["KDE_APPLICATIONS_AS_SCOPE"] = "0"
            env["QT_QPA_PLATFORM"] = "wayland;xcb"
            env["GDK_BACKEND"] = "wayland,x11"
            env["SDL_VIDEODRIVER"] = "wayland,x11"
            env["KWIN_USE_OVERLAYS"] = "0"
            env["DROIDDECK_NESTED_SCALE"] = "1"
            env["QT_FORCE_STDERR_LOGGING"] = "1"
            env["QT_LOGGING_RULES"] = "kwin_*.debug=true"
            env["QTWEBENGINE_DISABLE_SANDBOX"] = "1"
            env["APPIMAGE_EXTRACT_AND_RUN"] = "1"
        }
        if (SessionPrefs.audioUnixSocketEnabled(context)) {
            env["PULSE_SERVER"] = "unix:/tmp/droiddeck-pulse/PS0"
        }
        if (SessionPrefs.turnipZinkEnabled(context)) {
            env["KWIN_COMPOSE"] = "O2"
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
            env["GALLIUM_THREAD"] = "0"
            env["LIBGL_KOPPER_DRI2"] = "true"
            env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            env["MESA_GLSL_VERSION_OVERRIDE"] = "460"
        } else if (isKde) {
            env["KWIN_COMPOSE"] = "Q"
            env["QT_QUICK_BACKEND"] = "software"
            env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            env["GALLIUM_DRIVER"] = "llvmpipe"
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
        val userHome = if (user == "root") "/root" else "/home/$user"
        val deCmd = resolveDeCommand(context)
        val guestEnv = buildGuestEnvironment(context)
        val turnip = SessionPrefs.turnipZinkEnabled(context)
        val vulkanDir = if (turnip && TurnipProvisioner.isInstalled(context)) {
            TurnipProvisioner.linuxVulkanDir(context).absolutePath
        } else ""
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
            USER_HOME=${shellQuote(userHome)}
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
                j=0
                while [ ! -S "${'$'}PULSE_DIR/PS0" ] && [ "${'$'}j" -lt 40 ]; do
                    sleep 0.1
                    j=${'$'}((j + 1))
                done
                chmod 0777 "${'$'}PULSE_DIR" 2>/dev/null || true
                chmod 0777 "${'$'}PULSE_DIR/PS0" 2>/dev/null || true
            fi

            mkdir -p "${'$'}ROOTFS/proc" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/dev" "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/var/tmp" "${'$'}ROOTFS/var/lib/dbus" "${'$'}ROOTFS/tmp/droiddeck-runtime" "${'$'}ROOTFS/tmp/.X11-unix" "${'$'}ROOTFS/tmp/.ICE-unix"
            chmod 1777 "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/var/tmp" "${'$'}ROOTFS/tmp/.X11-unix" "${'$'}ROOTFS/tmp/.ICE-unix" 2>/dev/null || true

            is_mounted "${'$'}ROOTFS/proc" || mount -t proc proc "${'$'}ROOTFS/proc"
            is_mounted "${'$'}ROOTFS/sys" || mount -t sysfs sysfs "${'$'}ROOTFS/sys"
            is_mounted "${'$'}ROOTFS/dev" || mount --bind /dev "${'$'}ROOTFS/dev"
            is_mounted "${'$'}ROOTFS/dev/pts" || mount -t devpts -o gid=5,mode=620 devpts "${'$'}ROOTFS/dev/pts" 2>/dev/null || mount --bind /dev/pts "${'$'}ROOTFS/dev/pts"
            is_mounted "${'$'}ROOTFS/dev/shm" || mount -t tmpfs -o "size=${'$'}{SHM_MB}M,mode=1777" tmpfs "${'$'}ROOTFS/dev/shm"
            chmod 1777 "${'$'}ROOTFS/dev/shm" 2>/dev/null || true
            is_mounted "${'$'}ROOTFS/tmp/droiddeck-runtime" || mount --bind "${'$'}RUNTIME_DIR" "${'$'}ROOTFS/tmp/droiddeck-runtime"
            if [ -n "${'$'}PULSE_DIR" ] && [ -d "${'$'}PULSE_DIR" ]; then
                mkdir -p "${'$'}ROOTFS/tmp/droiddeck-pulse"
                is_mounted "${'$'}ROOTFS/tmp/droiddeck-pulse" || mount --bind "${'$'}PULSE_DIR" "${'$'}ROOTFS/tmp/droiddeck-pulse"
            fi
            if [ -n "${'$'}VULKAN_DIR" ] && [ -d "${'$'}VULKAN_DIR" ]; then
                chmod -R a+rX "${'$'}VULKAN_DIR" 2>/dev/null || true
                mkdir -p "${'$'}ROOTFS/usr/share/droiddeck-vulkan"
                is_mounted "${'$'}ROOTFS/usr/share/droiddeck-vulkan" || mount --bind "${'$'}VULKAN_DIR" "${'$'}ROOTFS/usr/share/droiddeck-vulkan"
            fi

            if [ ! -f "${'$'}ROOTFS/.dd-chroot-perms-v1" ]; then
                chmod 0755 "${'$'}ROOTFS" 2>/dev/null || true
                chmod -R a+rX "${'$'}ROOTFS/usr" "${'$'}ROOTFS/lib" "${'$'}ROOTFS/etc" "${'$'}ROOTFS/bin" "${'$'}ROOTFS/sbin" "${'$'}ROOTFS/var" "${'$'}ROOTFS/opt" 2>/dev/null || true
                chown -R 0:0 "${'$'}ROOTFS/usr" "${'$'}ROOTFS/lib" "${'$'}ROOTFS/etc" "${'$'}ROOTFS/bin" "${'$'}ROOTFS/sbin" "${'$'}ROOTFS/var" 2>/dev/null || true
                chmod 1777 "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/var/tmp" 2>/dev/null || true
                touch "${'$'}ROOTFS/.dd-chroot-perms-v1" 2>/dev/null || true
            fi

            if [ ! -s "${'$'}ROOTFS/etc/machine-id" ]; then
                printf '11111111111111111111111111111111\n' > "${'$'}ROOTFS/etc/machine-id" 2>/dev/null || true
                chmod 0644 "${'$'}ROOTFS/etc/machine-id" 2>/dev/null || true
            fi
            if [ ! -s "${'$'}ROOTFS/var/lib/dbus/machine-id" ]; then
                cp -f "${'$'}ROOTFS/etc/machine-id" "${'$'}ROOTFS/var/lib/dbus/machine-id" 2>/dev/null || true
                chmod 0644 "${'$'}ROOTFS/var/lib/dbus/machine-id" 2>/dev/null || true
            fi

            if [ ! -s "${'$'}ROOTFS/etc/resolv.conf" ]; then
                rm -f "${'$'}ROOTFS/etc/resolv.conf" 2>/dev/null || true
                printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > "${'$'}ROOTFS/etc/resolv.conf" 2>/dev/null || true
                chmod 0644 "${'$'}ROOTFS/etc/resolv.conf" 2>/dev/null || true
            fi
            if ! grep -q "localhost" "${'$'}ROOTFS/etc/hosts" 2>/dev/null; then
                printf '127.0.0.1 localhost\n::1 localhost\n' >> "${'$'}ROOTFS/etc/hosts" 2>/dev/null || true
                chmod 0644 "${'$'}ROOTFS/etc/hosts" 2>/dev/null || true
            fi

            export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
            if [ "${'$'}LINUX_USER" != "root" ]; then
                if ! grep -q "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/passwd" 2>/dev/null; then
                    chroot "${'$'}ROOTFS" /usr/sbin/useradd -m -s /bin/bash -U "${'$'}LINUX_USER" 2>/dev/null || \
                        chroot "${'$'}ROOTFS" /usr/sbin/adduser --disabled-password --gecos "" "${'$'}LINUX_USER" 2>/dev/null || true
                fi
                if ! grep -q "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/passwd" 2>/dev/null; then
                    echo "${'$'}{LINUX_USER}:x:1000:1000::${'$'}{USER_HOME}:/bin/bash" >> "${'$'}ROOTFS/etc/passwd"
                    echo "${'$'}{LINUX_USER}:x:1000:" >> "${'$'}ROOTFS/etc/group"
                fi
                if [ -f "${'$'}ROOTFS/etc/shadow" ] && ! grep -q "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/shadow" 2>/dev/null; then
                    echo "${'$'}{LINUX_USER}:*:19000:0:99999:7:::" >> "${'$'}ROOTFS/etc/shadow"
                fi
            fi
            USER_UID=0
            USER_GID=0
            if [ "${'$'}LINUX_USER" != "root" ]; then
                USER_UID=${'$'}(grep "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/passwd" | head -n1 | cut -d: -f3)
                USER_GID=${'$'}(grep "^${'$'}{LINUX_USER}:" "${'$'}ROOTFS/etc/passwd" | head -n1 | cut -d: -f4)
                USER_UID=${'$'}{USER_UID:-1000}
                USER_GID=${'$'}{USER_GID:-1000}
            fi
            mkdir -p "${'$'}ROOTFS${'$'}USER_HOME" "${'$'}ROOTFS/run/dbus" "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID"
            chmod 0700 "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID" 2>/dev/null || true
            rm -f "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID/wayland-1" "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID/wayland-1.lock" 2>/dev/null || true
            ln -sf "/tmp/droiddeck-runtime/${'$'}WAYLAND_NAME" "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID/${'$'}WAYLAND_NAME"
            : > "${'$'}ROOTFS/tmp/xdg-runtime-${'$'}USER_UID/${'$'}WAYLAND_NAME.lock" 2>/dev/null || true
            if [ "${'$'}LINUX_USER" != "root" ]; then
                chroot "${'$'}ROOTFS" chown -R "${'$'}USER_UID:${'$'}USER_GID" "${'$'}USER_HOME" "/tmp/xdg-runtime-${'$'}USER_UID" 2>/dev/null || true
            fi
            for pw_conf in client client-rt; do
                mkdir -p "${'$'}ROOTFS/etc/pipewire/${'$'}pw_conf.conf.d" 2>/dev/null || true
                printf 'context.properties = {\n    module.rt = false\n}\n' > "${'$'}ROOTFS/etc/pipewire/${'$'}pw_conf.conf.d/droiddeck-rt.conf" 2>/dev/null || true
            done

            if [ "${'$'}LINUX_USER" != "root" ]; then
                grep -q "^aid_inet:" "${'$'}ROOTFS/etc/group" 2>/dev/null || echo "aid_inet:x:3003:${'$'}{LINUX_USER}" >> "${'$'}ROOTFS/etc/group"
                grep -q "^aid_net_raw:" "${'$'}ROOTFS/etc/group" 2>/dev/null || echo "aid_net_raw:x:3004:${'$'}{LINUX_USER}" >> "${'$'}ROOTFS/etc/group"
            fi

            GPU_FALLBACK=""
            ${if (turnip) """
            RENDER_NODE=""
            for node in /dev/dri/renderD0 /dev/dri/renderD307 /dev/dri/renderD*; do
                if [ -c "${'$'}node" ]; then RENDER_NODE="${'$'}node"; break; fi
            done
            if [ ! -e /dev/kgsl-3d0 ] || [ -z "${'$'}RENDER_NODE" ]; then
                GPU_FALLBACK="unset MESA_LOADER_DRIVER_OVERRIDE LIBGL_KOPPER_DRI2 MESA_GL_VERSION_OVERRIDE MESA_GLSL_VERSION_OVERRIDE; export KWIN_COMPOSE=Q QT_QUICK_BACKEND=software LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe;"
            else
                GPU_FALLBACK="export KWIN_RENDER_NODES=${'$'}RENDER_NODE;"
            fi
            """.trimIndent() else ""}

            SU_BIN="/bin/su"
            [ -x "${'$'}ROOTFS/bin/su" ] || SU_BIN="/usr/bin/su"

            GUEST_PREP="if command -v kwriteconfig6 >/dev/null 2>&1; then kwriteconfig6 --file kdeglobals --group KDE --key AnimationDurationFactor 0 2>/dev/null || true; fi"
            GUEST_CMD="unset QT_QPA_PLATFORMTHEME; export $guestEnv XDG_RUNTIME_DIR=\"/tmp/xdg-runtime-${'$'}USER_UID\"; ${'$'}GPU_FALLBACK ${'$'}GUEST_PREP; $deCmd"
            if [ -x "${'$'}ROOTFS/usr/bin/setpriv" ] && [ "${'$'}LINUX_USER" != "root" ]; then
                exec chroot "${'$'}ROOTFS" /usr/bin/setpriv --reuid="${'$'}USER_UID" --regid="${'$'}USER_GID" --groups "${'$'}USER_GID,3003,3004" /bin/bash -c "${'$'}GUEST_CMD"
            else
                exec chroot "${'$'}ROOTFS" "${'$'}SU_BIN" - "${'$'}LINUX_USER" -c "${'$'}GUEST_CMD"
            fi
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
        val logFile = File(context.filesDir, "logs/chroot.log").apply { parentFile?.mkdirs() }
        Thread({
            val tail = ArrayDeque<String>(30)
            runCatching {
                logFile.outputStream().bufferedWriter().use { logWriter ->
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            logWriter.appendLine(line)
                            logWriter.flush()
                            if (tail.size >= 30) tail.removeFirst()
                            tail.addLast(line)
                            if (line.isNotBlank()) {
                                SessionState.statusMessage = line.take(120)
                                SessionState.logTail = tail.filter { it.isNotBlank() }.takeLast(8).joinToString("\n")
                            }
                        }
                    }
                }
            }
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            activeProcess = null
            onExit(code, tail.joinToString("\n").trim())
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
