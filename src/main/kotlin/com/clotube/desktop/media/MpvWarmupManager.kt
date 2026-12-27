package com.clotube.desktop.media

import com.sun.jna.platform.win32.Kernel32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.math.abs

object MpvWarmupManager {

    private const val DLL_FILE_NAME = "libmpv-2.dll"
    private const val STATE_FILE_NAME = "mpv_warmup_state.properties"
    private const val READ_CHUNK_BYTES = 64 * 1024

    @Volatile
    private var configuredMpvDir: File? = null

    private val warmupMutex = Mutex()

    @Volatile
    private var completedThisProcess = false

    @Volatile
    private var verifiedReady = false

    fun configure(mpvDir: File?) {
        configuredMpvDir = mpvDir
    }

    /**
     * Returns true when this is the first boot after an app install/update/DLL swap
     * OR after a Windows restart (cold Standby RAM & Defender cache), mirroring VlcWarmupManager.
     */
    fun needsFirstBootSetup(): Boolean {
        if (completedThisProcess && verifiedReady) return false
        val dir = configuredMpvDir ?: return false
        val dll = File(dir, DLL_FILE_NAME)
        if (!dir.exists() || !dll.exists() || dll.length() == 0L) return false

        val stateFile = getWarmupStateFile()
        if (!stateFile.exists() || stateFile.length() == 0L) return true

        return try {
            val props = Properties().apply {
                stateFile.inputStream().use { load(it) }
            }
            val savedVerified = props.getProperty("verified", "false").toBoolean()
            val savedFingerprint = props.getProperty("installFingerprint", "")
            val savedBootEpochSec = props.getProperty("osBootEpochSec", "0").toLongOrNull() ?: 0L

            val currentFingerprint = computeInstallFingerprint(dir, dll)
            val currentBootEpochSec = getWindowsBootEpochSeconds()

            val installChanged = savedFingerprint != currentFingerprint
            val osRebooted = currentBootEpochSec > 0L && abs(currentBootEpochSec - savedBootEpochSec) > 30L

            !savedVerified || installChanged || osRebooted
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Pages libmpv-2.dll and any sibling top-level DLLs into Windows Standby RAM (triggering
     * Defender Real-Time Protection once) and verifies JNA loadability via LibMpvLoader.loadOrNull().
     * Never calls mpv_create(), mpv_initialize(), or mpv_render_context_create().
     */
    suspend fun ensureWarmedUpAndVerified(): Boolean {
        if (completedThisProcess && verifiedReady) return true

        return warmupMutex.withLock {
            if (completedThisProcess && verifiedReady) return@withLock true

            val dir = configuredMpvDir
            val dll = dir?.let { File(it, DLL_FILE_NAME) }
            if (dir == null || dll == null || !dir.exists() || !dll.exists() || dll.length() == 0L) {
                completedThisProcess = true
                verifiedReady = false
                return@withLock false
            }

            val startMs = System.currentTimeMillis()
            val (filesRead, allReadsSucceeded, loaderOk) = withContext(Dispatchers.IO) {
                val topLevelDlls = listTopLevelDlls(dir, dll)
                var readCount = 0
                val chunk = ByteArray(READ_CHUNK_BYTES)

                for (file in topLevelDlls) {
                    try {
                        file.inputStream().use { input ->
                            while (input.read(chunk) != -1) {
                                // Pages file blocks into Windows Standby RAM & warms Defender scan cache
                            }
                        }
                        readCount++
                    } catch (_: Throwable) {
                        // Leave readCount < topLevelDlls.size so verification does not mark state valid
                    }
                }

                val libLoaded = LibMpvLoader.loadOrNull() != null
                Triple(readCount, readCount == topLevelDlls.size, libLoaded)
            }

            val ok = allReadsSucceeded && loaderOk
            verifiedReady = ok
            completedThisProcess = true

            if (ok) {
                saveWarmupStateAtomic(dir, dll)
            }

            val elapsedMs = System.currentTimeMillis() - startMs
            println("[MpvWarmupManager] Warmed $filesRead mpv binary(s) and verified LibMpvLoader=$ok in ${elapsedMs} ms")
            ok
        }
    }

    private fun listTopLevelDlls(dir: File, primaryDll: File): List<File> {
        val entries = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
        return if (entries.any { it.absolutePath == primaryDll.absolutePath }) {
            entries
        } else {
            listOf(primaryDll) + entries
        }
    }

    private fun computeInstallFingerprint(dir: File, dll: File): String {
        val siblings = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
            ?: emptyList()
        val dllCount = siblings.size
        val totalSize = siblings.sumOf { it.length() }
        return "${dll.absolutePath}|${dll.length()}|${dll.lastModified()}|$dllCount|$totalSize"
    }

    private fun getWindowsBootEpochSeconds(): Long {
        return try {
            val uptimeMs = Kernel32.INSTANCE.GetTickCount64()
            (System.currentTimeMillis() - uptimeMs) / 1000L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun getWarmupStateFile(): File {
        val appData = System.getenv("APPDATA")
        val cacheDir = if (!appData.isNullOrBlank()) {
            File(appData, "Clotube/cache")
        } else {
            File(System.getProperty("user.home"), ".clotube/cache")
        }
        if (!cacheDir.exists()) cacheDir.mkdirs()
        return File(cacheDir, STATE_FILE_NAME)
    }

    private fun saveWarmupStateAtomic(dir: File, dll: File) {
        val targetFile = getWarmupStateFile()
        val tmpFile = File(targetFile.parentFile, "$STATE_FILE_NAME.tmp")
        try {
            val props = Properties().apply {
                setProperty("installFingerprint", computeInstallFingerprint(dir, dll))
                setProperty("osBootEpochSec", getWindowsBootEpochSeconds().toString())
                setProperty("verified", "true")
            }
            tmpFile.outputStream().use { out ->
                props.store(out, "Clotube libmpv Cold-Boot Cache State")
            }
            try {
                Files.move(
                    tmpFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (_: Throwable) {
            try { tmpFile.delete() } catch (_: Throwable) {}
        }
    }
}
