package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Spawns Clotube's decoupled Watch Party Chat Server in a dedicated headless child JVM
 * (`-Xmx<customMB>m`, default `500m`) whenever a Java launcher executable is available
 * (both `.\gradlew.bat run` and MSI builds patched with `javaw.exe`/`java.exe`).
 *
 * Safety-net fallback: if an installation ever lacks `javaw.exe`/`java.exe`, launches the
 * exact same [ChatServerEngine] in-process with byte-accounted memory thresholds and disk
 * spillover so Chat Host can never fail to start.
 */
object ChatServerLauncher {

    interface ChatServerHandle {
        val mode: String // "child-jvm" | "in-process-fallback"
        val bindAddress: String
        val port: Int
        val inviteUrl: String
        val roomArchiveId: String
        val isStaging: Boolean get() = false
        val serverX25519Pub: String get() = ""
        fun sendCommand(cmd: ChatControlCommand)
        fun shutdownAndAwait(reason: String = "chat_host_closed", timeoutMs: Long = 2_200L): ChatControlEvent?
        fun isAlive(): Boolean
    }

    /**
     * Launches a dedicated staging chat server instance (child JVM or in-process fallback)
     * with a fresh ephemeral port, room token, X25519 transport keypair, and one-time
     * `transferToken` delivered strictly over stdin.
     */
    fun launchStaging(
        bindAddress: String,
        roomTitle: String,
        hostAccountUsername: String,
        hostDisplayName: String,
        heapCapMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
        mediaQuotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB,
        tempRootDir: String = "",
        historyRootDir: String = "",
        hostBootstrapSecret: String,
        transferToken: String,
        transferEpoch: Long,
        transferOfferId: String,
        onEvent: (ChatControlEvent) -> Unit,
        preferInProcessForTests: Boolean = false
    ): ChatServerHandle {
        val config = ChatServerStartConfig(
            bindAddress = bindAddress,
            port = 0,
            sessionToken = WatchPartyChatCrypto.generateRandomToken(24),
            roomTitle = roomTitle,
            hostAccountUsername = hostAccountUsername,
            hostDisplayName = hostDisplayName,
            requireApproval = true,
            heapCapMb = heapCapMb,
            mediaQuotaMb = mediaQuotaMb,
            keepHistoryOnExit = false,
            keepMediaOnExit = false,
            tempRootDir = tempRootDir,
            historyRootDir = historyRootDir,
            hostBootstrapSecret = hostBootstrapSecret,
            stagingMode = true,
            transferToken = transferToken,
            transferEpoch = transferEpoch,
            transferOfferId = transferOfferId
        )
        return launch(config = config, onEvent = onEvent, preferInProcessForTests = preferInProcessForTests)
    }

    fun findJavaLauncherExecutable(): File? {
        val javaHome = System.getProperty("java.home").orEmpty()
        val isWin = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val names = if (isWin) listOf("javaw.exe", "java.exe") else listOf("java")

        val candidates = mutableListOf<File>()
        if (javaHome.isNotBlank()) {
            val bin = File(javaHome, "bin")
            names.forEach { candidates.add(File(bin, it)) }
        }
        // Installed jpackage MSI fallback layout relative to app launcher.
        System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { appPath ->
            val installRoot = File(appPath).parentFile
            if (installRoot != null) {
                names.forEach { candidates.add(File(installRoot, "runtime/bin/$it")) }
            }
        }
        return candidates.firstOrNull { it.exists() && it.isFile }
    }

    fun launch(
        config: ChatServerStartConfig,
        onEvent: (ChatControlEvent) -> Unit,
        preferInProcessForTests: Boolean = false
    ): ChatServerHandle {
        val launcherExe = if (preferInProcessForTests) null else findJavaLauncherExecutable()
        val classpath = System.getProperty("java.class.path").orEmpty()

        if (launcherExe != null && classpath.isNotBlank()) {
            try {
                return launchChildJvm(launcherExe, classpath, config, onEvent)
            } catch (e: Exception) {
                System.err.println("[ChatServerLauncher] Child JVM launch failed (${e.message}); falling back to in-process spillover engine.")
            }
        } else if (!preferInProcessForTests) {
            System.err.println("[ChatServerLauncher] Standalone java/javaw launcher not found in runtime/bin; using in-process spillover engine.")
        }

        return launchInProcessFallback(config, onEvent)
    }

