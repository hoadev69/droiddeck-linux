package com.droiddeck.launcher.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

object SessionState {
    var running by mutableStateOf(false)
    var starting by mutableStateOf(false)
    var installing by mutableStateOf(false)
    var installPercent by mutableIntStateOf(-1)
    var installStage by mutableStateOf("")
    var installSource by mutableStateOf("")
    var installDownloadedBytes by mutableLongStateOf(0L)
    var installTotalBytes by mutableLongStateOf(0L)
    @Volatile var stopRequested = false
    var firstFrameSeen by mutableStateOf(false)
    var statusMessage by mutableStateOf("")
    var logTail by mutableStateOf("")
    var errorMessage by mutableStateOf<String?>(null)
    @Volatile var guestPid = -1
    @Volatile var logDirectory: File? = null
    @Volatile var runtimeDir: File? = null
    var outputWidth by mutableIntStateOf(1920)
    var outputHeight by mutableIntStateOf(1080)
    @Volatile var refreshHz = 60f
    @Volatile var waylandDisplay = "wayland-0"
    @Volatile var pulseSocketPath: String? = null
    val startLock = Any()

    fun reset() {
        running = false
        starting = false
        installing = false
        installPercent = -1
        installStage = ""
        installSource = ""
        installDownloadedBytes = 0L
        installTotalBytes = 0L
        stopRequested = false
        firstFrameSeen = false
        guestPid = -1
        statusMessage = ""
        logTail = ""
    }
}
