package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Headless dedicated child JVM entry point for Clotube Watch Party Chat Server.
 *
 * Launched with `-Xmx<customMB>m` (default `500m`) by [ChatServerLauncher].
 * Security & Lifecycle:
 * - Reads startup configuration from the first line of `stdin` so invite tokens and PINs
 *   never appear on OS command-line inspection tools (`Task Manager` / `wmic`).
 * - Emits newline-delimited JSON [ChatControlEvent] frames to `stdout`.
 * - Runs a parent-EOF watchdog: if Clotube closes or crashes, `stdin` hits EOF and the
 *   server flushes history (when `keepHistoryOnExit` is ON) and exits with zero zombie processes.
 */
object ChatServerMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val gson = Gson()
        val stdoutLock = Any()
        val out = PrintStream(System.out, true, StandardCharsets.UTF_8)
        val exiting = AtomicBoolean(false)

        fun emit(event: ChatControlEvent) {
            val line = gson.toJson(event)
            synchronized(stdoutLock) {
                out.println(line)
                out.flush()
            }
        }

        val reader = BufferedReader(InputStreamReader(System.`in`, StandardCharsets.UTF_8))
        val firstLine = try {
            reader.readLine()
        } catch (_: Exception) {
            null
        }
        if (firstLine.isNullOrBlank()) {
            emit(ChatControlEvent(event = "ERROR", error = "Missing ChatServerStartConfig on stdin"))
            exitProcess(2)
        }

        val config = try {
            gson.fromJson(firstLine, ChatServerStartConfig::class.java)
        } catch (e: Exception) {
            emit(ChatControlEvent(event = "ERROR", error = "Invalid startup config: ${e.message}"))
            exitProcess(2)
        }

        val engine = try {
            ChatServerEngine(
                config = config,
                mode = "child-jvm",
                onEvent = ::emit
            )
        } catch (e: Exception) {
            emit(ChatControlEvent(event = "ERROR", error = "Failed to initialize ChatServerEngine: ${e.message}"))
            exitProcess(3)
        }

        Runtime.getRuntime().addShutdownHook(Thread({
            if (exiting.compareAndSet(false, true)) {
                try { engine.shutdown("jvm_shutdown_hook") } catch (_: Throwable) {}
            }
        }, "ChatServer-ShutdownHook"))

        try {
            engine.start()
        } catch (e: Exception) {
            emit(ChatControlEvent(event = "ERROR", error = "Failed to bind chat server: ${e.message}"))
            exitProcess(4)
        }

        // Control command + parent-EOF watchdog loop.
        try {
            while (true) {
                val line = reader.readLine() ?: break // Parent EOF -> graceful exit!
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val cmd = try {
                    gson.fromJson(trimmed, ChatControlCommand::class.java)
                } catch (_: Exception) {
                    continue
                } ?: continue
                engine.handleControlCommand(cmd)
                if (cmd.cmd.equals("SHUTDOWN", ignoreCase = true) ||
                    cmd.cmd.equals("TRANSFER_DISCARD_STAGING", ignoreCase = true)
                ) {
                    break
                }
            }
        } catch (_: Exception) {
            // Broken pipe -> parent exited.
        } finally {
            if (exiting.compareAndSet(false, true)) {
                try { engine.shutdown("parent_eof") } catch (_: Throwable) {}
            }
            exitProcess(0)
        }
    }
}
