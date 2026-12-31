package com.clotube.desktop.chat

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JDK 21 application-layer encryption for Clotube Watch Party Chat:
 * - X25519 ephemeral ECDH key exchange (zero certs, zero new Gradle dependencies)
 * - HKDF-SHA256 bound to SHA-256(roomToken) so MITM attackers without the invite token cannot
 *   derive the session key
 * - AES-256-GCM authenticated encryption for WebSocket JSON envelopes AND chunked 64 KB media
 *   streams over raw Wi-Fi / LAN
 */
object WatchPartyChatCrypto {

    private const val AES_GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val KEY_BYTES = 32
    private const val HMAC_ALG = "HmacSHA256"

    private val AUTH_INFO = "clotube-chat-v1".toByteArray(StandardCharsets.UTF_8)
    private val MEDIA_INFO = "clotube-chat-media-v1".toByteArray(StandardCharsets.UTF_8)
    private val OPEN_CHAT_RELAY_INFO = "clotube-chat-invite-relay-v1".toByteArray(StandardCharsets.UTF_8)
    private val secureRandom = SecureRandom()

    data class EncryptedBlob(
        val ivBase64: String,
        val ciphertextBase64: String
    )

    fun generateX25519KeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("X25519")
        return kpg.generateKeyPair()
    }

    fun encodePublicKey(publicKey: PublicKey): String {
        return Base64.getEncoder().encodeToString(publicKey.encoded)
    }

    fun decodeX25519PublicKey(base64Key: String): PublicKey {
        val bytes = Base64.getDecoder().decode(base64Key)
        val kf = KeyFactory.getInstance("X25519")
        return kf.generatePublic(X509EncodedKeySpec(bytes))
    }

    fun computeSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("X25519")
        ka.init(privateKey)
        ka.doPhase(peerPublicKey, true)
        return ka.generateSecret()
    }

    fun sha256(bytes: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(bytes)
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALG)
        mac.init(SecretKeySpec(key, HMAC_ALG))
        return mac.doFinal(data)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        return MessageDigest.isEqual(a, b)
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(
            a.toByteArray(StandardCharsets.UTF_8),
            b.toByteArray(StandardCharsets.UTF_8)
        )
    }

    /**
     * RFC 5869 HKDF-SHA256 expand + extract producing [length] bytes (up to 255 * 32).
     */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = KEY_BYTES): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(KEY_BYTES) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArrayOutputStream(length)
        var previous = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val mac = Mac.getInstance(HMAC_ALG)
            mac.init(SecretKeySpec(prk, HMAC_ALG))
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            out.write(previous)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun deriveSessionKey(sharedSecret: ByteArray, roomToken: String): ByteArray {
        val salt = sha256(roomToken.toByteArray(StandardCharsets.UTF_8))
        return hkdfSha256(sharedSecret, salt, AUTH_INFO, KEY_BYTES)
    }

    fun deriveMediaKey(sessionKey: ByteArray, peerId: String): ByteArray {
        return hkdfSha256(sessionKey, peerId.toByteArray(StandardCharsets.UTF_8), MEDIA_INFO, KEY_BYTES)
    }

    /**
     * Derives a single-use AES-256-GCM key binding an X25519 shared secret to the specific
     * open-chat session, request ID, and recipient Watch Party peerId so the stream host relay
     * stays blind and sealed invites cannot be replayed to another peer or request.
     */
    fun deriveOpenChatRelayKey(
        sharedSecret: ByteArray,
        chatSessionId: String,
        reqId: String,
        targetPeerId: String
    ): ByteArray {
        val salt = sha256("$chatSessionId|$reqId|$targetPeerId".toByteArray(StandardCharsets.UTF_8))
        return hkdfSha256(sharedSecret, salt, OPEN_CHAT_RELAY_INFO, KEY_BYTES)
    }

    fun buildOpenChatRelayAad(
        chatSessionId: String,
        reqId: String,
        targetPeerId: String
    ): String = "clotube-chat-invite-relay-v1|$chatSessionId|$reqId|$targetPeerId"

    data class SealedOpenChatInvite(
        val serverPubKey: String,
        val ivBase64: String,
        val ciphertextBase64: String
    )

    fun sealOpenChatInvite(
        inviteUrl: String,
        clientPubKeyBase64: String,
        chatSessionId: String,
        reqId: String,
        targetPeerId: String
    ): SealedOpenChatInvite {
        val clientPub = decodeX25519PublicKey(clientPubKeyBase64)
        val serverKp = generateX25519KeyPair()
        val shared = computeSharedSecret(serverKp.private, clientPub)
        val key = deriveOpenChatRelayKey(shared, chatSessionId, reqId, targetPeerId)
        try {
            val aad = buildOpenChatRelayAad(chatSessionId, reqId, targetPeerId)
            val blob = encryptText(key, inviteUrl, aad = aad)
            return SealedOpenChatInvite(
                serverPubKey = encodePublicKey(serverKp.public),
                ivBase64 = blob.ivBase64,
                ciphertextBase64 = blob.ciphertextBase64
            )
        } finally {
            zeroize(shared)
            zeroize(key)
        }
    }

    fun openSealedOpenChatInvite(
        clientPrivateKey: PrivateKey,
        serverPubKeyBase64: String,
        ivBase64: String,
        ciphertextBase64: String,
        chatSessionId: String,
        reqId: String,
        expectedLocalPeerId: String
    ): String {
        val serverPub = decodeX25519PublicKey(serverPubKeyBase64)
        val shared = computeSharedSecret(clientPrivateKey, serverPub)
        val key = deriveOpenChatRelayKey(shared, chatSessionId, reqId, expectedLocalPeerId)
        try {
            val aad = buildOpenChatRelayAad(chatSessionId, reqId, expectedLocalPeerId)
            return decryptText(key, ivBase64, ciphertextBase64, aad = aad)
        } finally {
            zeroize(shared)
            zeroize(key)
        }
    }

    fun signMediaRequest(mediaKey: ByteArray, method: String, path: String, timestampMs: Long): String {
        val payload = "${method.uppercase()}:$path:$timestampMs".toByteArray(StandardCharsets.UTF_8)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmacSha256(mediaKey, payload))
    }

    fun verifyMediaRequest(
        mediaKey: ByteArray,
        method: String,
        path: String,
        timestampMs: Long,
        signatureBase64: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (kotlin.math.abs(nowMs - timestampMs) > ChatProtocolConstants.MEDIA_AUTH_CLOCK_SKEW_MS) {
            return false
        }
        val expected = signMediaRequest(mediaKey, method, path, timestampMs)
        return constantTimeEquals(expected, signatureBase64)
    }

    fun encryptBytes(key: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): EncryptedBlob {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ct = cipher.doFinal(plaintext)
        return EncryptedBlob(
            ivBase64 = Base64.getEncoder().encodeToString(iv),
            ciphertextBase64 = Base64.getEncoder().encodeToString(ct)
        )
    }

    fun decryptBytes(key: ByteArray, ivBase64: String, ciphertextBase64: String, aad: ByteArray? = null): ByteArray {
        val iv = Base64.getDecoder().decode(ivBase64)
        if (iv.size != GCM_IV_BYTES) throw IllegalArgumentException("Invalid GCM IV length")
        val ct = Base64.getDecoder().decode(ciphertextBase64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ct)
    }

    fun encryptText(key: ByteArray, plaintext: String, aad: String = "clotube-chat-ws"): EncryptedBlob {
        return encryptBytes(
            key = key,
            plaintext = plaintext.toByteArray(StandardCharsets.UTF_8),
            aad = aad.toByteArray(StandardCharsets.UTF_8)
        )
    }

    fun decryptText(key: ByteArray, ivBase64: String, ciphertextBase64: String, aad: String = "clotube-chat-ws"): String {
        val plain = decryptBytes(
            key = key,
            ivBase64 = ivBase64,
            ciphertextBase64 = ciphertextBase64,
            aad = aad.toByteArray(StandardCharsets.UTF_8)
        )
        return String(plain, StandardCharsets.UTF_8)
    }

    /**
     * Writes an authenticated chunked AES-256-GCM stream:
     * Each frame is `[4B big-endian encryptedLen][12B IV][ciphertext + 16B tag]` where the
     * AAD binds the 64-bit chunk index so chunks cannot be dropped or reordered.
     * Terminates with a `0`-length sentinel `[0, 0, 0, 0]`.
     */
    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        key: ByteArray,
        maxPlaintextBytes: Long = Long.MAX_VALUE,
        chunkSize: Int = ChatProtocolConstants.STREAM_CHUNK_BYTES,
        onProgress: ((Long) -> Unit)? = null
    ): Long {
        val buf = ByteArray(chunkSize)
        val header = ByteBuffer.allocate(4)
        val aadBuf = ByteBuffer.allocate(8)
        val keySpec = SecretKeySpec(key, "AES")
        val iv = ByteArray(GCM_IV_BYTES)
        var chunkIdx = 0L
        var totalPlain = 0L

        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            if (read == 0) continue
            totalPlain += read
            if (totalPlain > maxPlaintextBytes) {
                throw UploadTooLargeException("Upload exceeded $maxPlaintextBytes bytes")
            }

            secureRandom.nextBytes(iv)
            aadBuf.clear()
            aadBuf.putLong(chunkIdx)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(AES_GCM_TAG_BITS, iv))
            cipher.updateAAD(aadBuf.array())
            val encrypted = cipher.doFinal(buf, 0, read)

            header.clear()
            header.putInt(encrypted.size)
            output.write(header.array())
            output.write(iv)
            output.write(encrypted)
            chunkIdx++
            onProgress?.invoke(totalPlain)
        }

        header.clear()
        header.putInt(0)
        output.write(header.array())
        output.flush()
        return totalPlain
    }

    /**
     * Reads and authenticates a chunked AES-256-GCM stream written by [encryptStream].
     * Aborts immediately if plaintext exceeds [maxPlaintextBytes] or any GCM tag fails.
     */
    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        key: ByteArray,
        maxPlaintextBytes: Long = Long.MAX_VALUE,
        maxChunkCiphertextBytes: Int = ChatProtocolConstants.STREAM_CHUNK_BYTES + 1024,
        onProgress: ((Long) -> Unit)? = null
    ): Long {
        val dataIn = DataInputStream(input)
        val keySpec = SecretKeySpec(key, "AES")
        val iv = ByteArray(GCM_IV_BYTES)
        val aadBuf = ByteBuffer.allocate(8)
        var chunkIdx = 0L
        var totalPlain = 0L

        while (true) {
            val encLen = try {
                dataIn.readInt()
            } catch (_: EOFException) {
                throw IOException("Truncated encrypted media stream (missing EOF sentinel)")
            }
            if (encLen == 0) break
            if (encLen < 16 || encLen > maxChunkCiphertextBytes) {
                throw IOException("Invalid encrypted chunk length: $encLen")
            }
            dataIn.readFully(iv)
            val encrypted = ByteArray(encLen)
            dataIn.readFully(encrypted)

            aadBuf.clear()
            aadBuf.putLong(chunkIdx)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(AES_GCM_TAG_BITS, iv))
            cipher.updateAAD(aadBuf.array())
            val plain = cipher.doFinal(encrypted)

            totalPlain += plain.size
            if (totalPlain > maxPlaintextBytes) {
                throw UploadTooLargeException("Upload exceeded $maxPlaintextBytes bytes")
            }
            output.write(plain)
            chunkIdx++
            onProgress?.invoke(totalPlain)
        }
        output.flush()
        return totalPlain
    }

    fun generateRandomToken(numBytes: Int = 24): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * Layer-2 End-to-End Group/Room Content Key helpers.
     *
     * Architecture note & live-participant caveat:
     * - Layer 1 (X25519 + HKDF-SHA256 + AES-256-GCM) secures transport between each client and the server.
     * - Layer 2 (`roomContentKey`) encrypts all message text, display names, reply quotes, emojis,
     *   and per-media decryption keys on the client BEFORE sending anything to the server.
     * - The room key travels strictly in the invite URL `#` fragment (`rk=...`) and is NEVER sent
     *   to the server or persisted to `chat-history/`, `segments/`, `index.jsonl`, or logs.
     * - Caveat: If the Host PC is actively participating as a chat member displaying live messages,
     *   that member's client JVM necessarily holds `roomContentKey` in RAM while open; closing chat
     *   immediately calls [zeroize] so saved disk archives stay permanently unreadable without the key.
     */
    fun generateRoomContentKey(): ByteArray {
        val key = ByteArray(KEY_BYTES)
        secureRandom.nextBytes(key)
        return key
    }

    fun generateMediaContentKey(): ByteArray = generateRoomContentKey()

    fun encodeKeyBase64(key: ByteArray): String {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key)
    }

    fun decodeKeyBase64(raw: String): ByteArray? {
        return try {
            val bytes = Base64.getUrlDecoder().decode(raw.trim())
            if (bytes.size == KEY_BYTES) bytes else null
        } catch (_: Exception) {
            null
        }
    }

    fun deriveMediaThumbKey(mediaContentKey: ByteArray): ByteArray {
        return hkdfSha256(
            ikm = mediaContentKey,
            salt = "clotube-thumb-salt".toByteArray(StandardCharsets.UTF_8),
            info = "clotube-media-thumb-v2".toByteArray(StandardCharsets.UTF_8),
            length = KEY_BYTES
        )
    }

    fun buildE2eeAad(
        msgId: String,
        senderPeerId: String,
        msgSeqHint: Long = 0L,
        targetMsgId: String? = null,
        editRevision: Int = 0
    ): String {
        val targetPart = targetMsgId?.takeIf { it.isNotBlank() }.orEmpty()
        return if (editRevision > 0) {
            "clotube-e2ee-v2-edit|$msgId|$senderPeerId|$msgSeqHint|$targetPart|$editRevision"
        } else {
            "clotube-e2ee-v2|$msgId|$senderPeerId|$msgSeqHint|$targetPart"
        }
    }

    fun safetyFingerprint(roomContentKey: ByteArray): String {
        val digest = sha256(roomContentKey)
        val hex = (0 until 6).joinToString("") { "%02X".format(digest[it]) }
        return "${hex.substring(0, 4)}-${hex.substring(4, 8)}-${hex.substring(8, 12)}"
    }

    fun zeroize(bytes: ByteArray?) {
        bytes?.fill(0)
    }

    fun hashPin(pin: String, salt: ByteArray): ByteArray {
        return hkdfSha256(pin.toByteArray(StandardCharsets.UTF_8), salt, "clotube-pin-v1".toByteArray(StandardCharsets.UTF_8), 32)
    }

    const val ARCHIVE_KEY_MODE_PASSPHRASE = "PASSPHRASE"
    const val ARCHIVE_KEY_MODE_RECOVERY_KEY = "RECOVERY_KEY"
    const val ARCHIVE_KEY_MODE_DPAPI_LOCAL = "DPAPI_LOCAL"
    const val ARCHIVE_KEY_CHECK_CONSTANT = "CLOTUBE_ARCHIVE_KEY_OK_V1"
    const val ARCHIVE_KDF_ITERATIONS = 210_000
    private const val ARCHIVE_KDF_SALT_BYTES = 16

    data class ArchiveKeyManifest(
        val keyMode: String,
        val kdfSaltB64: String? = null,
        val kdfIterations: Int = 0,
        val keyCheckNonceB64: String,
        val keyCheckCiphertextB64: String,
        val wrappedRoomKeyIvB64: String? = null,
        val wrappedRoomKeyCtB64: String? = null
    )

    fun deriveArchiveKeyFromPassphrase(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int = ARCHIVE_KDF_ITERATIONS
    ): ByteArray {
        val safeIterations = iterations.coerceAtLeast(100_000)
        val spec = PBEKeySpec(passphrase, salt, safeIterations, KEY_BYTES * 8)
        return try {
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            skf.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun createArchiveKeyManifest(
        roomArchiveId: String,
        roomKey: ByteArray,
        passphrase: CharArray?,
        dpapiLocal: Boolean
    ): ArchiveKeyManifest {
        val checkBlob = encryptText(roomKey, ARCHIVE_KEY_CHECK_CONSTANT, aad = roomArchiveId)
        if (passphrase != null && passphrase.isNotEmpty()) {
            val salt = ByteArray(ARCHIVE_KDF_SALT_BYTES).also { secureRandom.nextBytes(it) }
            val kek = deriveArchiveKeyFromPassphrase(passphrase, salt, ARCHIVE_KDF_ITERATIONS)
            try {
                val wrapBlob = encryptBytes(
                    key = kek,
                    plaintext = roomKey,
                    aad = "$roomArchiveId|wrap-v1".toByteArray(StandardCharsets.UTF_8)
                )
                return ArchiveKeyManifest(
                    keyMode = ARCHIVE_KEY_MODE_PASSPHRASE,
                    kdfSaltB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(salt),
                    kdfIterations = ARCHIVE_KDF_ITERATIONS,
                    keyCheckNonceB64 = checkBlob.ivBase64,
                    keyCheckCiphertextB64 = checkBlob.ciphertextBase64,
                    wrappedRoomKeyIvB64 = wrapBlob.ivBase64,
                    wrappedRoomKeyCtB64 = wrapBlob.ciphertextBase64
                )
            } finally {
                zeroize(kek)
            }
        }
        return ArchiveKeyManifest(
            keyMode = if (dpapiLocal) ARCHIVE_KEY_MODE_DPAPI_LOCAL else ARCHIVE_KEY_MODE_RECOVERY_KEY,
            kdfSaltB64 = null,
            kdfIterations = 0,
            keyCheckNonceB64 = checkBlob.ivBase64,
            keyCheckCiphertextB64 = checkBlob.ciphertextBase64
        )
    }

    fun verifyArchiveRoomKey(
        roomArchiveId: String,
        candidateRoomKey: ByteArray,
        meta: ChatSavedRoomMeta
    ): Boolean {
        if (!meta.hasKeyCheck || candidateRoomKey.size != KEY_BYTES) return false
        return try {
            val plain = decryptText(
                key = candidateRoomKey,
                ivBase64 = meta.keyCheckNonceB64!!,
                ciphertextBase64 = meta.keyCheckCiphertextB64!!,
                aad = roomArchiveId
            )
            constantTimeEquals(plain, ARCHIVE_KEY_CHECK_CONSTANT)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Unlocks a saved archive's exact original 32-byte Room Content Key from either a backup
     * passphrase (PBKDF2 unwrap + GCM check) or a direct Base64 recovery key (GCM check).
     * Returns `null` on wrong secret; caller owns zeroizing the returned array.
     */
    fun unlockArchiveRoomKeyWithSecret(secretInput: String, meta: ChatSavedRoomMeta): ByteArray? {
        if (!meta.hasKeyCheck) return null
        val trimmed = secretInput.trim()
        if (trimmed.isEmpty()) return null

        // 1. Try passphrase unwrap when manifest carries PBKDF2-wrapped key material.
        if (meta.keyMode == ARCHIVE_KEY_MODE_PASSPHRASE &&
            !meta.kdfSaltB64.isNullOrBlank() &&
            !meta.wrappedRoomKeyIvB64.isNullOrBlank() &&
            !meta.wrappedRoomKeyCtB64.isNullOrBlank() &&
            meta.kdfIterations >= 100_000
        ) {
            val salt = try { Base64.getUrlDecoder().decode(meta.kdfSaltB64) } catch (_: Exception) { null }
            if (salt != null && salt.isNotEmpty()) {
                val chars = trimmed.toCharArray()
                var kek: ByteArray? = null
                var unwrapped: ByteArray? = null
                try {
                    kek = deriveArchiveKeyFromPassphrase(chars, salt, meta.kdfIterations)
                    unwrapped = decryptBytes(
                        key = kek,
                        ivBase64 = meta.wrappedRoomKeyIvB64,
                        ciphertextBase64 = meta.wrappedRoomKeyCtB64,
                        aad = "${meta.roomArchiveId}|wrap-v1".toByteArray(StandardCharsets.UTF_8)
                    )
                    if (unwrapped.size == KEY_BYTES && verifyArchiveRoomKey(meta.roomArchiveId, unwrapped, meta)) {
                        val result = unwrapped
                        unwrapped = null
                        return result
                    }
                } catch (_: Exception) {
                } finally {
                    chars.fill('\u0000')
                    zeroize(kek)
                    zeroize(unwrapped)
                }
            }
        }

        // 2. Try direct URL-safe Base64 32-byte recovery key (also handles DPAPI fallback).
        val decoded = decodeKeyBase64(trimmed)
        if (decoded != null) {
            if (verifyArchiveRoomKey(meta.roomArchiveId, decoded, meta)) {
                return decoded
            }
            zeroize(decoded)
        }
        return null
    }

    /**
     * Checks runtime availability of Windows DPAPI (`Crypt32Util` from existing JNA dependency).
     */
    fun isDpapiAvailable(): Boolean {
        val isWindows = System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true)
        if (!isWindows) return false
        return try {
            val cls = Class.forName("com.sun.jna.platform.win32.Crypt32Util")
            cls.getMethod("cryptProtectData", ByteArray::class.java)
            cls.getMethod("cryptUnprotectData", ByteArray::class.java)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Seals [roomKey] to the current Windows user profile via DPAPI strictly outside `chat-history/`.
     */
    fun sealDpapiKeyToFile(roomKey: ByteArray, destFile: File): Boolean {
        if (!isDpapiAvailable() || roomKey.size != KEY_BYTES) return false
        return try {
            val cls = Class.forName("com.sun.jna.platform.win32.Crypt32Util")
            val protect = cls.getMethod("cryptProtectData", ByteArray::class.java)
            val protectedBytes = protect.invoke(null, roomKey) as? ByteArray ?: return false
            destFile.parentFile?.mkdirs()
            val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
            try {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(protectedBytes)
                    fos.flush()
                    fos.fd.sync()
                }
                try {
                    Files.move(tmpFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmpFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                zeroize(protectedBytes)
                if (tmpFile.exists()) tmpFile.delete()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun unsealDpapiKeyFromFile(srcFile: File): ByteArray? {
        if (!isDpapiAvailable() || !srcFile.exists() || !srcFile.isFile) return null
        val protectedBytes = try { srcFile.readBytes() } catch (_: Exception) { return null }
        return try {
            val cls = Class.forName("com.sun.jna.platform.win32.Crypt32Util")
            val unprotect = cls.getMethod("cryptUnprotectData", ByteArray::class.java)
            val raw = unprotect.invoke(null, protectedBytes) as? ByteArray ?: return null
            if (raw.size == KEY_BYTES) {
                raw
            } else {
                zeroize(raw)
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            zeroize(protectedBytes)
        }
    }

    class UploadTooLargeException(message: String) : IOException(message)
}
