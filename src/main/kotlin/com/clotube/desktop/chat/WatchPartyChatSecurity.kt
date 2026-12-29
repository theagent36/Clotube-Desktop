package com.clotube.desktop.chat

import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Active security bouncer for the Watch Party Chat Server:
 * - Restricts connections to loopback (tests/local host), private RFC 1918 LAN, or Tailscale CGNAT (`100.64/10`)
 *   matching the bound interface's network scope (never allowing arbitrary public internet peers).
 * - Caps concurrent pre-auth handshakes with a Semaphore to block connection floods.
 * - Tracks per-IP authentication failures and bans repeat offenders automatically.
 * - Enforces constant-time invite token + optional 4–6 digit PIN checks.
 * - Provides per-peer token-bucket rate limiting for chat messages, typing indicators, and uploads.
 * - Records a bounded Security Alert ring buffer surfaced live in the Chat Host dashboard.
 */
class WatchPartyChatSecurity(
    private val bindAddress: String,
    initialSessionToken: String,
    initialPin: String = "",
    initialRequireApproval: Boolean = true,
    private val onAlert: ((ChatSecurityAlert) -> Unit)? = null
) {
    private val secureRandom = SecureRandom()
    private val alertSeq = AtomicLong(0L)
    private val alertsLock = Any()
    private val alertRing = ArrayDeque<ChatSecurityAlert>(MAX_ALERTS)

    private val handshakeSemaphore = Semaphore(ChatProtocolConstants.MAX_CONCURRENT_HANDSHAKES, true)
    private val authFailuresByIp = ConcurrentHashMap<String, MutableList<Long>>()
    private val bannedIps = ConcurrentHashMap<String, Long>()
    private val mutedPeers = ConcurrentHashMap.newKeySet<String>()
    private val activeUploadsByPeer = ConcurrentHashMap.newKeySet<String>()
    private val msgBuckets = ConcurrentHashMap<String, TokenBucket>()
    private val typingLastMs = ConcurrentHashMap<String, Long>()

    @Volatile var sessionToken: String = initialSessionToken
        private set

    @Volatile private var pinSalt: ByteArray = ByteArray(16).also { secureRandom.nextBytes(it) }
    @Volatile private var pinHash: ByteArray? = computePinHashOrNull(initialPin, pinSalt)

    @Volatile var requireApproval: Boolean = initialRequireApproval

    val hasPin: Boolean
        get() = pinHash != null

    fun updatePin(rawPin: String) {
        val clean = ChatProtocolConstants.sanitizePin(rawPin)
        val newSalt = ByteArray(16).also { secureRandom.nextBytes(it) }
        pinSalt = newSalt
        pinHash = computePinHashOrNull(clean, newSalt)
        emitAlert(
            severity = "INFO",
            sourceIp = bindAddress,
            peerLabel = "Host",
            message = if (pinHash == null) "Room PIN disabled" else "Room PIN updated (${clean.length} digits)"
        )
    }

    fun verifyPin(candidatePin: String?): Boolean {
        val expected = pinHash ?: return true
        val clean = ChatProtocolConstants.sanitizePin(candidatePin.orEmpty())
        if (clean.length < ChatProtocolConstants.MIN_PIN_LENGTH) return false
        val actual = WatchPartyChatCrypto.hashPin(clean, pinSalt)
        return WatchPartyChatCrypto.constantTimeEquals(expected, actual)
    }

    fun verifyToken(candidateToken: String?): Boolean {
        if (candidateToken.isNullOrEmpty()) return false
        return WatchPartyChatCrypto.constantTimeEquals(sessionToken, candidateToken)
    }

    fun isRemoteIpAllowed(remoteIpRaw: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val remoteIp = normalizeIp(remoteIpRaw)
        if (isIpBanned(remoteIp, nowMs)) return false

        val remote = try {
            InetAddress.getByName(remoteIp)
        } catch (_: Exception) {
            return false
        }
        val bound = try {
            InetAddress.getByName(normalizeIp(bindAddress))
        } catch (_: Exception) {
            return false
        }
        if (remote !is Inet4Address || bound !is Inet4Address) {
            return remote.isLoopbackAddress && bound.isLoopbackAddress
        }

        // Loopback always allowed when bound on loopback (for local tests and same-PC host).
        if (remote.isLoopbackAddress) return true
        if (isPrivateLanIpv4(bound)) {
            if (!isPrivateLanIpv4(remote)) return false
            // Match /16 prefix for RFC 1918 192.168.x.y / 172.16-31.x.y or /8 for 10.x.y.z
            val rb = remote.address
            val bb = bound.address
            return when (bb[0].toInt() and 0xFF) {
                192 -> rb[0] == bb[0] && rb[1] == bb[1]
                172 -> rb[0] == bb[0] && ((rb[1].toInt() and 0xFF) in 16..31)
                10 -> rb[0] == bb[0]
                else -> false
            }
        }
        if (isTailscaleCgnatIpv4(bound)) {
            return isTailscaleCgnatIpv4(remote)
        }
        return remote.isLoopbackAddress
    }

    fun isIpBanned(remoteIpRaw: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val ip = normalizeIp(remoteIpRaw)
        val until = bannedIps[ip] ?: return false
        if (nowMs >= until) {
            bannedIps.remove(ip, until)
            return false
        }
        return true
    }

    fun banIp(remoteIpRaw: String, durationMs: Long = ChatProtocolConstants.IP_BAN_DURATION_MS, reason: String = "Manual ban") {
        val ip = normalizeIp(remoteIpRaw)
        bannedIps[ip] = System.currentTimeMillis() + durationMs
        emitAlert("BLOCK", ip, "", "Banned IP $ip ($reason)")
    }

    fun unbanIp(remoteIpRaw: String) {
        val ip = normalizeIp(remoteIpRaw)
        if (bannedIps.remove(ip) != null) {
            emitAlert("INFO", ip, "", "Unbanned IP $ip")
        }
    }

    fun recordAuthFailure(remoteIpRaw: String, reason: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val ip = normalizeIp(remoteIpRaw)
        val list = authFailuresByIp.computeIfAbsent(ip) { mutableListOf() }
        val shouldBan: Boolean
        synchronized(list) {
            list.removeAll { nowMs - it > ChatProtocolConstants.AUTH_FAIL_WINDOW_MS }
            list.add(nowMs)
            shouldBan = list.size >= ChatProtocolConstants.AUTH_FAIL_BAN_THRESHOLD
            if (shouldBan) list.clear()
        }
        if (shouldBan) {
            bannedIps[ip] = nowMs + ChatProtocolConstants.IP_BAN_DURATION_MS
            emitAlert("BLOCK", ip, "", "Auto-banned $ip after repeated failed joins ($reason)")
        } else {
            emitAlert("WARN", ip, "", "Blocked join attempt from $ip: $reason")
        }
        return shouldBan
    }

    fun clearAuthFailures(remoteIpRaw: String) {
        authFailuresByIp.remove(normalizeIp(remoteIpRaw))
    }

    fun tryAcquireHandshakeSlot(timeoutMs: Long = 250L): Boolean {
        return try {
            handshakeSemaphore.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }
    }

    fun releaseHandshakeSlot() {
        handshakeSemaphore.release()
    }

    fun setMuted(peerId: String, muted: Boolean) {
        if (muted) mutedPeers.add(peerId) else mutedPeers.remove(peerId)
    }

    fun isMuted(peerId: String): Boolean = mutedPeers.contains(peerId)

    fun allowMessage(peerId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (mutedPeers.contains(peerId)) return false
        val bucket = msgBuckets.computeIfAbsent(peerId) {
            TokenBucket(
                capacity = ChatProtocolConstants.MSG_RATE_MAX_TOKENS,
                refillPerMs = ChatProtocolConstants.MSG_RATE_MAX_TOKENS / ChatProtocolConstants.MSG_RATE_WINDOW_MS.toDouble(),
                lastRefillMs = nowMs
            )
        }
        return bucket.tryConsume(nowMs)
    }

    fun allowTyping(peerId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prev = typingLastMs[peerId]
        if (prev != null && nowMs - prev < ChatProtocolConstants.TYPING_MIN_INTERVAL_MS) {
            return false
        }
        typingLastMs[peerId] = nowMs
        return true
    }

    fun tryBeginUpload(peerId: String): Boolean = activeUploadsByPeer.add(peerId)

    fun endUpload(peerId: String) {
        activeUploadsByPeer.remove(peerId)
    }

    fun onPeerDisconnected(peerId: String) {
        msgBuckets.remove(peerId)
        typingLastMs.remove(peerId)
        activeUploadsByPeer.remove(peerId)
    }

    fun emitAlert(severity: String, sourceIp: String, peerLabel: String, message: String): ChatSecurityAlert {
        val alert = ChatSecurityAlert(
            id = alertSeq.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            severity = severity,
            sourceIp = normalizeIp(sourceIp),
            peerLabel = peerLabel,
            message = message
        )
        synchronized(alertsLock) {
            if (alertRing.size >= MAX_ALERTS) alertRing.removeFirst()
            alertRing.addLast(alert)
        }
        onAlert?.invoke(alert)
        return alert
    }

    fun alertsSnapshot(): List<ChatSecurityAlert> = synchronized(alertsLock) { alertRing.toList() }

    private fun computePinHashOrNull(rawPin: String, salt: ByteArray): ByteArray? {
        val clean = ChatProtocolConstants.sanitizePin(rawPin)
        if (clean.isEmpty()) return null
        if (clean.length < ChatProtocolConstants.MIN_PIN_LENGTH) return null
        return WatchPartyChatCrypto.hashPin(clean, salt)
    }

    private class TokenBucket(
        private val capacity: Double,
        private val refillPerMs: Double,
        private var lastRefillMs: Long
    ) {
        private var tokens: Double = capacity

        @Synchronized
        fun tryConsume(nowMs: Long): Boolean {
            val elapsed = (nowMs - lastRefillMs).coerceAtLeast(0L)
            if (elapsed > 0L) {
                tokens = minOf(capacity, tokens + elapsed * refillPerMs)
                lastRefillMs = nowMs
            }
            if (tokens >= 1.0) {
                tokens -= 1.0
                return true
            }
            return false
        }
    }

    companion object {
        private const val MAX_ALERTS = 200

        fun normalizeIp(raw: String): String {
            return raw.trim().removePrefix("/").substringBefore('%').substringBefore(':')
        }

        fun isPrivateLanIpv4(addr: Inet4Address): Boolean {
            val b = addr.address
            val o0 = b[0].toInt() and 0xFF
            val o1 = b[1].toInt() and 0xFF
            return o0 == 10 || (o0 == 172 && o1 in 16..31) || (o0 == 192 && o1 == 168)
        }

        fun isTailscaleCgnatIpv4(addr: Inet4Address): Boolean {
            val b = addr.address
            val o0 = b[0].toInt() and 0xFF
            val o1 = b[1].toInt() and 0xFF
            return o0 == 100 && o1 in 64..127
        }
    }
}
