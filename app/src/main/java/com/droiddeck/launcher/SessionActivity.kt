package com.droiddeck.launcher

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.input.SessionClipboard
import com.droiddeck.launcher.input.SessionTextInput
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionService
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.session.SessionTerminal
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.wayland.CompositorHost
import com.droiddeck.launcher.wayland.WaylandCompositor
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File

class SessionActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private var showTerminal by mutableStateOf(false)
    private var terminalSession: TerminalSession? = null
    private lateinit var textInput: SessionTextInput
    private lateinit var clipboard: SessionClipboard
    private var activeSurface: android.view.Surface? = null

    private val firstFrameCallback = Runnable { SessionState.firstFrameSeen = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WaylandCompositor.setFirstFrameListener(firstFrameCallback)
        textInput = SessionTextInput(this) { hasWindowFocus() }
        clipboard = SessionClipboard(this) { hasWindowFocus() }
        clipboard.start()

        val root = FrameLayout(this)
        surfaceView = object : SurfaceView(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                handleTouch(event)
                return true
            }
        }
        surfaceView.isFocusable = true
        surfaceView.isFocusableInTouchMode = true
        surfaceView.holder.addCallback(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))

        val overlay = ComposeView(this).apply {
            setContent {
                DroidDeckTheme(SessionPrefs.appTheme(this@SessionActivity)) {
                    androidx.compose.runtime.LaunchedEffect(SessionState.installing) {
                        if (!SessionState.installing) {
                            activeSurface?.let { startOrAttachCompositor(it) }
                        }
                    }
                    DisplayOverlay(
                        showTerminal = showTerminal,
                        onToggleTerminal = { showTerminal = !showTerminal },
                        onToggleKeyboard = {
                            surfaceView.requestFocus()
                            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                            @Suppress("DEPRECATION")
                            imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                        },
                        onGoHome = { finish() },
                        onStopSession = {
                            SessionService.stop(this@SessionActivity)
                            finish()
                        },
                        terminalFactory = { ctx -> createTerminalView(ctx) },
                    )
                }
            }
        }
        root.addView(overlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        setContentView(root)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    private fun startOrAttachCompositor(surface: android.view.Surface) {
        if (SessionState.installing) return
        val runtimeDir = SessionState.runtimeDir ?: File(noBackupFilesDir, "runtime").apply { mkdirs() }
        val w = surfaceView.width.takeIf { it > 0 } ?: SessionState.outputWidth
        val h = surfaceView.height.takeIf { it > 0 } ?: SessionState.outputHeight
        SessionState.outputWidth = w
        SessionState.outputHeight = h
        val useTurnip = SessionPrefs.turnipZinkEnabled(this) && com.droiddeck.launcher.runtime.TurnipProvisioner.isInstalled(this)
        val driverPath = if (useTurnip) com.droiddeck.launcher.runtime.TurnipProvisioner.androidDriverPath(this) else null
        val libraryName = if (useTurnip) com.droiddeck.launcher.runtime.TurnipProvisioner.androidLibraryName(this) else null
        CompositorHost.startOrAttach(
            context = this,
            surface = surface,
            xdgRuntimeDir = runtimeDir.absolutePath,
            driverPath = driverPath,
            libraryName = libraryName,
            nativeLibDir = applicationInfo.nativeLibraryDir,
            outputWidth = w,
            outputHeight = h,
            refreshHz = SessionState.refreshHz,
            fpsLimit = SessionPrefs.fpsLimit(this),
        )
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        activeSurface = holder.surface
        startOrAttachCompositor(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width > 0 && height > 0) {
            SessionState.outputWidth = width
            SessionState.outputHeight = height
            CompositorHost.resize(holder.surface) {}
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (activeSurface === holder.surface) {
            CompositorHost.detach(holder.surface)
            activeSurface = null
        }
    }

    private fun handleTouch(event: MotionEvent) {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pointerId = event.getPointerId(idx)
        val x = event.getX(idx).toInt()
        val y = event.getY(idx).toInt()
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                WaylandCompositor.nativeSendTouch(0, pointerId, x, y)
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    WaylandCompositor.nativeSendTouch(
                        2,
                        event.getPointerId(i),
                        event.getX(i).toInt(),
                        event.getY(i).toInt(),
                    )
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL ->
                WaylandCompositor.nativeSendTouch(1, pointerId, x, y)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!showTerminal && event.scanCode > 0) {
            WaylandCompositor.nativeSendKey(event.scanCode, 1)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!showTerminal && event.scanCode > 0) {
            WaylandCompositor.nativeSendKey(event.scanCode, 0)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun createTerminalView(context: Context): TerminalView {
        val view = TerminalView(context, null)
        view.setTextSize(26)
        val client = object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) { view.onScreenUpdated() }
            override fun onTitleChanged(changedSession: TerminalSession) {}
            override fun onSessionFinished(finishedSession: TerminalSession) { showTerminal = false }
            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
            override fun onPasteTextFromClipboard(session: TerminalSession?) {}
            override fun onBell(session: TerminalSession) {}
            override fun onColorsChanged(session: TerminalSession) {}
            override fun onTerminalCursorStateChange(state: Boolean) {}
            override fun getTerminalCursorStyle(): Int = 0
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        }
        val session = terminalSession ?: SessionTerminal.create(client)?.also { terminalSession = it }
        if (session != null) view.attachSession(session)
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = scale
            override fun onSingleTapUp(e: MotionEvent) {}
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = true
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
            override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
            override fun onEmulatorSet() {}
        })
        return view
    }

    override fun onDestroy() {
        WaylandCompositor.clearFirstFrameListener(firstFrameCallback)
        clipboard.stop()
        super.onDestroy()
    }
}

@Composable
private fun DisplayOverlay(
    showTerminal: Boolean,
    onToggleTerminal: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onGoHome: () -> Unit,
    onStopSession: () -> Unit,
    terminalFactory: (Context) -> TerminalView,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (showTerminal) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .padding(12.dp),
            ) {
                AndroidView(factory = terminalFactory, modifier = Modifier.fillMaxSize())
            }
        }
        if ((!SessionState.firstFrameSeen || SessionState.errorMessage != null) && !showTerminal) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                val err = SessionState.errorMessage
                if (err != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = err,
                            color = Color(0xFFFF8A80),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = onGoHome) {
                            Text("Quay lại", color = Color.White)
                        }
                    }
                } else if (SessionState.installing) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val pctText = if (SessionState.installPercent in 0..100) " (${SessionState.installPercent}%)" else ""
                        Text(
                            text = "${SessionState.installStage.ifEmpty { "Đang tải và cài đặt..." }}$pctText",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (SessionState.installPercent in 0..100) {
                            LinearProgressIndicator(
                                progress = { SessionState.installPercent / 100f },
                                modifier = Modifier.width(260.dp),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.width(260.dp))
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = SessionState.statusMessage.ifEmpty { "Đang khởi động Linux Desktop..." },
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (SessionState.logTail.isNotBlank()) {
                            Text(
                                text = SessionState.logTail,
                                color = Color.White.copy(alpha = 0.72f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onToggleTerminal, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Terminal, contentDescription = "Terminal", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onToggleKeyboard, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Keyboard, contentDescription = "Keyboard", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onGoHome, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Home, contentDescription = "Home", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onStopSession, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Stop", tint = Color(0xFFFF8A80), modifier = Modifier.size(18.dp))
            }
        }
    }
}
