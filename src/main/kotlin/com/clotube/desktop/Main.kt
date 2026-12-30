package com.clotube.desktop

import com.clotube.desktop.media.LibMpvLoader
import com.clotube.desktop.media.MpvWarmupManager
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.media.VlcWarmupManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.clotube.desktop.auth.DesktopAuthManager
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.media.WatchPartyHostManager
import com.clotube.desktop.ui.components.DesktopMoviePipOverlay
import com.clotube.desktop.ui.components.DesktopReleaseNotesOverlay
import com.clotube.desktop.ui.components.DesktopUpdateOverlay
import com.clotube.desktop.ui.components.GlobalPipWindowManager
import com.clotube.desktop.ui.components.PipResizeCorner
import com.clotube.desktop.ui.screens.DesktopBootScreen
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import com.clotube.desktop.update.DesktopUpdateManager
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import java.awt.Color as AwtColor
import java.awt.GraphicsEnvironment
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

private const val GWL_STYLE = -16
private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000
private const val WS_MINIMIZEBOX = 0x00020000
private const val WS_MAXIMIZEBOX = 0x00010000
private const val WS_MAXIMIZE = 0x01000000
private const val SWP_NOZORDER = 0x0004
private const val SWP_FRAMECHANGED = 0x0020
private const val SWP_SHOWWINDOW = 0x0040
private const val SWP_NOMOVE = 0x0002
private const val SWP_NOSIZE = 0x0001
private const val SW_MAXIMIZE = 3
private const val SW_RESTORE = 9

private fun User32.IsZoomed(hwnd: HWND): Boolean {
    val currentStyle = GetWindowLong(hwnd, GWL_STYLE)
    return (currentStyle and WS_MAXIMIZE) != 0
}

private fun applyWin32ImmersiveDarkMode(window: java.awt.Window) {
    try {
        val hwndPtr = Native.getWindowPointer(window) ?: return
        if (hwndPtr == Pointer.NULL) return

        val dwmapi = NativeLibrary.getInstance("dwmapi")
        val dwmSetWindowAttribute = dwmapi.getFunction("DwmSetWindowAttribute")

        // 1. DWMWA_USE_IMMERSIVE_DARK_MODE (20 on Win10 20H1+ and Win11; 19 on earlier Win10)
        val darkModeEnabled = IntByReference(1)
        val res = dwmSetWindowAttribute.invoke(
            Int::class.java,
            arrayOf(hwndPtr, 20, darkModeEnabled.pointer, 4)
        ) as Int

        if (res != 0) {
            dwmSetWindowAttribute.invoke(
                Int::class.java,
                arrayOf(hwndPtr, 19, darkModeEnabled.pointer, 4)
            )
        }

        // 2. Windows 11 DWMWA_CAPTION_COLOR = 35 (ColorRef: 0x00BBGGRR -> #07090E is 0x000E0907)
        val captionColor = IntByReference(0x000E0907)
        dwmSetWindowAttribute.invoke(
            Int::class.java,
            arrayOf(hwndPtr, 35, captionColor.pointer, 4)
        )

        // 3. Windows 11 DWMWA_BORDER_COLOR = 34 (#141923 hairline border)
        val borderColor = IntByReference(0x00141923)
        dwmSetWindowAttribute.invoke(
            Int::class.java,
            arrayOf(hwndPtr, 34, borderColor.pointer, 4)
        )

        // 4. Windows 11 DWMWA_TEXT_COLOR = 36 (White: 0x00FFFFFF)
        val textColor = IntByReference(0x00FFFFFF)
        dwmSetWindowAttribute.invoke(
            Int::class.java,
            arrayOf(hwndPtr, 36, textColor.pointer, 4)
        )
    } catch (_: Throwable) {
        // Safe fallback on unsupported OS versions
    }
}

/**
 * Probes the active monitor's physical refresh rate in Hz (e.g. 60, 120, 144, 165).
 * Automatically reflects changes if the user switches to battery (60 Hz) or plugs into AC (144/165 Hz).
 */
