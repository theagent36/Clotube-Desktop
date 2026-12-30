package com.clotube.desktop.lifecycle

import com.clotube.desktop.chat.ChatImageCache
import com.clotube.desktop.chat.WatchPartyStickerStore
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.ui.components.trimThumbnailMemoryCacheToBytes
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Coordinates safe, debounced memory trimming when playback ends or the window is minimized.
 * Never trims aggressively or invokes GC while any video player instance is alive.
 */
object MemoryTrimManager {
    private const val POST_PLAYBACK_TRIM_DELAY_MS = 1500L
    private const val MINIMIZED_TRIM_DELAY_MS = 5000L
    private const val IDLE_CANONICAL_CACHE_BYTES = 24L * 1024L * 1024L
    private const val IDLE_THUMBNAIL_CACHE_BYTES = 16L * 1024L * 1024L

    private val activePlayersLock = Any()
    private val activePlayers: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())

    private val schedulerLock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-MemoryTrim").apply { isDaemon = true }
    }
    private var pendingPostPlaybackTrim: ScheduledFuture<*>? = null
    private var pendingMinimizedTrim: ScheduledFuture<*>? = null

    fun onPlayerCreated(player: Any) {
        synchronized(activePlayersLock) {
            activePlayers.add(player)
        }
        synchronized(schedulerLock) {
            pendingPostPlaybackTrim?.cancel(false)
            pendingPostPlaybackTrim = null
        }
    }

    fun onPlayerReleased(player: Any) {
        val remaining = synchronized(activePlayersLock) {
            activePlayers.remove(player)
            activePlayers.size
        }
        if (remaining == 0) {
            schedulePostPlaybackTrim()
        }
    }

    fun onWindowMinimizedChanged(minimized: Boolean) {
        synchronized(schedulerLock) {
            pendingMinimizedTrim?.cancel(false)
            pendingMinimizedTrim = null
            if (minimized) {
                pendingMinimizedTrim = scheduler.schedule({
                    if (!AppLifecycleManager.isWindowMinimized) return@schedule
                    trimImageCachesForIdle()
                    if (activePlayerCount() == 0) {
                        System.gc()
                    }
                }, MINIMIZED_TRIM_DELAY_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun schedulePostPlaybackTrim() {
        synchronized(schedulerLock) {
            pendingPostPlaybackTrim?.cancel(false)
            pendingPostPlaybackTrim = scheduler.schedule({
                if (activePlayerCount() > 0) return@schedule
                trimImageCachesForIdle()
                // Single GC hint after native player teardown so G1GC uncommits idle heap pages promptly.
                System.gc()
            }, POST_PLAYBACK_TRIM_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun trimImageCachesForIdle() {
        try {
            DesktopCanonicalImageCache.trimMemoryToBytes(IDLE_CANONICAL_CACHE_BYTES)
        } catch (_: Throwable) {}
        try {
            trimThumbnailMemoryCacheToBytes(IDLE_THUMBNAIL_CACHE_BYTES)
        } catch (_: Throwable) {}
        try {
            ChatImageCache.trimForIdle()
        } catch (_: Throwable) {}
        try {
            WatchPartyStickerStore.trimForIdle()
        } catch (_: Throwable) {}
    }

    private fun activePlayerCount(): Int = synchronized(activePlayersLock) { activePlayers.size }
}