    private fun launchChildJvm(
        launcherExe: File,
        classpath: String,
        config: ChatServerStartConfig,
        onEvent: (ChatControlEvent) -> Unit
    ): ChatServerHandle {
        val gson = Gson()
        val clampedMb = ChatProtocolConstants.clampHeapCapMb(config.heapCapMb)
        val cmdArgs = listOf(
            launcherExe.absolutePath,
            "-XX:+UseG1GC",
            "-Xms32m",
            "-Xmx${clampedMb}m",
            "-XX:MaxGCPauseMillis=20",
            "-Dfile.encoding=UTF-8",
            "-Djava.awt.headless=true",
            "-Djava.net.preferIPv4Stack=true",
            "-cp", classpath,
            "com.clotube.desktop.chat.ChatServerMain"
        )

        val process = ProcessBuilder(cmdArgs)
            .redirectErrorStream(false)
            .start()

        val writer = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
        val writerLock = Any()
        val readyLatch = CountDownLatch(1)
        val shutdownLatch = CountDownLatch(1)
        val closed = AtomicBoolean(false)

        val readyEvent = AtomicReference<ChatControlEvent?>(null)
        val errorEvent = AtomicReference<ChatControlEvent?>(null)
        val shutdownEvent = AtomicReference<ChatControlEvent?>(null)
        val stagingFlag = AtomicBoolean(config.stagingMode)
        val liveInviteUrl = AtomicReference<String>("")

        val stdoutReader = Thread({
            try {
                BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        val ev = try {
                            gson.fromJson(trimmed, ChatControlEvent::class.java)
                        } catch (_: Exception) {
                            continue
                        } ?: continue
                        when (ev.event) {
                            "READY" -> {
                                stagingFlag.set(ev.staging == true)
                                ev.inviteUrl?.takeIf { it.isNotBlank() }?.let { liveInviteUrl.set(it) }
                                readyEvent.set(ev)
                                readyLatch.countDown()
                            }
                            "TRANSFER_PROMOTED" -> {
                                stagingFlag.set(false)
                                ev.inviteUrl?.takeIf { it.isNotBlank() }?.let { liveInviteUrl.set(it) }
                            }
                            "ERROR" -> {
                                if (readyEvent.get() == null) {
                                    errorEvent.set(ev)
                                    readyLatch.countDown()
                                }
                            }
                            "SHUTDOWN_COMPLETE" -> {
                                shutdownEvent.set(ev)
                                shutdownLatch.countDown()
                            }
                        }
                        try { onEvent(ev) } catch (_: Throwable) {}
                    }
                }
            } catch (_: Exception) {
            } finally {
                readyLatch.countDown()
                shutdownLatch.countDown()
            }
        }, "ChatServerLauncher-Stdout").apply {
            isDaemon = true
            start()
        }

        Thread({
            try {
                BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        System.err.println("[ChatServerJVM] $line")
                    }
                }
            } catch (_: Exception) {}
        }, "ChatServerLauncher-Stderr").apply {
            isDaemon = true
            start()
        }

        // Send startup config securely over stdin (never in CLI args).
        synchronized(writerLock) {
            writer.write(gson.toJson(config.copy(heapCapMb = clampedMb)))
            writer.newLine()
            writer.flush()
        }

        if (!readyLatch.await(8L, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IllegalStateException("Chat server child JVM timed out waiting for READY")
        }
        val ready = readyEvent.get() ?: throw IllegalStateException(errorEvent.get()?.error ?: "Chat server child JVM exited before READY")

        return object : ChatServerHandle {
            override val mode: String = "child-jvm"
            override val bindAddress: String = ready.bindAddress ?: config.bindAddress
            override val port: Int = ready.port ?: 0
            override val inviteUrl: String
                get() = liveInviteUrl.get().ifBlank { ready.inviteUrl.orEmpty() }
            override val roomArchiveId: String = ready.roomArchiveId.orEmpty()
            override val isStaging: Boolean
                get() = stagingFlag.get()
            override val serverX25519Pub: String = ready.serverX25519Pub.orEmpty()

            override fun sendCommand(cmd: ChatControlCommand) {
                if (closed.get() || !process.isAlive) return
                try {
                    synchronized(writerLock) {
                        writer.write(gson.toJson(cmd))
                        writer.newLine()
                        writer.flush()
                    }
                } catch (_: Exception) {}
            }

            override fun shutdownAndAwait(reason: String, timeoutMs: Long): ChatControlEvent? {
                if (!closed.compareAndSet(false, true)) return shutdownEvent.get()
                try {
                    synchronized(writerLock) {
                        writer.write(gson.toJson(ChatControlCommand(cmd = "SHUTDOWN", reason = reason)))
                        writer.newLine()
                        writer.flush()
                        writer.close()
                    }
                } catch (_: Exception) {}
                shutdownLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
                if (!process.waitFor(400L, TimeUnit.MILLISECONDS)) {
                    process.destroy()
                    if (!process.waitFor(300L, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly()
                    }
                }
                stdoutReader.interrupt()
                return shutdownEvent.get()
            }

            override fun isAlive(): Boolean = !closed.get() && process.isAlive
        }
    }

    private fun launchInProcessFallback(
        config: ChatServerStartConfig,
        onEvent: (ChatControlEvent) -> Unit
    ): ChatServerHandle {
        val closed = AtomicBoolean(false)
        val lastShutdownEvent = AtomicReference<ChatControlEvent?>(null)
        val engine = ChatServerEngine(
            config = config,
            mode = "in-process-fallback",
            onEvent = { ev ->
                if (ev.event == "SHUTDOWN_COMPLETE") {
                    lastShutdownEvent.set(ev)
                }
                onEvent(ev)
            }
        )
        val port = engine.start()

        return object : ChatServerHandle {
            override val mode: String = "in-process-fallback"
            override val bindAddress: String = config.bindAddress
            override val port: Int = port
            override val inviteUrl: String
                get() = engine.inviteUrl
            override val roomArchiveId: String = engine.spillStore.roomArchiveId
            override val isStaging: Boolean
                get() = engine.isStaging()
            override val serverX25519Pub: String
                get() = engine.transportPublicKeyBase64()

            override fun sendCommand(cmd: ChatControlCommand) {
                if (closed.get()) return
                engine.handleControlCommand(cmd)
            }

            override fun shutdownAndAwait(reason: String, timeoutMs: Long): ChatControlEvent? {
                if (!closed.compareAndSet(false, true)) return lastShutdownEvent.get()
                val meta = engine.shutdown(reason)
                return lastShutdownEvent.get() ?: ChatControlEvent(
                    event = "SHUTDOWN_COMPLETE",
                    savedArchiveId = meta?.roomArchiveId,
                    savedMessageCount = meta?.totalMessages
                )
            }

            override fun isAlive(): Boolean = !closed.get()
        }
    }
}
