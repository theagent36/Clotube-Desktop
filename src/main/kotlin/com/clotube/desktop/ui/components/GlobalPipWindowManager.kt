package com.clotube.desktop.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.clotube.desktop.data.DesktopAppSettings
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.geom.RoundRectangle2D
import kotlin.math.roundToInt

/**
 * Coordinates the optional OS-level always-on-top floating miniplayer window so a
 * manually triggered PiP continues floating above other apps even while the main
 * Clotube window is minimized or hidden behind another window.
 *
 * Strictly distinguishes manual user clicks (`MoviePipSession.isManualPip == true`)
 * from automatic in-app miniplayer transitions (sidebar/search navigation), and
 * reacts live to `DesktopAppSettings.state.globalMiniplayerEnabled`.
 */
object GlobalPipWindowManager {
    const val DEFAULT_WIDTH_DP = 360f
    const val MIN_WIDTH_DP = 240f
    const val MAX_WIDTH_DP = 640f
    const val ASPECT_RATIO = 16f / 9f
    const val DEFAULT_EDGE_MARGIN_DP = 24

    var activeSession by mutableStateOf<MoviePipSession?>(null)
        private set

    var windowX by mutableStateOf<Int?>(null)
        private set

    var windowY by mutableStateOf<Int?>(null)
        private set

    var windowWidthDp by mutableFloatStateOf(DEFAULT_WIDTH_DP)
        private set

    @Volatile private var onExpandCallback: (() -> Unit)? = null
    @Volatile private var onCloseCallback: (() -> Unit)? = null
    @Volatile var requestRestoreMainWindow: (() -> Unit)? = null
    @Volatile var requestOpenChatFromPip: (() -> Unit)? = null

    val isGlobalWindowShowing: Boolean
        get() {
            val s = activeSession ?: return false
            return s.isManualPip && DesktopAppSettings.state.globalMiniplayerEnabled
        }

    fun sync(
        session: MoviePipSession?,
        onExpand: () -> Unit,
        onClose: () -> Unit
    ) {
        activeSession = session
        onExpandCallback = if (session != null) onExpand else null
        onCloseCallback = if (session != null) onClose else null
    }

    fun ensureDefaultPosition(widthDp: Float = windowWidthDp) {
        if (windowX != null && windowY != null) return
        val bounds = try {
            GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        } catch (_: Throwable) {
            return
        }
        val heightDp = (widthDp / ASPECT_RATIO).roundToInt()
        windowX = (bounds.x + bounds.width - widthDp.roundToInt() - DEFAULT_EDGE_MARGIN_DP).coerceAtLeast(bounds.x)
        windowY = (bounds.y + bounds.height - heightDp - DEFAULT_EDGE_MARGIN_DP).coerceAtLeast(bounds.y)
    }

    fun setWindowPosition(x: Int, y: Int) {
        windowX = x
        windowY = y
    }

    fun setWindowBounds(x: Int, y: Int, widthDp: Float) {
        val clampedW = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
        windowX = x
        windowY = y
        windowWidthDp = clampedW
    }

    fun triggerExpand() {
        val expand = onExpandCallback
        requestRestoreMainWindow?.invoke()
        expand?.invoke()
    }

    fun triggerClose() {
        onCloseCallback?.invoke()
    }

    fun triggerOpenChat() {
        requestRestoreMainWindow?.invoke()
        requestOpenChatFromPip?.invoke()
    }

    fun clear() {
        activeSession = null
        onExpandCallback = null
        onCloseCallback = null
    }

    /**
     * Applies crisp native rounded corners without switching Skiko out of Direct3D hardware rendering.
     * Uses Win11 `DWMWA_WINDOW_CORNER_PREFERENCE = DWMWCP_ROUND (2)`, falling back cleanly on Win10.
     */
    fun applyNativeRoundedCorners(window: Window, cornerRadiusPx: Float = 14f) {
        try {
            val hwndPtr = Native.getWindowPointer(window) ?: return
            if (hwndPtr == Pointer.NULL) return
            val dwmapi = NativeLibrary.getInstance("dwmapi")
            val dwmSetWindowAttribute = dwmapi.getFunction("DwmSetWindowAttribute")
            // DWMWA_WINDOW_CORNER_PREFERENCE = 33, DWMWCP_ROUND = 2
            val roundPref = IntByReference(2)
            val res = dwmSetWindowAttribute.invoke(
                Int::class.java,
                arrayOf(hwndPtr, 33, roundPref.pointer, 4)
            ) as Int
            if (res == 0) return
        } catch (_: Throwable) {
            // Fall back to AWT window shape below (e.g., Windows 10)
        }
        try {
            val w = window.width.toFloat()
            val h = window.height.toFloat()
            if (w > 1f && h > 1f) {
                window.shape = RoundRectangle2D.Float(0f, 0f, w, h, cornerRadiusPx * 2f, cornerRadiusPx * 2f)
            }
        } catch (_: Throwable) {}
    }
}
