package com.droiddeck.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.files.FileManagerActivity
import com.droiddeck.launcher.files.InAppFilePicker
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionService
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.ui.ChrootSettingsScreen
import com.droiddeck.launcher.ui.DroidDeckTheme

class MainActivity : ComponentActivity() {
    private var pickedRootfsPath by mutableStateOf<String?>(null)

    private val pickRootfsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            InAppFilePicker.pickedPath(result.data)?.let { pickedRootfsPath = it }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && SessionPrefs.autoBootOnLaunch(this) && !SessionState.running) {
            openDisplayAndStart()
        }
        setContent {
            DroidDeckTheme(SessionPrefs.appTheme(this)) {
                var showSettings by remember { mutableStateOf(false) }
                var launchedDisplay by remember { mutableStateOf(false) }

                androidx.compose.runtime.LaunchedEffect(SessionState.running) {
                    if (SessionState.running && !launchedDisplay) {
                        launchedDisplay = true
                        startActivity(Intent(this@MainActivity, SessionActivity::class.java))
                    } else if (!SessionState.running) {
                        launchedDisplay = false
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    if (showSettings) {
                        ChrootSettingsScreen(
                            onBack = { showSettings = false },
                            onPickRootfsDir = {
                                pickRootfsLauncher.launch(
                                    InAppFilePicker.buildDirIntent(
                                        this,
                                        title = "Chọn thư mục Rootfs",
                                        initialDir = "/data/local",
                                    ),
                                )
                            },
                            onPickRootfsImg = {
                                pickRootfsLauncher.launch(
                                    InAppFilePicker.buildIntent(
                                        this,
                                        extensions = listOf("img"),
                                        title = "Chọn file ảnh Rootfs (.img)",
                                    ),
                                )
                            },
                            externalRootfsPath = pickedRootfsPath,
                            onExternalPathConsumed = { pickedRootfsPath = null },
                        )
                    } else {
                        DesktopHomeScreen(
                            onStartDesktop = { openDisplayAndStart() },
                            onOpenDisplay = { startActivity(Intent(this, SessionActivity::class.java)) },
                            onStopDesktop = { SessionService.stop(this) },
                            onOpenFiles = { startActivity(Intent(this, FileManagerActivity::class.java)) },
                            onOpenSettings = { showSettings = true },
                        )
                    }
                }
            }
        }
    }

    private fun openDisplayAndStart() {
        val rootfsFile = java.io.File(SessionPrefs.rootfsPath(this))
        val isCustom = SessionPrefs.isCustomRootfs(this)
        val isCustomImg = isCustom && rootfsFile.name.endsWith(".img", ignoreCase = true)
        val missingOrEmpty = !rootfsFile.exists() ||
            (rootfsFile.isDirectory && (rootfsFile.listFiles()?.isEmpty() != false))
        val needRootfs = !isCustomImg && (!isCustom || missingOrEmpty) &&
            (!com.droiddeck.launcher.runtime.RuntimeProvisioner.isRootfsReady(rootfsFile) ||
                (SessionPrefs.desktopEnv(this) == SessionPrefs.DE_KDE &&
                    !com.droiddeck.launcher.runtime.RuntimeProvisioner.isKdeDesktopReady(rootfsFile)))
        val needTurnip = SessionPrefs.turnipZinkEnabled(this) &&
            !com.droiddeck.launcher.runtime.TurnipProvisioner.isInstalled(this)

        if (needRootfs || needTurnip) {
            SessionState.installing = true
            SessionState.installPercent = 0
            SessionState.installStage = "Đang chuẩn bị tải Rootfs & Turnip..."
            SessionState.installSource = "Droid-Deck/DroidDeck-Components & Drivers-CI"
            SessionState.installDownloadedBytes = 0L
            SessionState.installTotalBytes = 0L
            SessionState.errorMessage = null
            SessionService.start(this)
        } else {
            SessionService.start(this)
            startActivity(Intent(this, SessionActivity::class.java))
        }
    }
}

private fun formatMb(bytes: Long): String =
    String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

@Composable
private fun DesktopHomeScreen(
    onStartDesktop: () -> Unit,
    onOpenDisplay: () -> Unit,
    onStopDesktop: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cs = MaterialTheme.colorScheme
    val running = SessionState.running
    val starting = SessionState.starting
    val rootfs = SessionPrefs.rootfsPath(context)
    val linuxUser = SessionPrefs.linuxUser(context)
    val de = SessionPrefs.desktopEnv(context).uppercase()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Computer,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "DroidDeck Desktop",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Chroot Linux Workstation (Root / KernelSU)",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onOpenFiles) {
                    Icon(Icons.Filled.Folder, contentDescription = "Files", tint = cs.onSurface)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = cs.onSurface)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                running -> cs.primary
                                starting -> cs.tertiary
                                else -> cs.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                        ),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = when {
                        running -> "Desktop đang chạy"
                        SessionState.installing -> "Đang tải & cài đặt Linux..."
                        starting -> "Đang khởi động Chroot..."
                        else -> "Chroot đang dừng"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "Rootfs: $rootfs  •  User: $linuxUser  •  DE: $de",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            if (SessionState.installing) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (SessionState.installSource.isNotEmpty()) {
                        Text(
                            text = "Nguồn tải: ${SessionState.installSource}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    val pctText = if (SessionState.installPercent in 0..100) " (${SessionState.installPercent}%)" else ""
                    val sizeText = if (SessionState.installTotalBytes > 0L) {
                        " — ${formatMb(SessionState.installDownloadedBytes)} / ${formatMb(SessionState.installTotalBytes)}"
                    } else ""
                    Text(
                        text = "${SessionState.installStage.ifEmpty { "Đang tải..." }}$pctText$sizeText",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary,
                    )
                    if (SessionState.installPercent in 0..100) {
                        LinearProgressIndicator(
                            progress = { SessionState.installPercent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            } else if (SessionState.statusMessage.isNotEmpty()) {
                Text(
                    text = SessionState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                )
            }
            SessionState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                )
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!running && !starting) {
                    Button(
                        onClick = onStartDesktop,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Khởi chạy Desktop")
                    }
                } else {
                    Button(
                        onClick = onOpenDisplay,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.DesktopWindows, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Mở màn hình X11/Wayland")
                    }
                    Button(
                        onClick = onStopDesktop,
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cs.error),
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Dừng")
                    }
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Cài đặt")
                }
            }
        }

        Text(
            text = "Build: ${BuildConfig.BUILD_LABEL}",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}
