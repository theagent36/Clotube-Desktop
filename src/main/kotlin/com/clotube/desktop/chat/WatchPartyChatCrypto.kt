package com.clotube.desktop.chat

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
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
import javax.crypto.spec.GCMParameterSpec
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
        targetMsgId: String? = null
    ): String {
        val targetPart = targetMsgId?.takeIf { it.isNotBlank() }.orEmpty()
        return "clotube-e2ee-v2|$msgId|$senderPeerId|$msgSeqHint|$targetPart"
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

    class UploadTooLargeException(message: String) : IOException(message)
}
