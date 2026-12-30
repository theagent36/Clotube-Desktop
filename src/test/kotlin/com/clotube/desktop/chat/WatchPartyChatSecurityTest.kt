package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchPartyChatSecurityTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("clotube_chat_sec_test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun x25519HkdfAesGcmRoundTripAndTokenBinding() {
        val serverKp = WatchPartyChatCrypto.generateX25519KeyPair()
        val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
        val s1 = WatchPartyChatCrypto.computeSharedSecret(clientKp.private, serverKp.public)
        val s2 = WatchPartyChatCrypto.computeSharedSecret(serverKp.private, clientKp.public)

        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val clientKey = WatchPartyChatCrypto.deriveSessionKey(s1, token)
        val serverKey = WatchPartyChatCrypto.deriveSessionKey(s2, token)
        val wrongTokenKey = WatchPartyChatCrypto.deriveSessionKey(s2, WatchPartyChatCrypto.generateRandomToken(24))

        val blob = WatchPartyChatCrypto.encryptText(clientKey, """{"text":"hello secret"}""")
        assertEquals("""{"text":"hello secret"}""", WatchPartyChatCrypto.decryptText(serverKey, blob.ivBase64, blob.ciphertextBase64))

        assertFailsWith<Exception> {
            WatchPartyChatCrypto.decryptText(wrongTokenKey, blob.ivBase64, blob.ciphertextBase64)
        }
    }

    @Test
    fun chunkedStreamEncryptionEnforcesMaxSize() {
        val key = WatchPartyChatCrypto.hkdfSha256("seed".toByteArray(), "salt".toByteArray(), "info".toByteArray(), 32)
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        val encOut = ByteArrayOutputStream()
        WatchPartyChatCrypto.encryptStream(ByteArrayInputStream(payload), encOut, key, maxPlaintextBytes = 200_000)

        val decOut = ByteArrayOutputStream()
        WatchPartyChatCrypto.decryptStream(ByteArrayInputStream(encOut.toByteArray()), decOut, key, maxPlaintextBytes = 200_000)
        assertTrue(payload.contentEquals(decOut.toByteArray()))

        assertFailsWith<WatchPartyChatCrypto.UploadTooLargeException> {
            WatchPartyChatCrypto.decryptStream(ByteArrayInputStream(encOut.toByteArray()), ByteArrayOutputStream(), key, maxPlaintextBytes = 100_000)
        }
    }

    @Test
    fun securityBouncerEnforcesSubnetsPinsAutoBanAndRateLimits() {
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val lanSec = WatchPartyChatSecurity(
            bindAddress = "192.168.1.10",
            initialSessionToken = token,
            initialPin = "4829",
            initialRequireApproval = true
        )
        assertTrue(lanSec.isRemoteIpAllowed("192.168.1.55"))
        assertTrue(lanSec.isRemoteIpAllowed("127.0.0.1"))
        assertFalse(lanSec.isRemoteIpAllowed("8.8.8.8"))
        assertFalse(lanSec.isRemoteIpAllowed("100.118.41.96"))

        val tsSec = WatchPartyChatSecurity(bindAddress = "100.118.41.96", initialSessionToken = token)
        assertTrue(tsSec.isRemoteIpAllowed("100.64.0.5"))
        assertFalse(tsSec.isRemoteIpAllowed("192.168.1.2"))

        assertTrue(lanSec.verifyPin("4829"))
        assertFalse(lanSec.verifyPin("9999"))

        // Auto-ban after 5 failures within 30s.
        var banned = false
        for (i in 1..5) {
            banned = lanSec.recordAuthFailure("192.168.1.77", "bad pin #$i", nowMs = 10_000L + i)
        }
        assertTrue(banned)
        assertTrue(lanSec.isIpBanned("192.168.1.77", nowMs = 12_000L))
        assertFalse(lanSec.isRemoteIpAllowed("192.168.1.77", nowMs = 12_000L))

        // Rate limiter allows 5 rapid messages then blocks #6.
        repeat(5) { assertTrue(lanSec.allowMessage("p_1", nowMs = 50_000L)) }
        assertFalse(lanSec.allowMessage("p_1", nowMs = 50_000L))
        assertTrue(lanSec.allowMessage("p_1", nowMs = 52_500L))
    }

    @Test
    fun mediaStoreValidatesMagicBytesAndBlocksSpoofedOrOversizeUploads() {
        val store = ChatMediaStore(mediaDir = File(tempDir, "media"), quotaMb = 50)
        // Spoofed executable disguised as .png
        val fakePng = ByteArray(128) { 0x4D }
        assertFailsWith<ChatMediaStore.UnsupportedMediaTypeException> {
            store.storeUpload("evil.png", ByteArrayInputStream(fakePng))
        }

        // Valid minimal WebP magic header
        val webp = "RIFF\u0020\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1) + ByteArray(64)
        val att = store.storeUpload("photo.bin", ByteArrayInputStream(webp))
        assertEquals("image/webp", att.mimeType)
        assertEquals("image", att.kind)
        assertNotNull(store.getEntry(att.mediaId))

        // Valid MP4 header > 10 MB rejected mid-stream
        val oversized = ByteArray(10 * 1024 * 1024 + 64)
        oversized[4] = 'f'.code.toByte()
        oversized[5] = 't'.code.toByte()
        oversized[6] = 'y'.code.toByte()
        oversized[7] = 'p'.code.toByte()
        assertFailsWith<WatchPartyChatCrypto.UploadTooLargeException> {
            store.storeUpload("huge.mp4", ByteArrayInputStream(oversized))
        }

        assertNull(ChatMediaStore.sanitizeMediaId("../../etc/passwd"))
    }

    @Test
    fun endToEndEncryptedWsKnockAndAccountUsernameStamping() {
        val gson = Gson()
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val events = CopyOnWriteArrayList<ChatControlEvent>()
        val knockLatch = CountDownLatch(1)

        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Test Party",
                hostAccountUsername = "host_real@example.com",
                hostDisplayName = "HostNick",
                pin = "1234",
                requireApproval = true,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = true,
                tempRootDir = File(tempDir, "temp/watchparty-chat").absolutePath,
                historyRootDir = File(tempDir, "chat-history").absolutePath
            ),
            onEvent = { ev ->
                events.add(ev)
                if (!ev.pendingKnocks.isNullOrEmpty()) knockLatch.countDown()
            },
            preferInProcessForTests = true
        )

        try {
            val socket = Socket("127.0.0.1", handle.port)
            socket.soTimeout = 5_000
            val inp = BufferedInputStream(socket.getInputStream())
            val out = BufferedOutputStream(socket.getOutputStream())
            val wsKey = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
            out.write(
                (
                    "GET ${ChatProtocolConstants.WS_PATH} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${handle.port}\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $wsKey\r\n" +
                        "Sec-WebSocket-Version: 13\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            out.flush()
            // Skip HTTP 101 headers
            val hdr = StringBuilder()
            while (!hdr.endsWith("\r\n\r\n")) {
                val c = inp.read()
                assertTrue(c >= 0)
                hdr.append(c.toChar())
            }
            assertTrue(hdr.startsWith("HTTP/1.1 101"))

            // Read HELLO
            val hello = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            assertEquals(ChatProtocolConstants.TYPE_HELLO, hello.type)
            assertEquals(true, hello.requirePin)

            // X25519 handshake + encrypted AUTH
            val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
            val serverPub = WatchPartyChatCrypto.decodeX25519PublicKey(hello.serverX25519Pub!!)
            val shared = WatchPartyChatCrypto.computeSharedSecret(clientKp.private, serverPub)
            val sessionKey = WatchPartyChatCrypto.deriveSessionKey(shared, token)
            val innerAuth = ChatEnvelope(
                token = token,
                pin = "1234",
                accountUsername = "guest_real@example.com",
                displayName = "CoolNickname"
            )
            val blob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(innerAuth), aad = "clotube-chat-auth-v1")
            val outerAuth = ChatEnvelope(
                type = ChatProtocolConstants.TYPE_AUTH,
                clientX25519Pub = WatchPartyChatCrypto.encodePublicKey(clientKp.public),
                iv = blob.ivBase64,
                ciphertext = blob.ciphertextBase64
            )
            ChatServerEngine.writeWsTextFrame(out, gson.toJson(outerAuth), masked = true)

            // Should receive AUTH_PENDING (knock-to-join!)
            val pendOuter = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            val pendInner = gson.fromJson(WatchPartyChatCrypto.decryptText(sessionKey, pendOuter.iv!!, pendOuter.ciphertext!!), ChatEnvelope::class.java)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_PENDING, pendInner.type)
            assertTrue(knockLatch.await(3L, TimeUnit.SECONDS))

            // Host approves knock
            handle.sendCommand(ChatControlCommand(cmd = "APPROVE", knockId = pendInner.knockId))

            val authOkOuter = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            val authOk = gson.fromJson(WatchPartyChatCrypto.decryptText(sessionKey, authOkOuter.iv!!, authOkOuter.ciphertext!!), ChatEnvelope::class.java)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, authOk.type)
            assertEquals("guest_real@example.com", authOk.accountUsername)
            assertEquals("CoolNickname", authOk.displayName)

            // Try forging another username in MSG_SEND with valid Layer-2 E2EE -> server MUST stamp canonical accountUsername and stay blind!
            val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
            val msgId = "msg_e2ee_auth_test_1"
            val aad = WatchPartyChatCrypto.buildE2eeAad(msgId = msgId, senderPeerId = authOk.peerId!!)
            val e2eePlain = gson.toJson(ChatE2eeContentPayload(displayName = "CoolNickname", text = "Hey everyone!"))
            val e2eeBlob = WatchPartyChatCrypto.encryptText(roomKey, e2eePlain, aad = aad)
            val sendEnv = ChatEnvelope(
                type = ChatProtocolConstants.TYPE_MSG_SEND,
                targetMsgId = msgId,
                accountUsername = "SPOOFED_ADMIN",
                e2eeVersion = 2,
                e2eeIv = e2eeBlob.ivBase64,
                e2eePayload = e2eeBlob.ciphertextBase64,
                e2eeAad = aad
            )
            val sendBlob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(sendEnv))
            ChatServerEngine.writeWsTextFrame(
                out,
                gson.toJson(ChatEnvelope(type = sendEnv.type, iv = sendBlob.ivBase64, ciphertext = sendBlob.ciphertextBase64)),
                masked = true
            )

            // Drain PARTICIPANTS/SYSTEM until MSG_BROADCAST
            var broadcastMsg: ChatMessageRecord? = null
            for (i in 0 until 5) {
                val outer = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
                val inner = gson.fromJson(WatchPartyChatCrypto.decryptText(sessionKey, outer.iv!!, outer.ciphertext!!), ChatEnvelope::class.java)
                if (inner.type == ChatProtocolConstants.TYPE_MSG_BROADCAST) {
                    broadcastMsg = inner.message
                    break
                }
            }
            assertNotNull(broadcastMsg)
            assertEquals("guest_real@example.com", broadcastMsg!!.senderAccountUsername)
            assertEquals("", broadcastMsg!!.senderDisplayName) // blind server never stores plaintext nickname
            assertEquals("", broadcastMsg!!.text)              // blind server never stores plaintext body
            val decPayload = gson.fromJson(
                WatchPartyChatCrypto.decryptText(roomKey, broadcastMsg!!.e2eeIv!!, broadcastMsg!!.e2eePayload!!, aad = aad),
                ChatE2eeContentPayload::class.java
            )
            assertEquals("CoolNickname", decPayload.displayName)
            assertEquals("Hey everyone!", decPayload.text)
            WatchPartyChatCrypto.zeroize(roomKey)

            socket.close()
        } finally {
            val shut = handle.shutdownAndAwait("test_done")
            assertNotNull(shut?.savedArchiveId)
        }
    }

    @Test
    fun childJvmStartsWithCustomHeapCapAndShutsDownCleanly() {
        val launcher = ChatServerLauncher.findJavaLauncherExecutable()
        assertNotNull(launcher, "Expected JDK java/javaw launcher in test runtime")
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Child JVM Room",
                hostAccountUsername = "host@example.com",
                hostDisplayName = "Host",
                heapCapMb = 128,
                mediaQuotaMb = 50,
                keepHistoryOnExit = false,
                tempRootDir = File(tempDir, "temp/watchparty-chat").absolutePath,
                historyRootDir = File(tempDir, "chat-history").absolutePath,
                hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
            ),
            onEvent = {}
        )
        try {
            assertEquals("child-jvm", handle.mode)
            assertTrue(handle.port in 1..65535)
            assertTrue(handle.isAlive())
        } finally {
            val shut = handle.shutdownAndAwait("test_done")
            assertNotNull(shut)
            assertFalse(handle.isAlive())
        }
    }

    @Test
    fun hostCannotDeleteGuestMessageButGuestCanDeleteOwnMessage() {
        val gson = Gson()
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val bootstrapSecret = WatchPartyChatCrypto.generateRandomToken(24)
        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Delete Permission Test",
                hostAccountUsername = "host_owner@example.com",
                hostDisplayName = "HostOwner",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = false,
                tempRootDir = File(tempDir, "temp/watchparty-chat").absolutePath,
                historyRootDir = File(tempDir, "chat-history").absolutePath,
                hostBootstrapSecret = bootstrapSecret
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        fun openEncryptedSession(account: String, display: String, reconnectKey: String? = null): Triple<Socket, ByteArray, Pair<BufferedInputStream, Pair<BufferedOutputStream, String>>> {
            val socket = Socket("127.0.0.1", handle.port)
            socket.soTimeout = 5_000
            val inp = BufferedInputStream(socket.getInputStream())
            val out = BufferedOutputStream(socket.getOutputStream())
            val wsKey = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
            out.write(
                (
                    "GET ${ChatProtocolConstants.WS_PATH} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${handle.port}\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $wsKey\r\n" +
                        "Sec-WebSocket-Version: 13\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            out.flush()
            val hdr = StringBuilder()
            while (!hdr.endsWith("\r\n\r\n")) {
                val c = inp.read()
                assertTrue(c >= 0)
                hdr.append(c.toChar())
            }
            val hello = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
            val serverPub = WatchPartyChatCrypto.decodeX25519PublicKey(hello.serverX25519Pub!!)
            val sessionKey = WatchPartyChatCrypto.deriveSessionKey(
                WatchPartyChatCrypto.computeSharedSecret(clientKp.private, serverPub),
                token
            )
            val authInner = ChatEnvelope(
                token = token,
                accountUsername = account,
                displayName = display,
                reconnectKey = reconnectKey
            )
            val authBlob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(authInner), aad = "clotube-chat-auth-v1")
            ChatServerEngine.writeWsTextFrame(
                out,
                gson.toJson(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_AUTH,
                        clientX25519Pub = WatchPartyChatCrypto.encodePublicKey(clientKp.public),
                        iv = authBlob.ivBase64,
                        ciphertext = authBlob.ciphertextBase64
                    )
                ),
                masked = true
            )
            val okOuter = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            val okInner = gson.fromJson(WatchPartyChatCrypto.decryptText(sessionKey, okOuter.iv!!, okOuter.ciphertext!!), ChatEnvelope::class.java)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, okInner.type)
            return Triple(socket, sessionKey, inp to (out to okInner.peerId.orEmpty()))
        }

        fun sendEncrypted(out: BufferedOutputStream, key: ByteArray, env: ChatEnvelope) {
            val blob = WatchPartyChatCrypto.encryptText(key, gson.toJson(env))
            ChatServerEngine.writeWsTextFrame(
                out,
                gson.toJson(ChatEnvelope(type = env.type, iv = blob.ivBase64, ciphertext = blob.ciphertextBase64)),
                masked = true
            )
        }

        fun awaitType(inp: BufferedInputStream, key: ByteArray, expectedType: String): ChatEnvelope {
            for (i in 0 until 8) {
                val outer = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
                val inner = gson.fromJson(WatchPartyChatCrypto.decryptText(key, outer.iv!!, outer.ciphertext!!), ChatEnvelope::class.java)
                if (inner.type == expectedType) return inner
            }
            throw AssertionError("Did not receive expected frame type: $expectedType")
        }

        val (hostSock, hostKey, hostIoPair) = openEncryptedSession("host_owner@example.com", "HostOwner", bootstrapSecret)
        val (guestSock, guestKey, guestIoPair) = openEncryptedSession("guest_sender@example.com", "GuestSender")
        val hostIo = hostIoPair.first to hostIoPair.second.first
        val guestIo = guestIoPair.first to guestIoPair.second.first
        val guestPeerId = guestIoPair.second.second
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        try {
            val gMsgId = "msg_del_perm_1"
            val gAad = WatchPartyChatCrypto.buildE2eeAad(msgId = gMsgId, senderPeerId = guestPeerId)
            val gBlob = WatchPartyChatCrypto.encryptText(
                roomKey,
                gson.toJson(ChatE2eeContentPayload(displayName = "GuestSender", text = "Guest private note")),
                aad = gAad
            )
            sendEncrypted(
                guestIo.second,
                guestKey,
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_MSG_SEND,
                    targetMsgId = gMsgId,
                    e2eeVersion = 2,
                    e2eeIv = gBlob.ivBase64,
                    e2eePayload = gBlob.ciphertextBase64,
                    e2eeAad = gAad
                )
            )
            val guestMsg = awaitType(guestIo.first, guestKey, ChatProtocolConstants.TYPE_MSG_BROADCAST).message
            assertNotNull(guestMsg)
            awaitType(hostIo.first, hostKey, ChatProtocolConstants.TYPE_MSG_BROADCAST)

            // Host attempts to delete Guest's message -> MUST be rejected with FORBIDDEN_NOT_SENDER.
            sendEncrypted(
                hostIo.second,
                hostKey,
                ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_DELETE, reqId = "del_host_1", targetMsgId = guestMsg.msgId)
            )
            val errEnv = awaitType(hostIo.first, hostKey, ChatProtocolConstants.TYPE_ERROR)
            assertEquals("FORBIDDEN_NOT_SENDER", errEnv.code)
            assertEquals("del_host_1", errEnv.reqId)

            // Guest deletes own message -> MUST succeed with zero-trace MSG_HARD_DELETED broadcast.
            sendEncrypted(
                guestIo.second,
                guestKey,
                ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_DELETE, targetMsgId = guestMsg.msgId)
            )
            val guestDelEnv = awaitType(guestIo.first, guestKey, ChatServerEngine.TYPE_MSG_HARD_DELETED)
            assertEquals(guestMsg.msgId, guestDelEnv.targetMsgId)
            assertEquals(guestMsg.msgSeq, guestDelEnv.lastSeq)
            assertNull(guestDelEnv.message)
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            try { hostSock.close() } catch (_: Exception) {}
            try { guestSock.close() } catch (_: Exception) {}
            handle.shutdownAndAwait("test_done")
        }
    }

    @Test
    fun e2eeServerIsBlindToSavedMessagesAndMedia() {
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val roomKeySnapshot = roomKey.copyOf()
        val historyRoot = File(tempDir, "e2ee-chat-history")
        val tempChatRoot = File(tempDir, "e2ee-temp/watchparty-chat")

        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Blind Relay Test",
                hostAccountUsername = "host@example.com",
                hostDisplayName = "Host",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = true,
                keepMediaOnExit = true,
                tempRootDir = tempChatRoot.absolutePath,
                historyRootDir = historyRoot.absolutePath,
                hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        val connectedLatch = CountDownLatch(1)
        val msgLatch = CountDownLatch(1)
        var receivedMsg: ChatMessageRecord? = null

        val client = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle.port,
            token = token,
            pin = "",
            accountUsername = "alice@example.com",
            displayName = "AliceSecretNick",
            roomContentKey = roomKey,
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { connectedLatch.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    receivedMsg = msg
                    msgLatch.countDown()
                }
                override fun onMessageEdited(op: ChatMessageRecord) {}
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {}
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        val pngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        val pngFile = File(tempDir, "secret_photo.png").apply { writeBytes(pngBytes) }

        try {
            client.start()
            assertTrue(connectedLatch.await(5L, TimeUnit.SECONDS))

            val attachment = client.uploadMediaFile(pngFile)
            assertTrue(attachment.hasThumb)
            assertNotNull(attachment.mediaEncKeyB64)

            client.sendMessage(text = "TOP_SECRET_E2EE_MESSAGE_9911", attachment = attachment)
            assertTrue(msgLatch.await(5L, TimeUnit.SECONDS))

            val dec = receivedMsg
            assertNotNull(dec)
            assertEquals("TOP_SECRET_E2EE_MESSAGE_9911", dec.text)
            assertEquals("AliceSecretNick", dec.senderDisplayName)
            assertEquals("secret_photo.png", dec.attachment?.fileName)

            // Authorized client holding the per-media key can decrypt both thumbnail & full PNG.
            val thumbBytes = client.downloadThumbBytes(dec.attachment!!)
            assertNotNull(thumbBytes)
            assertEquals("image/jpeg", ChatMediaStore.detectMagicFormat(thumbBytes)?.mimeType)

            val outPng = File(tempDir, "decrypted_out.png")
            client.downloadMediaToFile(dec.attachment!!, outPng)
            assertTrue(pngBytes.contentEquals(outPng.readBytes()))

            // Server shutdown flushes segments + encrypted media archive to historyRoot.
            client.close()
            val shut = handle.shutdownAndAwait("e2ee_test_done")
            assertNotNull(shut?.savedArchiveId)

            val archiveDir = File(historyRoot, shut!!.savedArchiveId!!)
            assertTrue(archiveDir.exists())

            val keyB64 = WatchPartyChatCrypto.encodeKeyBase64(roomKeySnapshot)
            var sawMediaFile = false
            archiveDir.walkTopDown().filter { it.isFile }.forEach { f ->
                if (f.name.endsWith(".jsonl") || f.name.endsWith(".json")) {
                    val txt = f.readText(Charsets.UTF_8)
                    assertFalse(txt.contains("TOP_SECRET_E2EE_MESSAGE_9911"), "Plaintext leaked in ${f.name}")
                    assertFalse(txt.contains("secret_photo.png"), "Filename leaked in ${f.name}")
                    assertFalse(txt.contains("AliceSecretNick"), "Nickname leaked in ${f.name}")
                    assertFalse(txt.contains(keyB64), "Room key leaked in ${f.name}")
                    assertFalse(txt.contains(attachment.mediaEncKeyB64!!), "Media key leaked in ${f.name}")
                } else if (f.parentFile?.name == "media") {
                    sawMediaFile = true
                    assertTrue(f.name.endsWith(".enc"), "Expected opaque .enc file, got ${f.name}")
                    val header = ByteArray(32)
                    f.inputStream().use { it.read(header) }
                    assertNull(ChatMediaStore.detectMagicFormat(header), "Plaintext magic bytes leaked in ${f.name}")
                }
            }
            assertTrue(sawMediaFile)
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            WatchPartyChatCrypto.zeroize(roomKeySnapshot)
            client.close()
            handle.shutdownAndAwait("cleanup")
        }
    }

    @Test
    fun oversizedImageAutoCompressesUnder10MbAndOversizedVideoBlocked() {
        // Synthetic noisy 2200x2200 PNG (> 10 MB uncompressed entropy) that JPEG compresses cleanly.
        val dim = 2200
        val img = java.awt.image.BufferedImage(dim, dim, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val rng = java.util.Random(42L)
        val row = IntArray(dim)
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                row[x] = rng.nextInt(0x1000000)
            }
            img.setRGB(0, y, dim, 1, row, 0, dim)
        }
        val bigPng = File(tempDir, "huge_noisy.png")
        javax.imageio.ImageIO.write(img, "png", bigPng)
        img.flush()
        assertTrue(bigPng.length() > ChatProtocolConstants.MAX_UPLOAD_BYTES, "Expected synthetic PNG > 10 MB, got ${bigPng.length()}")

        val compressed = ChatMediaStore.compressImageToFitLimit(bigPng)
        try {
            assertNotNull(compressed, "Expected >10 MB PNG to auto-compress cleanly")
            assertTrue(compressed.length() in 1..ChatProtocolConstants.MAX_UPLOAD_BYTES, "Compressed image still > 10 MB: ${compressed.length()}")
            val header = ByteArray(16)
            compressed.inputStream().use { it.read(header) }
            assertEquals("image/jpeg", ChatMediaStore.detectMagicFormat(header)?.mimeType)
        } finally {
            compressed?.delete()
        }

        // Videos over 10 MB remain strictly blocked on both plaintext & encrypted blob paths.
        val store = ChatMediaStore(mediaDir = File(tempDir, "vid_media"), quotaMb = 50)
        val bigMp4 = ByteArray((10 * 1024 * 1024) + 512)
        bigMp4[4] = 'f'.code.toByte()
        bigMp4[5] = 't'.code.toByte()
        bigMp4[6] = 'y'.code.toByte()
        bigMp4[7] = 'p'.code.toByte()
        assertFailsWith<WatchPartyChatCrypto.UploadTooLargeException> {
            store.storeUpload("big_clip.mp4", ByteArrayInputStream(bigMp4))
        }
        val hugeEnc = ByteArray((10 * 1024 * 1024) + (300 * 1024))
        assertFailsWith<WatchPartyChatCrypto.UploadTooLargeException> {
            store.storeEncryptedBlob(ByteArrayInputStream(hugeEnc))
        }
    }

    @Test
    fun e2eeMentionsStayEncryptedAndOutOfDiskSegments() {
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val historyRoot = File(tempDir, "e2ee-mention-history")
        val tempChatRoot = File(tempDir, "e2ee-mention-temp/watchparty-chat")

        // Boundary checks: ignore emails and partial prefix collisions; longest name wins.
        val bobPeerId = "peer_secret_bob_777"
        val alexPeerId = "peer_alex_111"
        val alexSmithPeerId = "peer_alex_smith_222"
        val sampleParticipants = listOf(
            ChatParticipant(peerId = alexPeerId, displayName = "Alex"),
            ChatParticipant(peerId = alexSmithPeerId, displayName = "Alex Smith"),
            ChatParticipant(peerId = bobPeerId, displayName = "Bob")
        )
        assertNull(ChatMentionHelper.findAutocompleteQuery("contact name@example.com", 24))
        assertFalse(ChatMentionHelper.containsToken("hi @Alex", "Al"))
        val resolvedLongest = ChatMentionHelper.resolveOutgoingMentions(
            text = "hi @Alex Smith and @Bob email name@example.com",
            participants = sampleParticipants
        )
        assertEquals(listOf(alexSmithPeerId, bobPeerId), resolvedLongest.mentionedPeerIds)
        assertFalse(resolvedLongest.mentionEveryone)

        // Legacy JSON compatibility: missing mention fields default cleanly.
        val legacyRec = Gson().fromJson("""{"msgId":"old1","text":"legacy"}""", ChatMessageRecord::class.java)
        assertTrue(legacyRec.mentionedPeerIds.isEmpty())
        assertFalse(legacyRec.mentionEveryone)

        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "E2EE Mentions Test",
                hostAccountUsername = "host@example.com",
                hostDisplayName = "Host",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = true,
                keepMediaOnExit = false,
                tempRootDir = tempChatRoot.absolutePath,
                historyRootDir = historyRoot.absolutePath,
                hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        val connectedLatch = CountDownLatch(1)
        val msgLatch = CountDownLatch(1)
        var receivedMsg: ChatMessageRecord? = null

        val client = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle.port,
            token = token,
            pin = "",
            accountUsername = "alice@example.com",
            displayName = "Alice",
            roomContentKey = roomKey,
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { connectedLatch.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    receivedMsg = msg
                    msgLatch.countDown()
                }
                override fun onMessageEdited(op: ChatMessageRecord) {}
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {}
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        try {
            client.start()
            assertTrue(connectedLatch.await(5L, TimeUnit.SECONDS))

            client.sendMessage(
                text = "hey @everyone check with @Bob",
                mentionedPeerIds = listOf(bobPeerId),
                mentionEveryone = true
            )
            assertTrue(msgLatch.await(5L, TimeUnit.SECONDS))

            val dec = receivedMsg
            assertNotNull(dec)
            assertEquals(listOf(bobPeerId), dec.mentionedPeerIds)
            assertTrue(dec.mentionEveryone)
            assertTrue(ChatMentionHelper.isMessageTaggedForMe(dec, bobPeerId, "Bob"))

            client.close()
            val shut = handle.shutdownAndAwait("e2ee_mention_test_done")
            assertNotNull(shut?.savedArchiveId)

            val archiveDir = File(historyRoot, shut!!.savedArchiveId!!)
            var sawSegmentFile = false
            archiveDir.walkTopDown().filter { it.isFile && it.name.endsWith(".jsonl") }.forEach { f ->
                sawSegmentFile = true
                val raw = f.readText(Charsets.UTF_8)
                assertFalse(raw.contains(bobPeerId), "Mentioned peerId leaked in ${f.name}")
                assertFalse(raw.contains("\"mentionEveryone\":true"), "mentionEveryone=true leaked in ${f.name}")
                assertFalse(raw.contains("hey @everyone"), "Mention plaintext leaked in ${f.name}")
                for (line in f.readLines(Charsets.UTF_8)) {
                    if (line.isBlank()) continue
                    val diskRec = Gson().fromJson(line, ChatMessageRecord::class.java)
                    assertTrue(diskRec.mentionedPeerIds.isEmpty(), "Disk record exposed mentionedPeerIds in ${f.name}")
                    assertFalse(diskRec.mentionEveryone, "Disk record exposed mentionEveryone in ${f.name}")
                }
            }
            assertTrue(sawSegmentFile, "Expected flushed .jsonl segment in archive")
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            client.close()
            handle.shutdownAndAwait("cleanup")
        }
    }

    @Test
    fun senderOnlyEncryptedEditUsesFreshIvAndBlocksHostOverride() {
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val bootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val historyRoot = File(tempDir, "e2ee-edit-history")
        val tempChatRoot = File(tempDir, "e2ee-edit-temp/watchparty-chat")

        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "E2EE Edit Auth Test",
                hostAccountUsername = "host_edit@example.com",
                hostDisplayName = "HostEdit",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = true,
                keepMediaOnExit = false,
                tempRootDir = tempChatRoot.absolutePath,
                historyRootDir = historyRoot.absolutePath,
                hostBootstrapSecret = bootstrapSecret
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        val hostConnected = CountDownLatch(1)
        val guestConnected = CountDownLatch(1)
        val origReceivedByHost = CountDownLatch(1)
        val origReceivedByGuest = CountDownLatch(1)
        val editReceivedByHost = CountDownLatch(1)
        val hostEditErrorLatch = CountDownLatch(1)
        val missingEditErrorLatch = CountDownLatch(1)

        var hostOrigMsg: ChatMessageRecord? = null
        var guestOrigMsg: ChatMessageRecord? = null
        var hostEditedOp: ChatMessageRecord? = null
        val hostErrors = CopyOnWriteArrayList<String>()

        val hostClient = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle.port,
            token = token,
            pin = "",
            accountUsername = "host_edit@example.com",
            displayName = "HostEdit",
            initialReconnectKey = bootstrapSecret,
            roomContentKey = roomKey.copyOf(),
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { hostConnected.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    if (msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                        hostOrigMsg = msg
                        origReceivedByHost.countDown()
                    }
                }
                override fun onMessageEdited(op: ChatMessageRecord) {
                    hostEditedOp = op
                    editReceivedByHost.countDown()
                }
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {
                    hostErrors.add(message)
                    if (hostEditErrorLatch.count > 0) hostEditErrorLatch.countDown()
                    else missingEditErrorLatch.countDown()
                }
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        val guestClient = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle.port,
            token = token,
            pin = "",
            accountUsername = "guest_edit@example.com",
            displayName = "GuestEdit",
            roomContentKey = roomKey.copyOf(),
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { guestConnected.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    if (msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                        guestOrigMsg = msg
                        origReceivedByGuest.countDown()
                    }
                }
                override fun onMessageEdited(op: ChatMessageRecord) {}
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {}
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        try {
            hostClient.start()
            guestClient.start()
            assertTrue(hostConnected.await(5L, TimeUnit.SECONDS))
            assertTrue(guestConnected.await(5L, TimeUnit.SECONDS))

            val oldSecret = "ORIGINAL_SECRET_DRAFT_1111"
            val newSecret = "EDITED_SECRET_TEXT_2222 @HostEdit"
            guestClient.sendMessage(text = oldSecret)

            assertTrue(origReceivedByHost.await(5L, TimeUnit.SECONDS))
            assertTrue(origReceivedByGuest.await(5L, TimeUnit.SECONDS))
            val orig = guestOrigMsg
            assertNotNull(orig)
            assertEquals(oldSecret, hostOrigMsg?.text)
            assertEquals(0, orig.editRevision)

            // Host attempts to edit Guest's message -> MUST be rejected with FORBIDDEN_NOT_SENDER.
            hostClient.sendEdit(
                targetMsgId = orig.msgId,
                newText = "HOST_SHOULD_NOT_EDIT",
                targetMsgSeq = orig.msgSeq,
                nextEditRevision = 1
            )
            assertTrue(hostEditErrorLatch.await(5L, TimeUnit.SECONDS))
            assertTrue(hostErrors.first().contains("own messages", ignoreCase = true))

            // Editing a nonexistent message -> structured NOT_FOUND_OR_DELETED error.
            hostClient.sendEdit(
                targetMsgId = "nonexistent_msg_id",
                newText = "Ghost edit",
                targetMsgSeq = 999L,
                nextEditRevision = 1
            )
            assertTrue(missingEditErrorLatch.await(5L, TimeUnit.SECONDS))
            assertTrue(hostErrors.last().contains("no longer exists", ignoreCase = true))

            // Guest edits own message -> recipient decrypts updated text, updated mention, revision=1, fresh IV & ciphertext.
            val hostPeerId = hostClient.peerId
            guestClient.sendEdit(
                targetMsgId = orig.msgId,
                newText = newSecret,
                mentionedPeerIds = listOf(hostPeerId),
                mentionEveryone = false,
                targetMsgSeq = orig.msgSeq,
                nextEditRevision = 1
            )
            assertTrue(editReceivedByHost.await(5L, TimeUnit.SECONDS))
            val edited = hostEditedOp
            assertNotNull(edited)
            assertEquals(orig.msgId, edited.targetMsgId)
            assertEquals(orig.msgSeq, edited.targetMsgSeq)
            assertEquals(newSecret, edited.text)
            assertEquals(listOf(hostPeerId), edited.mentionedPeerIds)
            assertEquals(1, edited.editRevision)
            assertNotNull(edited.editedAtMs)
            assertTrue(edited.e2eeIv != orig.e2eeIv, "Edit must use a fresh random 12-byte GCM IV")
            assertTrue(edited.e2eePayload != orig.e2eePayload, "Edit ciphertext must differ from original")

            // Flush segments to disk and verify ZERO plaintext of either old or edited text leaked.
            hostClient.close()
            guestClient.close()
            val shut = handle.shutdownAndAwait("e2ee_edit_test_done")
            assertNotNull(shut?.savedArchiveId)

            val archiveDir = File(historyRoot, shut!!.savedArchiveId!!)
            var sawSegment = false
            archiveDir.walkTopDown().filter { it.isFile && it.name.endsWith(".jsonl") }.forEach { f ->
                sawSegment = true
                val raw = f.readText(Charsets.UTF_8)
                assertFalse(raw.contains(oldSecret), "Old plaintext leaked in ${f.name}")
                assertFalse(raw.contains("EDITED_SECRET_TEXT_2222"), "Edited plaintext leaked in ${f.name}")
                assertFalse(raw.contains("HOST_SHOULD_NOT_EDIT"), "Rejected host edit leaked in ${f.name}")
                assertFalse(raw.contains(hostPeerId) && raw.contains("\"mentionedPeerIds\":[\"$hostPeerId"), "Mentioned peerId leaked in ${f.name}")
            }
            assertTrue(sawSegment, "Expected flushed .jsonl segment")
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            hostClient.close()
            guestClient.close()
            handle.shutdownAndAwait("cleanup")
        }
    }

    @Test
    fun closeAndResumeWithPassphraseDecryptsHistoryEditsMentionsAndMedia() {
        val passphrase = "CorrectHorseBatteryStaple!"
        val token1 = WatchPartyChatCrypto.generateRandomToken(24)
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val roomKeyB64 = WatchPartyChatCrypto.encodeKeyBase64(roomKey)
        val historyRoot = File(tempDir, "resume-e2ee-history")
        val tempChatRoot = File(tempDir, "resume-e2ee-temp/watchparty-chat")

        // Session 1: send text+emoji+@mention, edit it, upload real PNG media, then close & wipe RAM keys.
        val handle1 = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token1,
                roomTitle = "Resumable Room",
                hostAccountUsername = "host_res@example.com",
                hostDisplayName = "HostRes",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 50,
                keepHistoryOnExit = true,
                keepMediaOnExit = true,
                tempRootDir = tempChatRoot.absolutePath,
                historyRootDir = historyRoot.absolutePath,
                hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        val archiveId = handle1.roomArchiveId
        val manifest = WatchPartyChatCrypto.createArchiveKeyManifest(
            roomArchiveId = archiveId,
            roomKey = roomKey,
            passphrase = passphrase.toCharArray(),
            dpapiLocal = false
        )
        ChatHistorySpillStore.stampArchiveKeyManifest(historyRoot, archiveId, "Resumable Room", manifest)

        val c1Connected = CountDownLatch(1)
        val c1Msgs = CopyOnWriteArrayList<ChatMessageRecord>()
        val c1EditedLatch = CountDownLatch(1)
        val c1TwoMsgsLatch = CountDownLatch(2)

        val client1 = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle1.port,
            token = token1,
            pin = "",
            accountUsername = "alice_res@example.com",
            displayName = "AliceRes",
            roomContentKey = roomKey.copyOf(),
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { c1Connected.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    if (msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                        c1Msgs.add(msg)
                        c1TwoMsgsLatch.countDown()
                    }
                }
                override fun onMessageEdited(op: ChatMessageRecord) { c1EditedLatch.countDown() }
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {}
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        val pngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        val pngFile = File(tempDir, "resume_photo.png").apply { writeBytes(pngBytes) }

        val savedSeqBeforeClose: Long
        try {
            client1.start()
            assertTrue(c1Connected.await(5L, TimeUnit.SECONDS))

            client1.sendMessage(
                text = "OLD_TEXT_BEFORE_EDIT 🔥",
                mentionedPeerIds = listOf("peer_tagged_9"),
                mentionEveryone = true
            )
            val attachment = client1.uploadMediaFile(pngFile)
            client1.sendMessage(text = "MEDIA_CAPTION_RESUME_42", attachment = attachment)
            assertTrue(c1TwoMsgsLatch.await(5L, TimeUnit.SECONDS))

            val textMsg = c1Msgs.first { it.text.contains("OLD_TEXT_BEFORE_EDIT") }
            client1.sendEdit(
                targetMsgId = textMsg.msgId,
                newText = "UPDATED_TEXT_AFTER_EDIT @everyone",
                mentionedPeerIds = listOf("peer_tagged_9"),
                mentionEveryone = true,
                targetMsgSeq = textMsg.msgSeq,
                nextEditRevision = 1
            )
            assertTrue(c1EditedLatch.await(5L, TimeUnit.SECONDS))

            client1.close()
            val shut = handle1.shutdownAndAwait("session1_closed")
            assertNotNull(shut?.savedArchiveId)
            val meta = ChatHistorySpillStore.readArchiveMeta(historyRoot, archiveId)
            assertNotNull(meta)
            assertTrue(meta.hasKeyCheck)
            assertFalse(meta.isLegacyUnrecoverable)
            assertEquals(WatchPartyChatCrypto.ARCHIVE_KEY_MODE_PASSPHRASE, meta.keyMode)
            savedSeqBeforeClose = meta.lastSeq

            // Wipe original RAM key completely to prove Resume unlocks solely from passphrase + non-secret manifest.
            WatchPartyChatCrypto.zeroize(roomKey)

            // Wrong passphrase MUST fail keyCheck cleanly.
            assertNull(WatchPartyChatCrypto.unlockArchiveRoomKeyWithSecret("WrongPassphrase!", meta))

            // Correct passphrase unlocks exact original Room Content Key.
            val unlockedKey = WatchPartyChatCrypto.unlockArchiveRoomKeyWithSecret(passphrase, meta)
            assertNotNull(unlockedKey)

            // Session 2: Resume with brand-new roomToken and new peerId.
            val token2 = WatchPartyChatCrypto.generateRandomToken(24)
            val handle2 = ChatServerLauncher.launch(
                config = ChatServerStartConfig(
                    bindAddress = "127.0.0.1",
                    port = 0,
                    sessionToken = token2,
                    roomTitle = "Resumable Room",
                    hostAccountUsername = "host_res@example.com",
                    hostDisplayName = "HostRes",
                    requireApproval = false,
                    heapCapMb = 256,
                    mediaQuotaMb = 50,
                    keepHistoryOnExit = true,
                    keepMediaOnExit = true,
                    tempRootDir = tempChatRoot.absolutePath,
                    historyRootDir = historyRoot.absolutePath,
                    resumeRoomArchiveId = archiveId,
                    hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
                ),
                onEvent = {},
                preferInProcessForTests = true
            )

            val c2Connected = CountDownLatch(1)
            val c2NewMsgLatch = CountDownLatch(1)
            var resumedTail: List<ChatMessageRecord> = emptyList()
            var newMsgAfterResume: ChatMessageRecord? = null

            val client2 = WatchPartyChatClient(
                host = "127.0.0.1",
                port = handle2.port,
                token = token2,
                pin = "",
                accountUsername = "bob_res@example.com",
                displayName = "BobRes",
                roomContentKey = unlockedKey.copyOf(),
                listener = object : WatchPartyChatClient.Listener {
                    override fun onConnecting() {}
                    override fun onKnocking(knockId: String, roomTitle: String) {}
                    override fun onConnected(authOk: ChatEnvelope) {
                        resumedTail = authOk.messages.orEmpty()
                        c2Connected.countDown()
                    }
                    override fun onReconnecting(attempt: Int) {}
                    override fun onMessageAdded(msg: ChatMessageRecord) {
                        if (msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                            newMsgAfterResume = msg
                            c2NewMsgLatch.countDown()
                        }
                    }
                    override fun onMessageEdited(op: ChatMessageRecord) {}
                    override fun onMessageDeleted(op: ChatMessageRecord) {}
                    override fun onReactionToggled(op: ChatMessageRecord) {}
                    override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                    override fun onSystemEvent(msg: ChatMessageRecord) {}
                    override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                    override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                    override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                    override fun onError(message: String) {}
                    override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
                }
            )

            try {
                client2.start()
                assertTrue(c2Connected.await(5L, TimeUnit.SECONDS))

                val restoredEdited = resumedTail.firstOrNull { it.msgId == textMsg.msgId }
                assertNotNull(restoredEdited)
                assertEquals("UPDATED_TEXT_AFTER_EDIT @everyone", restoredEdited.text)
                assertEquals(1, restoredEdited.editRevision)
                assertEquals(listOf("peer_tagged_9"), restoredEdited.mentionedPeerIds)
                assertTrue(restoredEdited.mentionEveryone)

                val restoredMediaMsg = resumedTail.firstOrNull { it.text == "MEDIA_CAPTION_RESUME_42" }
                assertNotNull(restoredMediaMsg?.attachment)
                val thumbBytes = client2.downloadThumbBytes(restoredMediaMsg!!.attachment!!)
                assertNotNull(thumbBytes)
                assertEquals("image/jpeg", ChatMediaStore.detectMagicFormat(thumbBytes)?.mimeType)
                val restoredOutPng = File(tempDir, "resumed_out.png")
                client2.downloadMediaToFile(restoredMediaMsg.attachment!!, restoredOutPng)
                assertTrue(pngBytes.contentEquals(restoredOutPng.readBytes()))

                // New message continues strictly at lastSeq + 1 and decrypts cleanly.
                client2.sendMessage(text = "AFTER_RESUME_MESSAGE_99")
                assertTrue(c2NewMsgLatch.await(5L, TimeUnit.SECONDS))
                assertNotNull(newMsgAfterResume)
                assertEquals("AFTER_RESUME_MESSAGE_99", newMsgAfterResume!!.text)
                assertTrue(newMsgAfterResume!!.msgSeq > savedSeqBeforeClose)

                // Verify ZERO plaintext messages, media magic bytes, passphrases, or raw keys on disk.
                client2.close()
                handle2.shutdownAndAwait("session2_closed")
                val archiveDir = File(historyRoot, archiveId)
                archiveDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    if (f.name.endsWith(".jsonl") || f.name.endsWith(".json")) {
                        val txt = f.readText(Charsets.UTF_8)
                        assertFalse(txt.contains("OLD_TEXT_BEFORE_EDIT"), "Old text leaked in ${f.name}")
                        assertFalse(txt.contains("UPDATED_TEXT_AFTER_EDIT"), "Edited text leaked in ${f.name}")
                        assertFalse(txt.contains("MEDIA_CAPTION_RESUME_42"), "Caption leaked in ${f.name}")
                        assertFalse(txt.contains("AFTER_RESUME_MESSAGE_99"), "Resumed text leaked in ${f.name}")
                        assertFalse(txt.contains(passphrase), "Passphrase leaked in ${f.name}")
                        assertFalse(txt.contains(roomKeyB64), "Raw room key leaked in ${f.name}")
                    } else if (f.parentFile?.name == "media") {
                        val hdr = ByteArray(32)
                        f.inputStream().use { it.read(hdr) }
                        assertNull(ChatMediaStore.detectMagicFormat(hdr), "Media magic bytes leaked in ${f.name}")
                    }
                }
            } finally {
                WatchPartyChatCrypto.zeroize(unlockedKey)
                client2.close()
                handle2.shutdownAndAwait("cleanup2")
            }
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            client1.close()
            handle1.shutdownAndAwait("cleanup1")
        }
    }

    @Test
    fun multiImageStagingCapTwentyAttachmentE2eeAndLegacyCompat() {
        val pngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )

        // (a) Staging 25 images caps strictly at 20 with 5 skipped and cleans temp draft files.
        val sourceFiles = (1..25).map { idx ->
            File(tempDir, "stage_$idx.png").apply { writeBytes(pngBytes) }
        }
        WatchPartyChatManager.clearPendingImages()
        val stageResult = WatchPartyChatManager.stageImagesBlocking(sourceFiles, capturedAtPosMs = 12_345L)
        assertEquals(20, stageResult.addedCount)
        assertEquals(5, stageResult.skippedForCap)
        assertEquals(0, stageResult.rejectedCount)
        assertEquals(20, WatchPartyChatManager.pendingImageAttachments.size)
        val draftTempPaths = WatchPartyChatManager.pendingImageAttachments.map { it.tempFile }
        assertTrue(draftTempPaths.all { it.exists() })
        WatchPartyChatManager.clearPendingImages()
        assertEquals(0, WatchPartyChatManager.pendingImageAttachments.size)
        assertTrue(draftTempPaths.none { it.exists() })

        // (c) Legacy single-attachment message JSON deserializes cleanly via allAttachments.
        val legacyJson = """{"msgId":"legacy_single","attachment":{"mediaId":"m_legacy_1","fileName":"old.png","kind":"image","sizeBytes":123}}"""
        val legacyRec = Gson().fromJson(legacyJson, ChatMessageRecord::class.java)
        assertEquals(1, legacyRec.allAttachments.size)
        assertEquals("m_legacy_1", legacyRec.allAttachments.first().mediaId)

        // (b) Single Layer-2 E2EE message with 20 attachment descriptors + comment + @mention round-trips blindly.
        val token = WatchPartyChatCrypto.generateRandomToken(24)
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val historyRoot = File(tempDir, "multi20-history")
        val tempChatRoot = File(tempDir, "multi20-temp/watchparty-chat")

        val handle = ChatServerLauncher.launch(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Multi 20 Test",
                hostAccountUsername = "host_m20@example.com",
                hostDisplayName = "HostM20",
                requireApproval = false,
                heapCapMb = 256,
                mediaQuotaMb = 100,
                keepHistoryOnExit = true,
                keepMediaOnExit = true,
                tempRootDir = tempChatRoot.absolutePath,
                historyRootDir = historyRoot.absolutePath,
                hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(16)
            ),
            onEvent = {},
            preferInProcessForTests = true
        )

        val connectedLatch = CountDownLatch(1)
        val receivedLatch = CountDownLatch(1)
        var receivedMsg: ChatMessageRecord? = null

        val client = WatchPartyChatClient(
            host = "127.0.0.1",
            port = handle.port,
            token = token,
            pin = "",
            accountUsername = "alice_m20@example.com",
            displayName = "AliceM20",
            roomContentKey = roomKey.copyOf(),
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {}
                override fun onKnocking(knockId: String, roomTitle: String) {}
                override fun onConnected(authOk: ChatEnvelope) { connectedLatch.countDown() }
                override fun onReconnecting(attempt: Int) {}
                override fun onMessageAdded(msg: ChatMessageRecord) {
                    if (msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                        receivedMsg = msg
                        receivedLatch.countDown()
                    }
                }
                override fun onMessageEdited(op: ChatMessageRecord) {}
                override fun onMessageDeleted(op: ChatMessageRecord) {}
                override fun onReactionToggled(op: ChatMessageRecord) {}
                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {}
                override fun onSystemEvent(msg: ChatMessageRecord) {}
                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {}
                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {}
                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {}
                override fun onError(message: String) {}
                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {}
            }
        )

        try {
            client.start()
            assertTrue(connectedLatch.await(5L, TimeUnit.SECONDS))

            val uploaded = (1..20).map { idx ->
                val f = File(tempDir, "secret_multi_$idx.png").apply { writeBytes(pngBytes) }
                client.uploadMediaFile(f)
            }
            assertEquals(20, uploaded.size)

            client.sendMessage(
                text = "BATCH_SECRET_COMMENT_20 @everyone",
                attachments = uploaded,
                mentionedPeerIds = listOf("peer_m20_target"),
                mentionEveryone = true
            )
            assertTrue(receivedLatch.await(5L, TimeUnit.SECONDS))

            val dec = receivedMsg
            assertNotNull(dec)
            assertEquals("BATCH_SECRET_COMMENT_20 @everyone", dec.text)
            assertEquals(20, dec.allAttachments.size)
            assertEquals(uploaded.map { it.mediaId }, dec.allAttachments.map { it.mediaId })
            assertEquals(listOf("peer_m20_target"), dec.mentionedPeerIds)
            assertTrue(dec.mentionEveryone)
            assertEquals("secret_multi_20.png", dec.allAttachments.last().fileName)

            client.close()
            val shut = handle.shutdownAndAwait("multi20_done")
            assertNotNull(shut?.savedArchiveId)
            val archiveDir = File(historyRoot, shut!!.savedArchiveId!!)
            var sawSegment = false
            archiveDir.walkTopDown().filter { it.isFile && it.name.endsWith(".jsonl") }.forEach { f ->
                sawSegment = true
                val raw = f.readText(Charsets.UTF_8)
                assertFalse(raw.contains("BATCH_SECRET_COMMENT_20"), "Comment leaked in ${f.name}")
                assertFalse(raw.contains("secret_multi_20.png"), "Filename leaked in ${f.name}")
                assertFalse(raw.contains("peer_m20_target"), "Mention peerId leaked in ${f.name}")
                uploaded.forEach { att ->
                    assertFalse(raw.contains(att.mediaEncKeyB64!!), "Media key leaked in ${f.name}")
                }
            }
            assertTrue(sawSegment)
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            client.close()
            handle.shutdownAndAwait("cleanup")
        }
    }
}
