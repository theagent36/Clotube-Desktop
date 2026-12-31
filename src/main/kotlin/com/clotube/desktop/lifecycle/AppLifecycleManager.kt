package com.clotube.desktop.lifecycle

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.clotube.desktop.data.DesktopAppSettings
import java.awt.Frame
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.awt.event.WindowStateListener

object AppLifecycleManager {
    var isWindowFocused by mutableStateOf(true)
        private set

    var isWindowMinimized by mutableStateOf(false)
        private set

    val isAppActive: Boolean
        get() = isWindowFocused && !isWindowMinimized

    val isEcoSuspended: Boolean
        get() = DesktopAppSettings.state.backgroundEcoMode && !isAppActive

    fun attachToWindow(window: Window) {
        val initialMinimized = (window as? Frame)?.let { (it.extendedState and Frame.ICONIFIED) != 0 } ?: false
        isWindowMinimized = initialMinimized
        isWindowFocused = window.isFocused && !initialMinimized

        window.addWindowFocusListener(object : WindowFocusListener {
            override fun windowGainedFocus(e: WindowEvent?) {
                isWindowFocused = true
            }

            override fun windowLostFocus(e: WindowEvent?) {
                isWindowFocused = false
            }
        })

        window.addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent?) {
                isWindowFocused = true
            }

            override fun windowDeactivated(e: WindowEvent?) {
                isWindowFocused = false
            }

            override fun windowIconified(e: WindowEvent?) {
                isWindowMinimized = true
                isWindowFocused = false
                MemoryTrimManager.onWindowMinimizedChanged(true)
            }

            override fun windowDeiconified(e: WindowEvent?) {
                isWindowMinimized = false
                MemoryTrimManager.onWindowMinimizedChanged(false)
            }
        })

        window.addWindowStateListener(object : WindowStateListener {
            override fun windowStateChanged(e: WindowEvent?) {
                val state = e?.newState ?: 0
                val minimized = (state and Frame.ICONIFIED) != 0
                isWindowMinimized = minimized
                if (minimized) {
                    isWindowFocused = false
                }
                MemoryTrimManager.onWindowMinimizedChanged(minimized)
            }
        })
    }
}