fun getActiveDisplayRefreshRate(): Int {
    return try {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val rate = ge.defaultScreenDevice.displayMode.refreshRate
        if (rate in 30..360) rate else 60
    } catch (_: Throwable) {
        60
    }
}

private fun findBundledVlcDirectory(): File? {
    val resourcesDir = System.getProperty("compose.application.resources.dir")
    val candidateDirs = listOfNotNull(
        resourcesDir?.let { File(it, "windows/vlc") },
        resourcesDir?.let { File(it, "vlc") },
        File("package-resources/windows/vlc"),
        File("vlc")
    )

    return candidateDirs.firstOrNull { dir ->
        dir.exists() && File(dir, "libvlc.dll").exists()
    }
}

private fun registerBundledVlcPathsIfPresent(): Boolean {
    val bundledVlc = findBundledVlcDirectory()
    VlcWarmupManager.configure(bundledVlc)
    if (bundledVlc == null) return false

    val vlcPath = bundledVlc.absolutePath
    val pluginsPath = File(bundledVlc, "plugins").absolutePath

    NativeLibrary.addSearchPath(RuntimeUtil.getLibVlcLibraryName(), vlcPath)
    NativeLibrary.addSearchPath(RuntimeUtil.getLibVlcCoreLibraryName(), vlcPath)

    System.setProperty("jna.library.path", vlcPath)
    System.setProperty("VLC_PLUGIN_PATH", pluginsPath)
    println("[Clotube] Initialized bundled LibVLC from: $vlcPath")
    return true
}

private fun setupLibMpvEnvironment(): File? {
    val bundledMpv = LibMpvLoader.findBundledDirectory()
    MpvWarmupManager.configure(bundledMpv)
    if (bundledMpv != null) {
        println("[Clotube] Configured bundled libmpv from: ${bundledMpv.absolutePath}")
    } else {
        println("[Clotube] Bundled libmpv not detected.")
    }
    return bundledMpv
}

fun setupLibVlcEnvironment() {
    if (!registerBundledVlcPathsIfPresent()) {
        println("[Clotube] Bundled VLC not detected; running system NativeDiscovery")
        NativeDiscovery().discover()
    }
}

private const val MAX_LOG_FILE_BYTES = 5L * 1024L * 1024L

private class TeeOutputStream(
    private val console: OutputStream,
    private val fileOut: OutputStream,
    private val fileLock: Any
) : OutputStream() {
    override fun write(b: Int) {
        console.write(b)
        synchronized(fileLock) {
            try {
                fileOut.write(b)
            } catch (_: Throwable) {}
        }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        console.write(b, off, len)
        synchronized(fileLock) {
            try {
                fileOut.write(b, off, len)
            } catch (_: Throwable) {}
        }
    }

    override fun flush() {
        try { console.flush() } catch (_: Throwable) {}
        synchronized(fileLock) {
            try { fileOut.flush() } catch (_: Throwable) {}
        }
    }
}

private fun installRollingFileLogger() {
    val originalOut = System.out
    val originalErr = System.err
    try {
        val appData = System.getenv("APPDATA")?.trim().orEmpty()
        val logsDir = if (appData.isNotEmpty()) {
            File(appData, "Clotube/logs")
        } else {
            File(System.getProperty("user.home"), ".clotube/logs")
        }
        if (!logsDir.exists() && !logsDir.mkdirs()) {
            originalErr.println("[Clotube] Warning: Could not create logs directory at ${logsDir.absolutePath}")
            return
        }

        val logFile = File(logsDir, "clotube.log")
        val prevLogFile = File(logsDir, "clotube.prev.log")
        if (logFile.exists() && logFile.length() > MAX_LOG_FILE_BYTES) {
            if (prevLogFile.exists()) {
                prevLogFile.delete()
            }
            if (!logFile.renameTo(prevLogFile)) {
                originalErr.println("[Clotube] Warning: Failed to rotate ${logFile.name} to ${prevLogFile.name}")
            }
        }

        val fileOut = FileOutputStream(logFile, true)
        val fileLock = Any()
        System.setOut(PrintStream(TeeOutputStream(originalOut, fileOut, fileLock), true, StandardCharsets.UTF_8))
        System.setErr(PrintStream(TeeOutputStream(originalErr, fileOut, fileLock), true, StandardCharsets.UTF_8))
        println("=== Clotube Session Started (${LocalDateTime.now()}) ===")
    } catch (t: Throwable) {
        originalErr.println("[Clotube] Warning: Failed to initialize rolling file logger: ${t.message}")
    }
}

