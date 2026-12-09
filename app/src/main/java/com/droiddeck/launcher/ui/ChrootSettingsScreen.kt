package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.runtime.ChrootContainerManager
import com.droiddeck.launcher.runtime.RootShellExecutor
import com.droiddeck.launcher.runtime.TurnipProvisioner
import com.droiddeck.launcher.session.SessionPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val SHM_STEPS_MB = listOf(512, 1024, 2048, 4096)

@Composable
fun ChrootSettingsScreen(
    onBack: () -> Unit,
    onPickRootfsDir: () -> Unit,
    onPickRootfsImg: () -> Unit,
    externalRootfsPath: String? = null,
    onExternalPathConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var rootfsPath by remember { mutableStateOf(SessionPrefs.rootfsPath(context)) }
    androidx.compose.runtime.LaunchedEffect(externalRootfsPath) {
        if (externalRootfsPath != null && externalRootfsPath != rootfsPath) {
            rootfsPath = externalRootfsPath
            SessionPrefs.setRootfsPath(context, externalRootfsPath)
            onExternalPathConsumed()
        }
    }

    var linuxUser by remember { mutableStateOf(SessionPrefs.linuxUser(context)) }
    var desktopEnv by remember { mutableStateOf(SessionPrefs.desktopEnv(context)) }
    var customDeCmd by remember { mutableStateOf(SessionPrefs.customDeCommand(context)) }
    var autoBoot by remember { mutableStateOf(SessionPrefs.autoBootOnLaunch(context)) }

    var turnipZink by remember { mutableStateOf(SessionPrefs.turnipZinkEnabled(context)) }
    var shmMb by remember { mutableIntStateOf(SessionPrefs.shmSizeMb(context)) }
    var mitShm by remember { mutableStateOf(SessionPrefs.mitShmEnabled(context)) }
    var audioSocket by remember { mutableStateOf(SessionPrefs.audioUnixSocketEnabled(context)) }

    var inspection by remember { mutableStateOf<ChrootContainerManager.MountInspection?>(null) }
    var actionBusy by remember { mutableStateOf(false) }
    var unmountStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var phantomStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val shmIndex = SHM_STEPS_MB.indexOfFirst { it >= shmMb }.let { if (it < 0) 1 else it }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = cs.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = "Cài đặt Chroot & Tối ưu",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Cấu hình trực quan Zero-CLI cho KernelSU / Root",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSectionCard(title = "1. Cấu hình Rootfs & Môi trường", icon = Icons.Filled.Storage) {
                OutlinedTextField(
                    value = rootfsPath,
                    onValueChange = {
                        rootfsPath = it
                        SessionPrefs.setRootfsPath(context, it)
                    },
                    label = { Text("Đường dẫn Rootfs (Thư mục hoặc .img)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onPickRootfsDir,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chọn thư mục")
                    }
                    OutlinedButton(
                        onClick = onPickRootfsImg,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chọn file .img")
                    }
                }
                OutlinedButton(
                    onClick = {
                        SessionPrefs.clearCustomRootfs(context)
                        rootfsPath = SessionPrefs.rootfsPath(context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Khôi phục mặc định (Tự động tải)")
                }

                OutlinedTextField(
                    value = linuxUser,
                    onValueChange = {
                        linuxUser = it
                        SessionPrefs.setLinuxUser(context, it)
                    },
                    label = { Text("User Linux chạy Desktop (không dùng root)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Desktop Environment",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                val deOptions = listOf(
                    SessionPrefs.DE_KDE to "KDE Plasma (Tự động tải)",
                    SessionPrefs.DE_XFCE4 to "XFCE4 (Khuyên dùng, nhẹ & ổn định)",
                    SessionPrefs.DE_LXQT to "LXQt (Siêu nhẹ)",
                    SessionPrefs.DE_CUSTOM to "Custom Command",
                )
                deOptions.forEach { (id, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                desktopEnv = id
                                SessionPrefs.setDesktopEnv(context, id)
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = desktopEnv == id,
                            onClick = {
                                desktopEnv = id
                                SessionPrefs.setDesktopEnv(context, id)
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (desktopEnv == SessionPrefs.DE_CUSTOM) {
                    OutlinedTextField(
                        value = customDeCmd,
                        onValueChange = {
                            customDeCmd = it
                            SessionPrefs.setCustomDeCommand(context, it)
                        },
                        label = { Text("Lệnh khởi chạy DE tùy chỉnh") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SettingsSwitchRow(
                    title = "Tự động boot Desktop khi mở app",
                    subtitle = "Vào thẳng màn hình X11/Wayland khi khởi chạy DroidDeck",
                    checked = autoBoot,
                    onCheckedChange = {
                        autoBoot = it
                        SessionPrefs.setAutoBootOnLaunch(context, it)
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !actionBusy,
                        onClick = {
                            actionBusy = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { ChrootContainerManager.inspectMountStatus(context) }
                                inspection = res
                                actionBusy = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kiểm tra Root & Mount")
                    }
                    OutlinedButton(
                        enabled = !actionBusy,
                        onClick = {
                            actionBusy = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { ChrootContainerManager.forceUnmount(context) }
                                unmountStatus = if (res.success) {
                                    true to "Đã dọn dẹp toàn bộ mount an toàn"
                                } else {
                                    false to (res.stderr.ifEmpty { "Lỗi gỡ mount (mã ${res.exitCode})" })
                                }
                                inspection = withContext(Dispatchers.IO) { ChrootContainerManager.inspectMountStatus(context) }
                                actionBusy = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Force Unmount")
                    }
                }

                inspection?.let { info ->
                    StatusBanner(
                        ok = info.rootStatus.granted && info.targetExists,
                        text = buildString {
                            append(if (info.rootStatus.granted) "Root/KernelSU: OK (${info.rootStatus.suPath ?: "su"})" else "Root/KernelSU: Chưa cấp quyền (${info.rootStatus.detail})")
                            append("\nRootfs: ${if (info.targetExists) if (info.isImageFile) "File .img hợp lệ" else "Thư mục hợp lệ" else "Không tìm thấy tại ${info.configuredPath}"}")
                            append("\nMount đang hoạt động: ${if (info.activeMounts.isEmpty()) "Không có" else info.activeMounts.joinToString(", ")}")
                        },
                    )
                }
                unmountStatus?.let { (ok, msg) ->
                    StatusBanner(ok = ok, text = msg)
                }
            }

            SettingsSectionCard(title = "2. Tối ưu Phần cứng & Đồ họa", icon = Icons.Filled.Memory) {
                SettingsSwitchRow(
                    title = "Tăng tốc GPU Turnip + Zink",
                    subtitle = "Xuất MESA_LOADER_DRIVER_OVERRIDE=zink, GALLIUM_DRIVER=zink và mở quyền /dev/kgsl-3d0",
                    checked = turnipZink,
                    onCheckedChange = {
                        turnipZink = it
                        SessionPrefs.setTurnipZinkEnabled(context, it)
                    },
                )
                val turnipInstalled = remember(turnipZink) { TurnipProvisioner.isInstalled(context) }
                val turnipLib = remember(turnipInstalled) { TurnipProvisioner.androidLibraryName(context) }
                StatusBanner(
                    ok = turnipInstalled,
                    text = if (turnipInstalled) {
                        "Turnip Driver: Đã cài đặt (${turnipLib ?: "vulkan"})"
                    } else {
                        "Turnip Driver: Chưa cài đặt (tự động tải khi khởi chạy)"
                    },
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Dung lượng RAM cho /dev/shm",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (shmMb >= 1024) "${shmMb / 1024} GB" else "$shmMb MB",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = shmIndex.toFloat(),
                        onValueChange = { idx ->
                            val picked = SHM_STEPS_MB[idx.roundToInt().coerceIn(0, SHM_STEPS_MB.lastIndex)]
                            shmMb = picked
                            SessionPrefs.setShmSizeMb(context, picked)
                        },
                        valueRange = 0f..(SHM_STEPS_MB.lastIndex.toFloat()),
                        steps = SHM_STEPS_MB.size - 2,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        SHM_STEPS_MB.forEach { step ->
                            Text(
                                text = if (step >= 1024) "${step / 1024}GB" else "${step}MB",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }

                SettingsSwitchRow(
                    title = "Bật MIT-SHM cho X11",
                    subtitle = "Tăng tốc chia sẻ bộ nhớ khung hình X11 (tắt nếu gặp lỗi hiển thị trên app cũ)",
                    checked = mitShm,
                    onCheckedChange = {
                        mitShm = it
                        SessionPrefs.setMitShmEnabled(context, it)
                    },
                )

                SettingsSwitchRow(
                    title = "Audio UNIX Domain Socket (PulseAudio)",
                    subtitle = "Chia sẻ socket âm thanh độ trễ thấp qua /tmp/droiddeck-runtime/PS0",
                    checked = audioSocket,
                    onCheckedChange = {
                        audioSocket = it
                        SessionPrefs.setAudioUnixSocketEnabled(context, it)
                    },
                )
            }

            SettingsSectionCard(title = "3. Tối ưu Hệ thống Android", icon = Icons.Filled.Build) {
                Text(
                    text = "Android 12+ giới hạn tối đa 32 tiến trình con (Phantom Process Killer), dễ làm crash Desktop/Browser bên trong Chroot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Button(
                    enabled = !actionBusy,
                    onClick = {
                        actionBusy = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { RootShellExecutor.disablePhantomProcessKiller() }
                            phantomStatus = if (res.success) {
                                true to "Thành công: đã tắt Phantom Process Killer (false)"
                            } else {
                                false to "Thất bại: ${res.stderr.ifEmpty { res.stdout.ifEmpty { "Không có quyền root" } }}"
                            }
                            actionBusy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Tắt Phantom Process Killer (1 chạm)")
                }
                phantomStatus?.let { (ok, msg) ->
                    StatusBanner(ok = ok, text = msg)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusBanner(ok: Boolean, text: String) {
    val cs = MaterialTheme.colorScheme
    val tint = if (ok) cs.tertiary else cs.error
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(text = text, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
        }
    }
}
