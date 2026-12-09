package com.droiddeck.launcher.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.droiddeck.launcher.MainActivity
import com.droiddeck.launcher.R
import com.droiddeck.launcher.audio.DirectAudioRelayComponent
import com.droiddeck.launcher.audio.PulseAudioComponent
import com.droiddeck.launcher.core.SessionPart
import com.droiddeck.launcher.runtime.ChrootContainerManager
import com.droiddeck.launcher.runtime.RuntimeProvisioner
import com.droiddeck.launcher.runtime.TurnipProvisioner
import java.io.File

class SessionService : Service() {
    companion object {
        private const val TAG = "SessionService"
        private const val CHANNEL_ID = "droiddeck_chroot_session"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.droiddeck.launcher.action.START"
        const val ACTION_STOP = "com.droiddeck.launcher.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, SessionService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SessionService::class.java).setAction(ACTION_STOP))
        }
    }

    private val parts = ArrayList<SessionPart>()
    private var workerThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Thread({
                    stopSession()
                    stopSelf()
                }, "chroot-session-stop").start()
            }
            ACTION_START, null -> {
                startForeground(NOTIFICATION_ID, buildNotification("Đang khởi chạy Linux Chroot..."))
                startSession()
            }
        }
        return START_NOT_STICKY
    }

    private fun startSession() {
        val rootfsFile = File(SessionPrefs.rootfsPath(this))
        val isCustom = SessionPrefs.isCustomRootfs(this)
        val isCustomImg = isCustom && rootfsFile.name.endsWith(".img", ignoreCase = true)
        val missingOrEmpty = !rootfsFile.exists() ||
            (rootfsFile.isDirectory && (rootfsFile.listFiles()?.isEmpty() != false))
        val installKde = SessionPrefs.desktopEnv(this) == SessionPrefs.DE_KDE
        val needRootfs = !isCustomImg && (!isCustom || missingOrEmpty)
        val needTurnip = SessionPrefs.turnipZinkEnabled(this) && !TurnipProvisioner.isInstalled(this)

        synchronized(SessionState.startLock) {
            if (SessionState.running || SessionState.starting) return
            SessionState.starting = true
            SessionState.stopRequested = false
            SessionState.errorMessage = null
            if (needRootfs || needTurnip) {
                SessionState.installing = true
                SessionState.installPercent = 0
                SessionState.installStage = "Đang kiểm tra môi trường Linux..."
            }
            SessionState.statusMessage = "Đang kiểm tra Root & khởi tạo Audio/Chroot..."
        }
        val runtimeDir = File(noBackupFilesDir, "runtime").apply { mkdirs() }
        SessionState.runtimeDir = runtimeDir
        runCatching {
            val keymap = File(runtimeDir, "keymap.xkb")
            if (!keymap.exists()) {
                assets.open("wayland/keymap.xkb").use { input ->
                    keymap.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }.onFailure { Log.w(TAG, "keymap.xkb stage failed", it) }

        workerThread = Thread({
            try {
                if (needRootfs || needTurnip) {
                    var lastNotifyStage = ""
                    var lastNotifyPct = -10
                    val onProgress: (String, Int) -> Unit = { stage, percent ->
                        SessionState.installStage = stage
                        SessionState.installPercent = percent
                        val text = if (percent in 0..100) "$stage ($percent%)" else stage
                        SessionState.statusMessage = text
                        if (stage != lastNotifyStage || percent == 100 || percent - lastNotifyPct >= 5) {
                            lastNotifyStage = stage
                            lastNotifyPct = percent
                            updateNotification(text)
                        }
                    }

                    if (needRootfs) {
                        RuntimeProvisioner.ensureRootfsAndDesktop(
                            context = this,
                            rootfs = rootfsFile,
                            installKde = installKde,
                            onProgress = onProgress,
                            cancelled = { SessionState.stopRequested },
                        ).onFailure { err ->
                            Log.e(TAG, "Rootfs provisioning failed", err)
                            SessionState.errorMessage = err.message ?: "Lỗi tải hoặc cài đặt Rootfs"
                            stopSession()
                            stopSelf()
                            return@Thread
                        }
                    }

                    if (needTurnip) {
                        TurnipProvisioner.ensureTurnip(
                            context = this,
                            onProgress = onProgress,
                            cancelled = { SessionState.stopRequested },
                        ).onFailure { err ->
                            Log.e(TAG, "Turnip provisioning failed", err)
                            SessionState.errorMessage = err.message ?: "Lỗi tải hoặc cài đặt Turnip driver"
                            stopSession()
                            stopSelf()
                            return@Thread
                        }
                    }

                    SessionState.installing = false
                    SessionState.installPercent = -1
                    SessionState.installStage = ""
                }

                var pulseDir: File? = null
                if (SessionPrefs.audioUnixSocketEnabled(this)) {
                    val pa = PulseAudioComponent(this)
                    pa.attach(this)
                    val pulseSocket = pa.socket()
                    pulseDir = pulseSocket.parentFile
                    val relay = DirectAudioRelayComponent(pulseSocket, null)
                    relay.attach(this)
                    parts.add(pa)
                    parts.add(relay)
                    pa.start()
                    relay.start()
                    SessionState.pulseSocketPath = pulseSocket.absolutePath
                }

                val termCmd = ChrootContainerManager.terminalCommand(this)
                SessionTerminal.prepare(
                    termCmd,
                    emptyArray(),
                    filesDir,
                    1,
                )

                val launched = ChrootContainerManager.startContainer(this, runtimeDir, pulseDir) { code, output ->
                    Log.i(TAG, "Chroot exited with code=$code")
                    if (!SessionState.stopRequested && code != 0 && output.isNotEmpty()) {
                        SessionState.errorMessage = "Chroot thoát (mã $code): ${output.lines().lastOrNull().orEmpty()}"
                    }
                    stopSession()
                    stopSelf()
                }
                if (!launched) {
                    stopSession()
                    stopSelf()
                    return@Thread
                }

                SessionState.running = true
                SessionState.starting = false
                SessionState.statusMessage = "Desktop Chroot đang chạy"
                updateNotification("Linux Desktop Chroot đang chạy")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start chroot session", e)
                SessionState.errorMessage = e.message ?: "Lỗi khởi chạy Chroot"
                stopSession()
                stopSelf()
            }
        }, "chroot-session-start").apply { start() }
    }

    @Synchronized
    private fun stopSession() {
        SessionState.stopRequested = true
        SessionState.running = false
        SessionState.starting = false
        SessionState.installing = false
        SessionTerminal.clear()
        runCatching { ChrootContainerManager.stopContainer(this) }
            .onFailure { Log.w(TAG, "chroot stop failed", it) }
        parts.asReversed().forEach { part ->
            runCatching { part.stop() }.onFailure { Log.w(TAG, "stop part failed", it) }
        }
        parts.clear()
        SessionState.reset()
    }

    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "DroidDeck Desktop", NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_session)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