fun main() {
    installRollingFileLogger()
    System.setProperty("skiko.renderApi", "DIRECT3D")
    System.setProperty("skiko.vsync.enabled", "true")

    // 0. Install Global Uncaught Exception Handler to prevent native Swing Error popups on network drops
    val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        val isNetworkException = generateSequence(throwable) { it.cause }.let { chain ->
            val hasZipOrJarError = chain.any { it is java.util.zip.ZipException }
            !hasZipOrJarError && chain.any {
                it is java.net.SocketTimeoutException ||
                it is java.net.UnknownHostException ||
                it is java.net.NoRouteToHostException ||
                it is java.net.SocketException ||
                it is java.io.IOException
            }
        }
        if (isNetworkException) {
            System.err.println("[Main] Caught network exception safely on thread '${thread.name}': ${throwable.message}")
        } else {
            System.err.println("[Main] Uncaught exception on thread '${thread.name}': ${throwable.message}")
            throwable.printStackTrace()
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable)
            }
        }
    }

    // 1. Network & DNS Stabilization (Fixes UnknownHostException: www.googleapis.com and api.tvmaze.com)
    System.setProperty("java.net.useSystemProxies", "false")
    System.setProperty("java.net.preferIPv4Stack", "true")
    System.setProperty("java.net.preferIPv6Addresses", "false")
    java.security.Security.setProperty("networkaddress.cache.ttl", "30")
    java.security.Security.setProperty("networkaddress.cache.negative.ttl", "5")

    // 2. Hardware Presentation Flags
    System.setProperty("sun.awt.noerasebackground", "true")
    System.setProperty("sun.awt.erasebackgroundonresize", "false")
    System.setProperty("compose.interop.blending", "false")

    try {
        val black = AwtColor.BLACK
        UIManager.put("Panel.background", black)
        UIManager.put("Panel.foreground", black)
        UIManager.put("OptionPane.background", black)
        UIManager.put("OptionPane.messageForeground", AwtColor.WHITE)
        UIManager.put("Window.background", black)
        UIManager.put("Viewport.background", black)
        UIManager.put("control", black)
    } catch (_: Throwable) {}

    Runtime.getRuntime().addShutdownHook(Thread({
        try {
            DesktopWatchHistorySync.flushBlockingOnWindowClose(isProcessExit = true)
            WatchPartyChatManager.shutdownOnExit()
            WatchPartyHostManager.stopHostSession("host_closed")
            LocalStreamServer.stop()
        } catch (_: Throwable) {}
    }, "Clotube-ShutdownHook"))

    // Configure engine warm-up managers synchronously BEFORE application {} mounts DesktopBootScreen
    runCatching {
        val bundledMpv = setupLibMpvEnvironment()
        val requestedEngine = DesktopAppSettings.state.videoEngine
        val effectiveEngine = if (requestedEngine == VideoEngineType.LIBMPV && bundledMpv != null) {
            VideoEngineType.LIBMPV
        } else {
            VideoEngineType.LIBVLC
        }
        if (effectiveEngine == VideoEngineType.LIBMPV) {
            registerBundledVlcPathsIfPresent()
            println("[Clotube] Active startup video engine: LIBMPV")
        } else {
            setupLibVlcEnvironment()
            if (requestedEngine == VideoEngineType.LIBMPV) {
                println("[Clotube] Active startup video engine: LIBVLC (fallback: libmpv-2.dll not found)")
            } else {
                println("[Clotube] Active startup video engine: LIBVLC")
            }
        }
    }

    Thread({
        runCatching { LocalStreamServer.start() }
        runCatching {
            val savedAuth = DesktopAuthManager.getSavedAuthState()
            if (savedAuth.isSignedIn && savedAuth.userEmail.isNotBlank()) {
                DesktopWatchHistoryManager.bindProfile(savedAuth.userEmail)
                HeroSlotStateMachine.hydrateFromLocalSnapshot(savedAuth.userEmail)
            }
        }
    }, "Clotube-AsyncBoot").apply {
        isDaemon = true
        start()
    }

    application {
        val initialPlacement = if (DesktopAppSettings.state.launchMaximized) {
            WindowPlacement.Maximized
        } else {
            WindowPlacement.Floating
        }

        val windowState = rememberWindowState(
            placement = initialPlacement,
            width = 1280.dp,
            height = 820.dp
        )
        var isFullscreenActive by remember { mutableStateOf(false) }
        var isBooting by remember { mutableStateOf(true) }

        var wasMaximizedBeforeFullscreen by remember { mutableStateOf(DesktopAppSettings.state.launchMaximized) }
        var hasEverEnteredFullscreen by remember { mutableStateOf(false) }
        val savedFloatingRect = remember { RECT() }

        var awtWindowRef by remember { mutableStateOf<java.awt.Window?>(null) }
        val closeInitiated = remember { AtomicBoolean(false) }

        Window(
            onCloseRequest = {
                if (!closeInitiated.compareAndSet(false, true)) {
                    return@Window
                }

                val hideWindowOnEdt = {
                    try {
                        awtWindowRef?.isVisible = false
                    } catch (_: Throwable) {}
                    try {
                        java.awt.Window.getWindows().forEach { w ->
                            if (w.isVisible) {
                                w.isVisible = false
                            }
                        }
                    } catch (_: Throwable) {}
                }
                if (SwingUtilities.isEventDispatchThread()) {
                    hideWindowOnEdt()
                } else {
                    SwingUtilities.invokeLater(hideWindowOnEdt)
                }

                Thread({
                    val exitExecutor = Executors.newSingleThreadExecutor { runnable ->
                        Thread(runnable, "Clotube-ExitFlushWorker").apply {
                            isDaemon = true
                        }
                    }
                    try {
                        val flushFuture = exitExecutor.submit {
                            try {
                                GlobalPipWindowManager.clear()
                            } catch (_: Throwable) {}
                            try {
                                WatchPartyChatManager.shutdownOnExit()
                            } catch (_: Throwable) {}
                            try {
                                WatchPartyHostManager.stopHostSession("host_closed")
                            } catch (_: Throwable) {}
                            try {
                                LocalStreamServer.stop()
                            } catch (_: Throwable) {}
                            try {
                                DesktopWatchHistorySync.flushBlockingOnWindowClose(isProcessExit = true)
                            } catch (_: Throwable) {}
                        }
                        try {
                            flushFuture.get(2500L, TimeUnit.MILLISECONDS)
                        } catch (_: TimeoutException) {
                            flushFuture.cancel(true)
                        } catch (_: Throwable) {}
                    } catch (_: Throwable) {
                    } finally {
                        try {
                            exitExecutor.shutdownNow()
                        } catch (_: Throwable) {}
                    }

                    Thread({
                        try {
                            Thread.sleep(300L)
                        } catch (_: Throwable) {}
                        Runtime.getRuntime().halt(0)
                    }, "Clotube-ExitWatchdog").apply {
                        isDaemon = true
                        start()
                    }

                    exitProcess(0)
                }, "Clotube-ExitCoordinator").apply {
                    isDaemon = true
                    start()
                }
            },
            state = windowState,
            title = "Clotube",
            icon = painterResource("ic_clotube.png")
        ) {
            LaunchedEffect(window) {
                awtWindowRef = window
                AppLifecycleManager.attachToWindow(window)
                applyWin32ImmersiveDarkMode(window)
                GlobalPipWindowManager.requestRestoreMainWindow = {
                    SwingUtilities.invokeLater {
                        try {
                            val frame = awtWindowRef as? java.awt.Frame
                            if (frame != null) {
                                frame.extendedState = frame.extendedState and java.awt.Frame.ICONIFIED.inv()
                            }
                            awtWindowRef?.isVisible = true
                            awtWindowRef?.toFront()
                            awtWindowRef?.requestFocus()
                        } catch (_: Throwable) {}
                    }
                }
                GlobalPipWindowManager.requestOpenChatFromPip = {
                    WatchPartyChatManager.openDrawer()
                }
            }

            DisposableEffect(window) {
                val contentPane = (window as? javax.swing.RootPaneContainer)?.contentPane ?: window

                fun isPointInOpenDrawer(srcComp: java.awt.Component?, location: java.awt.Point?): Boolean {
                    if (!WatchPartyChatManager.isDrawerOpen || !WatchPartyChatManager.isConnected) return false
                    val bounds = WatchPartyChatManager.activeDrawerBoundsInWindow ?: return true
                    if (srcComp == null || location == null) return false
                    return try {
                        val pt = javax.swing.SwingUtilities.convertPoint(srcComp, location, contentPane)
                        bounds.contains(pt)
                    } catch (_: Throwable) {
                        false
                    }
                }

                val dropListener = object : java.awt.dnd.DropTargetAdapter() {
                    private fun canAccept(dtde: java.awt.dnd.DropTargetDragEvent): Boolean {
                        return WatchPartyChatManager.isDrawerOpen &&
                            WatchPartyChatManager.isConnected &&
                            dtde.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor) &&
                            isPointInOpenDrawer(dtde.dropTargetContext.component, dtde.location)
                    }

                    override fun dragEnter(dtde: java.awt.dnd.DropTargetDragEvent) {
                        if (canAccept(dtde)) {
                            WatchPartyChatManager.isDragOverChatDrawer = true
                            dtde.acceptDrag(java.awt.dnd.DnDConstants.ACTION_COPY)
                        } else {
                            WatchPartyChatManager.isDragOverChatDrawer = false
                            dtde.rejectDrag()
                        }
                    }

                    override fun dragOver(dtde: java.awt.dnd.DropTargetDragEvent) {
                        if (canAccept(dtde)) {
                            WatchPartyChatManager.isDragOverChatDrawer = true
                            dtde.acceptDrag(java.awt.dnd.DnDConstants.ACTION_COPY)
                        } else {
                            WatchPartyChatManager.isDragOverChatDrawer = false
                            dtde.rejectDrag()
                        }
                    }

                    override fun dragExit(dte: java.awt.dnd.DropTargetEvent) {
                        WatchPartyChatManager.isDragOverChatDrawer = false
                    }

                    override fun drop(dtde: java.awt.dnd.DropTargetDropEvent) {
                        WatchPartyChatManager.isDragOverChatDrawer = false
                        val allowed = WatchPartyChatManager.isDrawerOpen &&
                            WatchPartyChatManager.isConnected &&
                            dtde.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor) &&
                            isPointInOpenDrawer(dtde.dropTargetContext.component, dtde.location)
                        if (!allowed) {
                            dtde.rejectDrop()
                            return
                        }
                        var completed = false
                        try {
                            dtde.acceptDrop(java.awt.dnd.DnDConstants.ACTION_COPY)
                            @Suppress("UNCHECKED_CAST")
                            val dropped = dtde.transferable.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as? List<*>
                            val files = dropped.orEmpty().filterIsInstance<File>()
                            if (files.isNotEmpty()) {
                                WatchPartyChatManager.handlePickedOrDroppedFiles(files)
                            }
                            completed = true
                        } catch (_: Throwable) {
                            completed = false
                        } finally {
                            try { dtde.dropComplete(completed) } catch (_: Throwable) {}
                        }
                    }
                }

                // Recursively attach DropTarget across window, contentPane, and every child component
                // (including Compose Desktop's SkiaLayer and dynamically added/swapped children).
                val previousTargets = java.util.IdentityHashMap<java.awt.Component, java.awt.dnd.DropTarget?>()
                val installedTargets = java.util.IdentityHashMap<java.awt.Component, java.awt.dnd.DropTarget>()
                val watchedContainers = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<java.awt.Container, Boolean>())

                lateinit var attachRecursive: (java.awt.Component) -> Unit
                lateinit var detachRecursive: (java.awt.Component) -> Unit

                val containerWatcher = object : java.awt.event.ContainerListener {
                    override fun componentAdded(e: java.awt.event.ContainerEvent) {
                        attachRecursive(e.child)
                    }

                    override fun componentRemoved(e: java.awt.event.ContainerEvent) {
                        detachRecursive(e.child)
                    }
                }

                attachRecursive = { comp ->
                    if (!installedTargets.containsKey(comp)) {
                        previousTargets[comp] = comp.dropTarget
                        val dt = java.awt.dnd.DropTarget(comp, java.awt.dnd.DnDConstants.ACTION_COPY, dropListener, true)
                        comp.dropTarget = dt
                        installedTargets[comp] = dt
                    }
                    if (comp is java.awt.Container) {
                        if (watchedContainers.add(comp)) {
                            comp.addContainerListener(containerWatcher)
                        }
                        for (child in comp.components) {
                            attachRecursive(child)
                        }
                    }
                }

                detachRecursive = { comp ->
                    if (comp is java.awt.Container) {
                        if (watchedContainers.remove(comp)) {
                            try { comp.removeContainerListener(containerWatcher) } catch (_: Throwable) {}
                        }
                        for (child in comp.components) {
                            detachRecursive(child)
                        }
                    }
                    val dt = installedTargets.remove(comp)
                    if (dt != null) {
                        try { dt.removeDropTargetListener(dropListener) } catch (_: Throwable) {}
                        val prev = previousTargets.remove(comp)
                        try { comp.dropTarget = prev } catch (_: Throwable) {}
                    }
                }

                attachRecursive(window)
                onDispose {
                    WatchPartyChatManager.isDragOverChatDrawer = false
                    detachRecursive(window)
                    previousTargets.clear()
                    installedTargets.clear()
                    watchedContainers.clear()
                }
            }

            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(2500L)
                DesktopUpdateManager.checkForUpdatesOnStartup()
            }

            SideEffect {
                window.background = AwtColor.BLACK
                window.contentPane.background = AwtColor.BLACK
                window.rootPane.background = AwtColor.BLACK
            }

            LaunchedEffect(isFullscreenActive) {
                if (!isFullscreenActive && !hasEverEnteredFullscreen) return@LaunchedEffect

                try {
                    val hwndPtr = Native.getWindowPointer(window)
                    if (hwndPtr != null && hwndPtr != Pointer.NULL) {
                        val hwnd = HWND(hwndPtr)
                        val user32 = User32.INSTANCE

                        if (isFullscreenActive) {
                            hasEverEnteredFullscreen = true
                            wasMaximizedBeforeFullscreen = user32.IsZoomed(hwnd)
                            if (!wasMaximizedBeforeFullscreen) {
                                user32.GetWindowRect(hwnd, savedFloatingRect)
                            }

                            // Strip caption, borders, and MAXIMIZE bit so DWM handles raw full screen
                            val currentStyle = user32.GetWindowLong(hwnd, GWL_STYLE)
                            val borderlessStyle = currentStyle and (WS_CAPTION or WS_THICKFRAME or WS_MINIMIZEBOX or WS_MAXIMIZEBOX or WS_MAXIMIZE).inv()
                            user32.SetWindowLong(hwnd, GWL_STYLE, borderlessStyle)

                            val monitor = user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
                            val monitorInfo = WinUser.MONITORINFO()
                            user32.GetMonitorInfo(monitor, monitorInfo)
                            val monitorRect: RECT = monitorInfo.rcMonitor

                            user32.SetWindowPos(
                                hwnd,
                                null,
                                monitorRect.left,
                                monitorRect.top,
                                monitorRect.right - monitorRect.left,
                                monitorRect.bottom - monitorRect.top,
                                SWP_NOZORDER or SWP_FRAMECHANGED or SWP_SHOWWINDOW
                            )
                        } else {
                            // 1. Restore standard window styles (clearing any stale MAXIMIZE bit)
                            val currentStyle = user32.GetWindowLong(hwnd, GWL_STYLE)
                            val standardStyle = (currentStyle and WS_MAXIMIZE.inv()) or WS_CAPTION or WS_THICKFRAME or WS_MINIMIZEBOX or WS_MAXIMIZEBOX
                            user32.SetWindowLong(hwnd, GWL_STYLE, standardStyle)

                            // 2. Notify DWM that the frame decorations have changed BEFORE sizing
                            user32.SetWindowPos(
                                hwnd,
                                null,
                                0, 0, 0, 0,
                                SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_FRAMECHANGED
                            )

                            // 3. Size properly to work area
                            if (wasMaximizedBeforeFullscreen) {
                                // Restore to floating then maximize: forces Windows to query rcWork above the taskbar
                                user32.ShowWindow(hwnd, SW_RESTORE)
                                user32.ShowWindow(hwnd, SW_MAXIMIZE)
                            } else {
                                user32.ShowWindow(hwnd, SW_RESTORE)
                                val w = (savedFloatingRect.right - savedFloatingRect.left).coerceAtLeast(1024)
                                val h = (savedFloatingRect.bottom - savedFloatingRect.top).coerceAtLeast(700)
                                user32.SetWindowPos(
                                    hwnd,
                                    null,
                                    savedFloatingRect.left.coerceAtLeast(0),
                                    savedFloatingRect.top.coerceAtLeast(0),
                                    w,
                                    h,
                                    SWP_NOZORDER or SWP_FRAMECHANGED or SWP_SHOWWINDOW
                                )
                            }

                            applyWin32ImmersiveDarkMode(window)

                            SwingUtilities.invokeLater {
                                window.revalidate()
                                window.repaint()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    t.printStackTrace()
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                Crossfade(
                    targetState = isBooting,
                    animationSpec = tween(durationMillis = 350)
                ) { booting ->
                    if (booting) {
                        DesktopBootScreen(
                            onBootComplete = { isBooting = false }
                        )
                    } else {
                        App(
                            isFullscreen = isFullscreenActive,
                            onToggleFullscreen = { isFullscreenActive = !isFullscreenActive },
                            onFullscreenToggle = { target -> isFullscreenActive = target }
                        )
                    }
                }

                DesktopUpdateOverlay()
                DesktopReleaseNotesOverlay()
            }
        }

        // Global Always-On-Top Floating Miniplayer Window (only when manually entered & enabled in Settings)
        val globalPipSession = GlobalPipWindowManager.activeSession
        if (GlobalPipWindowManager.isGlobalWindowShowing && globalPipSession != null) {
            GlobalPipWindowManager.ensureDefaultPosition()
            val initWidthDp = GlobalPipWindowManager.windowWidthDp
            val initHeightDp = initWidthDp / GlobalPipWindowManager.ASPECT_RATIO
            val initX = GlobalPipWindowManager.windowX ?: 100
            val initY = GlobalPipWindowManager.windowY ?: 100
            val pipWindowState = rememberWindowState(
                position = WindowPosition.Absolute(initX.dp, initY.dp),
                size = DpSize(initWidthDp.dp, initHeightDp.dp)
            )
            var resizeStartAnchor by remember {
                mutableStateOf<Pair<PipResizeCorner, java.awt.Rectangle>?>(null)
            }

            Window(
                onCloseRequest = { GlobalPipWindowManager.triggerClose() },
                state = pipWindowState,
                title = "Clotube Miniplayer",
                icon = painterResource("ic_clotube.png"),
                undecorated = true,
                transparent = false,
                resizable = false,
                alwaysOnTop = true
            ) {
                LaunchedEffect(window) {
                    try {
                        window.type = java.awt.Window.Type.UTILITY
                        window.isAlwaysOnTop = true
                    } catch (_: Throwable) {}
                    GlobalPipWindowManager.applyNativeRoundedCorners(window)
                }
                LaunchedEffect(pipWindowState.size) {
                    GlobalPipWindowManager.applyNativeRoundedCorners(window)
                }

                val curW = pipWindowState.size.width
                val curH = pipWindowState.size.height

                DesktopMoviePipOverlay(
                    session = globalPipSession,
                    pipWidth = curW,
                    pipHeight = curH,
                    useScreenSpaceDrag = true,
                    unreadChatCount = WatchPartyChatManager.unreadCount,
                    onOpenChat = { GlobalPipWindowManager.triggerOpenChat() },
                    onExpand = { GlobalPipWindowManager.triggerExpand() },
                    onClose = { GlobalPipWindowManager.triggerClose() },
                    onDragDelta = { delta ->
                        val curPos = pipWindowState.position
                        val curX = (curPos.x.value).toInt()
                        val curY = (curPos.y.value).toInt()
                        val nextX = curX + delta.x.toInt()
                        val nextY = curY + delta.y.toInt()
                        pipWindowState.position = WindowPosition.Absolute(nextX.dp, nextY.dp)
                        GlobalPipWindowManager.setWindowPosition(nextX, nextY)
                    },
                    onResizeStart = { corner ->
                        val x = pipWindowState.position.x.value.toInt()
                        val y = pipWindowState.position.y.value.toInt()
                        val w = pipWindowState.size.width.value.toInt()
                        val h = pipWindowState.size.height.value.toInt()
                        resizeStartAnchor = corner to java.awt.Rectangle(x, y, w, h)
                    },
                    onResizeBy = { corner, totalDelta ->
                        val anchor = resizeStartAnchor ?: return@DesktopMoviePipOverlay
                        if (anchor.first != corner) return@DesktopMoviePipOverlay
                        val r = anchor.second
                        val right = r.x + r.width
                        val bottom = r.y + r.height
                        val dx = totalDelta.x
                        val dy = totalDelta.y
                        val rawW: Float
                        val rawH: Float
                        when (corner) {
                            PipResizeCorner.BOTTOM_END -> { rawW = r.width + dx; rawH = r.height + dy }
                            PipResizeCorner.TOP_END -> { rawW = r.width + dx; rawH = r.height - dy }
                            PipResizeCorner.BOTTOM_START -> { rawW = r.width - dx; rawH = r.height + dy }
                            PipResizeCorner.TOP_START -> { rawW = r.width - dx; rawH = r.height - dy }
                        }
                        val dw = rawW - r.width
                        val dhAsW = (rawH * GlobalPipWindowManager.ASPECT_RATIO) - r.width
                        val desiredW = if (kotlin.math.abs(dw) >= kotlin.math.abs(dhAsW)) rawW else rawH * GlobalPipWindowManager.ASPECT_RATIO
                        val newW = desiredW.coerceIn(GlobalPipWindowManager.MIN_WIDTH_DP, GlobalPipWindowManager.MAX_WIDTH_DP)
                        val newH = newW / GlobalPipWindowManager.ASPECT_RATIO
                        val newX = when (corner) {
                            PipResizeCorner.BOTTOM_END, PipResizeCorner.TOP_END -> r.x
                            PipResizeCorner.BOTTOM_START, PipResizeCorner.TOP_START -> (right - newW).toInt()
                        }
                        val newY = when (corner) {
                            PipResizeCorner.BOTTOM_END, PipResizeCorner.BOTTOM_START -> r.y
                            PipResizeCorner.TOP_END, PipResizeCorner.TOP_START -> (bottom - newH).toInt()
                        }
                        pipWindowState.size = DpSize(newW.dp, newH.dp)
                        pipWindowState.position = WindowPosition.Absolute(newX.dp, newY.dp)
                        GlobalPipWindowManager.setWindowBounds(newX, newY, newW)
                    },
                    onResizeEnd = { resizeStartAnchor = null },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
