package com.clotube.desktop.chat

import com.clotube.desktop.media.WatchPartySyncController
import java.net.URI

/**
 * Shared protocol constants, DTOs (v1), and invite URL helpers for Clotube's decoupled
 * Watch Party Chat server and client.
 *
 * Design invariants:
 * - Zero Compose/AWT imports so `ChatServerMain` runs headlessly in a dedicated child JVM.
 * - `senderAccountUsername` is ALWAYS the canonical real Clotube username stamped by the
 *   server and persisted in disk spillover archives; `senderDisplayName` is optional nickname
 *   text used for live UI rendering only.
 */
object ChatProtocolConstants {
    const val PROTOCOL_VERSION = 1

    const val DEFAULT_HEAP_CAP_MB = 500
    val HEAP_CAP_PRESETS_MB = listOf(128, 256, 500, 768, 1024)
    const val SOFT_SPILL_RATIO = 0.70
    const val HARD_BACKPRESSURE_RATIO = 0.85

    const val DEFAULT_MEDIA_QUOTA_MB = 100
    val MEDIA_QUOTA_PRESETS_MB = listOf(50, 100, 250, 500)
    const val MAX_UPLOAD_BYTES = 10L * 1024L * 1024L
    const val MAX_IMAGES_PER_MESSAGE = 20
    const val STREAM_CHUNK_BYTES = 64 * 1024

    const val MAX_MESSAGE_CHARS = 2_000
    const val MAX_E2EE_CIPHERTEXT_B64_CHARS = 48 * 1024
    const val MAX_ROOM_TITLE_CHARS = 80
    const val MAX_PIN_LENGTH = 6
    const val MIN_PIN_LENGTH = 4
    const val DEFAULT_HISTORY_PAGE_SIZE = 50
    const val MAX_HISTORY_PAGE_SIZE = 100
    const val INITIAL_TAIL_SIZE = 60

    const val MSG_RATE_MAX_TOKENS = 5.0
    const val MSG_RATE_WINDOW_MS = 2_000L
    const val TYPING_MIN_INTERVAL_MS = 2_000L
    const val MAX_CONCURRENT_HANDSHAKES = 4
    const val HANDSHAKE_TIMEOUT_MS = 5_000L
    const val AUTH_FAIL_BAN_THRESHOLD = 5
    const val AUTH_FAIL_WINDOW_MS = 30_000L
    const val IP_BAN_DURATION_MS = 5L * 60L * 1_000L
    const val MEDIA_AUTH_CLOCK_SKEW_MS = 60_000L

    const val WS_PATH = "/chat"
    const val UPLOAD_PATH = "/chat/upload"
    const val MEDIA_PATH_PREFIX = "/chat/media/"
    const val THUMB_PATH_PREFIX = "/chat/thumb/"
    const val INVITE_PATH = "/chat-join"

    const val TRANSFER_HEALTH_PATH = "/chat/transfer-health"
    const val TRANSFER_MANIFEST_PATH = "/chat/transfer/manifest"
    const val TRANSFER_SEGMENT_PATH_PREFIX = "/chat/transfer/segments/"
    const val TRANSFER_MEDIA_PATH_PREFIX = "/chat/transfer/media/"
    const val TRANSFER_THUMB_PATH_PREFIX = "/chat/transfer/thumb/"
    const val TRANSFER_DELTA_PATH = "/chat/transfer/delta"

    const val TRANSFER_AUTH_CLOCK_SKEW_MS = 60_000L
    const val TRANSFER_OFFER_TTL_MS = 60_000L
    const val RECONNECT_TICKET_TTL_MS = 45_000L
    const val TRANSFER_FREEZE_TIMEOUT_MS = 5_000L
    const val TRANSFER_SHUTDOWN_GRACE_MS = 4_000L
    const val MAX_TRANSFER_JOURNAL_ENTRIES = 10_000
    const val MAX_TRANSFER_DELTA_BYTES = 16 * 1024 * 1024

    const val TYPE_HELLO = "HELLO"
    const val TYPE_AUTH = "AUTH"
    const val TYPE_AUTH_OK = "AUTH_OK"
    const val TYPE_AUTH_PENDING = "AUTH_PENDING"
    const val TYPE_AUTH_ERROR = "AUTH_ERROR"

    const val TYPE_MSG_SEND = "MSG_SEND"
    const val TYPE_MSG_BROADCAST = "MSG_BROADCAST"
    const val TYPE_MSG_EDIT = "MSG_EDIT"
    const val TYPE_MSG_EDITED = "MSG_EDITED"
    const val TYPE_MSG_DELETE = "MSG_DELETE"
    const val TYPE_REACTION_TOGGLE = "REACTION_TOGGLE"
    const val TYPE_PIN_TOGGLE = "PIN_TOGGLE"
    const val TYPE_TYPING = "TYPING"
    const val TYPE_HISTORY_PAGE_REQUEST = "HISTORY_PAGE_REQUEST"
    const val TYPE_HISTORY_PAGE_RESPONSE = "HISTORY_PAGE_RESPONSE"
    const val TYPE_PARTICIPANTS = "PARTICIPANTS"
    const val TYPE_SYSTEM_EVENT = "SYSTEM_EVENT"
    const val TYPE_ERROR = "ERROR"
    const val TYPE_PING = "PING"
    const val TYPE_PONG = "PONG"
    const val TYPE_KICKED = "KICKED"
    const val TYPE_SESSION_ENDED = "SESSION_ENDED"

    const val TYPE_TRANSFER_OFFER = "TRANSFER_OFFER"
    const val TYPE_TRANSFER_ACCEPT = "TRANSFER_ACCEPT"
    const val TYPE_TRANSFER_DECLINE = "TRANSFER_DECLINE"
    const val TYPE_TRANSFER_PREPARING = "TRANSFER_PREPARING"
    const val TYPE_TRANSFER_CANCELLED = "TRANSFER_CANCELLED"
    const val TYPE_TRANSFER_COMMIT = "TRANSFER_COMMIT"
    const val TYPE_CHAT_TRANSFERRED = "CHAT_TRANSFERRED"

    const val CODE_TRANSFER_IN_PROGRESS = "TRANSFER_IN_PROGRESS"
    const val CODE_TICKET_EXPIRED = "TICKET_EXPIRED"
    const val CODE_TICKET_REPLAYED = "TICKET_REPLAYED"
    const val CODE_TICKET_INVALID = "TICKET_INVALID"
    const val CODE_STAGING_MODE = "STAGING_MODE"

    const val RECORD_MESSAGE = "MSG"
    const val RECORD_EDIT = "EDIT"
    const val RECORD_DELETE = "DELETE"
    const val RECORD_REACTION = "REACTION"
    const val RECORD_PIN = "PIN"
    const val RECORD_SYSTEM = "SYSTEM"

    fun clampHeapCapMb(rawMb: Int): Int {
        val systemMaxMb = try {
            val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean()
            if (os is com.sun.management.OperatingSystemMXBean) {
                val physMb = (os.totalMemorySize / (1024L * 1024L)).toInt()
                (physMb / 4).coerceIn(256, 2048)
            } else {
                1024
            }
        } catch (_: Throwable) {
            1024
        }
        return rawMb.coerceIn(128, maxOf(128, minOf(1024, systemMaxMb)))
    }

    fun clampMediaQuotaMb(rawMb: Int): Int = rawMb.coerceIn(50, 500)

    fun sanitizeRoomTitle(raw: String, fallback: String = "Watch Party Chat"): String {
        val cleaned = raw.replace(Regex("[\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_ROOM_TITLE_CHARS)
            .trim()
        return cleaned.ifEmpty { fallback }
    }

    fun sanitizeMessageText(raw: String): String {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val filtered = buildString(normalized.length) {
            for (ch in normalized) {
                if (ch == '\n' || ch == '\t' || !ch.isISOControl()) {
                    append(ch)
                }
            }
        }
        return filtered.trim().take(MAX_MESSAGE_CHARS)
    }

    fun sanitizePin(raw: String): String {
        return raw.filter { it.isDigit() }.take(MAX_PIN_LENGTH)
    }

    fun sanitizeAccountUsername(raw: String, fallback: String = "Viewer"): String {
        return WatchPartySyncController.sanitizeViewerName(raw, fallback = fallback)
    }

    fun resolveDisplayName(nickname: String, accountUsername: String, fallback: String = "Viewer"): String {
        return WatchPartySyncController.resolveDisplayName(nickname, accountUsername, fallback = fallback)
    }

    fun buildInviteUrl(
        hostIp: String,
        port: Int,
        token: String,
        requirePin: Boolean = false,
        roomKeyB64: String? = null
    ): String {
        val parts = mutableListOf(token)
        if (!roomKeyB64.isNullOrBlank()) parts.add("rk=$roomKeyB64")
        if (requirePin) parts.add("pin=1")
        return "http://$hostIp:$port$INVITE_PATH#${parts.joinToString("&")}"
    }

    data class ParsedChatInvite(
        val host: String,
        val port: Int,
        val token: String,
        val expectsPin: Boolean = false,
        val roomKeyB64: String? = null
    )

    fun parseInviteUrl(rawInput: String): ParsedChatInvite? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val normalized = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            val uri = URI(normalized)
            val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val port = uri.port
            if (port !in 1..65535) return null

            val fragment = uri.fragment.orEmpty()
            val query = uri.rawQuery.orEmpty()
            val token = when {
                fragment.isNotEmpty() -> fragment.substringBefore('&').trim()
                query.contains("token=") -> query.split('&')
                    .firstOrNull { it.startsWith("token=") }
                    ?.substringAfter('=')
                    ?.trim()
                    .orEmpty()
                uri.path.startsWith("$INVITE_PATH/") -> uri.path.removePrefix("$INVITE_PATH/").trim()
                else -> ""
            }
            if (token.length < 16 || token.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) {
                return null
            }
            val roomKeyB64 = fragment.split('&')
                .firstOrNull { it.startsWith("rk=") }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val expectsPin = fragment.contains("pin=1") || query.contains("pin=1")
            ParsedChatInvite(host = host, port = port, token = token, expectsPin = expectsPin, roomKeyB64 = roomKeyB64)
        } catch (_: Exception) {
            null
        }
    }
}

data class ChatAttachment(
    val mediaId: String = "",
    val fileName: String = "",
    val mimeType: String = "",
    val kind: String = "image", // "image" | "video"
    val sizeBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val hasThumb: Boolean = false,
    val expired: Boolean = false,
    /**
     * Per-media AES-256-GCM content key (URL-safe Base64). Present ONLY inside decrypted
     * Layer-2 client-side objects — NEVER transmitted to or stored outside Layer 2 on the server.
     */
    val mediaEncKeyB64: String? = null
)

/**
 * Decrypted Layer-2 content payload encrypted client-side with `roomContentKey`.
 * The server stores and relays this strictly as opaque ciphertext (`e2eePayload`).
 */
data class ChatE2eeContentPayload(
    val displayName: String = "",
    val text: String = "",
    val moviePosMs: Long? = null,
    val replyToMsgId: String? = null,
    val replyToDisplayName: String? = null,
    val replyToSnippet: String? = null,
    val attachment: ChatAttachment? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val isSticker: Boolean = false,
    val stickerName: String? = null,
    val editedAtMs: Long? = null,
    val editRevision: Int = 0,
    val reactionEmoji: String? = null,
    val reactionAdded: Boolean? = null,
    val mentionedPeerIds: List<String> = emptyList(),
    val mentionEveryone: Boolean = false
)

data class ChatMessageRecord(
    val recordType: String = ChatProtocolConstants.RECORD_MESSAGE,
    val msgSeq: Long = 0L,
    val msgId: String = "",
    val senderPeerId: String = "",
    /**
     * Canonical real Clotube username stamped by the server for sender-only hard delete &
     * moderation routing. Always kept separate from user-visible nicknames.
     */
    val senderAccountUsername: String = "",
    /**
     * Live UI display name (populated ONLY client-side after Layer-2 decryption; blank on server disk).
     */
    val senderDisplayName: String = "",
    val sentAtMs: Long = 0L,
    val moviePosMs: Long? = null,
    val text: String = "",
    val replyToMsgId: String? = null,
    val replyToDisplayName: String? = null,
    val replyToSnippet: String? = null,
    val attachment: ChatAttachment? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val isSticker: Boolean = false,
    val stickerName: String? = null,
    val reactions: Map<String, List<String>> = emptyMap(), // emoji -> list of peerIds
    val editedAtMs: Long? = null,
    val editRevision: Int = 0,
    val deleted: Boolean = false,
    val pinned: Boolean = false,
    val targetMsgId: String? = null,
    val targetMsgSeq: Long? = null,
    val editSenderPeerId: String? = null,
    val reactionEmoji: String? = null,
    val reactionAdded: Boolean? = null,
    val reactionPeerId: String? = null,
    // Decrypted client-side Layer-2 mention metadata (never stored in plaintext on server disk)
    val mentionedPeerIds: List<String> = emptyList(),
    val mentionEveryone: Boolean = false,
    // Layer-2 E2EE opaque ciphertext envelope (zero plaintext persisted on Host disk)
    val e2eeVersion: Int = 0,
    val e2eeIv: String? = null,
    val e2eePayload: String? = null,
    val e2eeAad: String? = null
) {
    /**
     * Backward-compatible accessor returning [attachments] when populated, else falling back
     * to the legacy single [attachment] field (no archive migration required).
     */
    val allAttachments: List<ChatAttachment>
        get() = when {
            attachments.isNotEmpty() -> attachments
            attachment != null -> listOf(attachment)
            else -> emptyList()
        }

    fun estimatedHeapBytes(): Long {
        var bytes = 240L
        bytes += (text.length + senderAccountUsername.length + senderDisplayName.length + msgId.length) * 2L
        bytes += ((replyToSnippet?.length ?: 0) + (replyToDisplayName?.length ?: 0)) * 2L
        bytes += ((e2eePayload?.length ?: 0) + (e2eeIv?.length ?: 0) + (e2eeAad?.length ?: 0)) * 2L
        bytes += mentionedPeerIds.size * 48L
        for (a in allAttachments) {
            bytes += 160L + (a.fileName.length + a.mimeType.length + a.mediaId.length) * 2L
        }
        for ((k, v) in reactions) {
            bytes += k.length * 2L + v.size * 48L
        }
        return bytes
    }
}

data class ChatSegmentIndexEntry(
    val fileName: String = "",
    val firstSeq: Long = 0L,
    val lastSeq: Long = 0L,
    val firstTimestampMs: Long = 0L,
    val lastTimestampMs: Long = 0L,
    val senderAccountUsernames: List<String> = emptyList(),
    val senderPeerIds: List<String> = emptyList(),
    val byteSize: Long = 0L,
    val recordCount: Int = 0
)

data class ChatSavedRoomMeta(
    val roomArchiveId: String = "",
    val roomTitle: String = "Watch Party Chat",
    val createdAtMs: Long = 0L,
    val lastSavedAtMs: Long = 0L,
    val lastSeq: Long = 0L,
    val totalMessages: Long = 0L,
    val keepMedia: Boolean = false,
    val segmentCount: Int = 0,
    val diskBytes: Long = 0L,
    // Non-secret zero-knowledge archive unlock metadata (never plaintext keys, passphrases, tokens, or PINs).
    val keyMode: String? = null, // "PASSPHRASE" | "RECOVERY_KEY" | "DPAPI_LOCAL" | null (legacy)
    val kdfSaltB64: String? = null,
    val kdfIterations: Int = 0,
    val keyCheckNonceB64: String? = null,
    val keyCheckCiphertextB64: String? = null,
    val wrappedRoomKeyIvB64: String? = null,
    val wrappedRoomKeyCtB64: String? = null
) {
    val hasKeyCheck: Boolean
        get() = !keyCheckNonceB64.isNullOrBlank() && !keyCheckCiphertextB64.isNullOrBlank()

    val isLegacyUnrecoverable: Boolean
        get() = !hasKeyCheck
}

data class ChatParticipant(
    val peerId: String = "",
    val accountUsername: String = "",
    val displayName: String = "",
    val isHost: Boolean = false,
    val isMuted: Boolean = false,
    val remoteIp: String = "",
    val connectedAtMs: Long = 0L
)

data class ChatKnockRequest(
    val knockId: String = "",
    val remoteIp: String = "",
    val accountUsername: String = "",
    val displayName: String = "",
    val requestedAtMs: Long = 0L
)

data class ChatSecurityAlert(
    val id: Long = 0L,
    val timestampMs: Long = 0L,
    val severity: String = "WARN", // INFO | WARN | BLOCK
    val sourceIp: String = "",
    val peerLabel: String = "",
    val message: String = ""
)

data class ChatHeapStats(
    val capMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
    val usedBytes: Long = 0L,
    val maxBytes: Long = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB * 1024L * 1024L,
    val hotRecordCount: Int = 0,
    val hotEstimatedBytes: Long = 0L,
    val spilledSegmentCount: Int = 0,
    val spilledDiskBytes: Long = 0L,
    val mediaDiskBytes: Long = 0L,
    val mediaQuotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB,
    val lastSeq: Long = 0L,
    val backpressureActive: Boolean = false,
    val mode: String = "child-jvm" // "child-jvm" | "in-process-fallback"
)

data class ChatServerStartConfig(
    val bindAddress: String = "",
    val port: Int = 0,
    val sessionToken: String = "",
    val roomTitle: String = "Watch Party Chat",
    val hostAccountUsername: String = "Host",
    val hostDisplayName: String = "Host",
    val pin: String = "",
    val requireApproval: Boolean = true,
    val heapCapMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
    val mediaQuotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB,
    val keepHistoryOnExit: Boolean = false,
    val keepMediaOnExit: Boolean = false,
    val tempRootDir: String = "",
    val historyRootDir: String = "",
    val resumeRoomArchiveId: String? = null,
    val hostBootstrapSecret: String = "",
    val stagingMode: Boolean = false,
    val transferToken: String = "",
    val transferEpoch: Long = 0L,
    val transferOfferId: String = ""
)

data class TransferOfferDto(
    val offerId: String = "",
    val targetPeerId: String = "",
    val chatDataBytes: Long = 0L,
    val mediaBytes: Long = 0L,
    val messageCount: Long = 0L,
    val mediaCount: Int = 0,
    val roomArchiveId: String = "",
    val transferEpoch: Long = 0L,
    val expiresAtMs: Long = 0L
)

data class TransferAcceptDto(
    val offerId: String = "",
    val targetEndpointUrl: String = "",
    val targetPort: Int = 0,
    val targetTransferToken: String = "",
    val targetHeapCapMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
    val targetMediaQuotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB,
    val willDropMediaForQuota: Boolean = false,
    val droppedMediaBytes: Long = 0L
)

data class TransferDeclineDto(
    val offerId: String = "",
    val reason: String = ""
)

data class TransferPreparingDto(
    val offerId: String = "",
    val transferEpoch: Long = 0L,
    val freezeStartedAtMs: Long = 0L
)

data class TransferCancelledDto(
    val offerId: String = "",
    val reason: String = ""
)

data class TransferCommitDto(
    val offerId: String = "",
    val transferEpoch: Long = 0L,
    val newEndpointUrl: String = "",
    val newRoomToken: String = "",
    val newTransportPublicKey: String = "",
    val finalLastSeq: Long = 0L,
    /**
     * Delivered strictly per-peer so no peer ever receives another peer's single-use ticket.
     */
    val reconnectTicket: String = ""
)

data class ChatTransferredDto(
    val offerId: String = "",
    val transferEpoch: Long = 0L,
    val newHostDisplayName: String = ""
)

data class TransferReconnectTicketPayload(
    val ticketId: String = "",
    val transferEpoch: Long = 0L,
    val peerId: String = "",
    val accountUsername: String = "",
    val displayName: String = "",
    val isHost: Boolean = false,
    val isMuted: Boolean = false,
    val expiresAtMs: Long = 0L
)

data class TransferRosterEntry(
    val peerId: String = "",
    val senderAccountUsername: String = "",
    val senderDisplayName: String = "",
    val isMuted: Boolean = false,
    val remoteIp: String = "",
    val wasHost: Boolean = false
)

data class TransferPinPolicy(
    val hasPin: Boolean = false,
    val pinHashB64: String? = null,
    val pinSaltB64: String? = null
)

data class TransferSegmentFileEntry(
    val fileName: String = "",
    val firstSeq: Long = 0L,
    val lastSeq: Long = 0L,
    val firstTimestampMs: Long = 0L,
    val lastTimestampMs: Long = 0L,
    val senderAccountUsernames: List<String> = emptyList(),
    val senderPeerIds: List<String> = emptyList(),
    val byteSize: Long = 0L,
    val recordCount: Int = 0,
    val sha256Hex: String = ""
)

data class TransferMediaFileEntry(
    val mediaId: String = "",
    val fileName: String = "",
    val thumbFileName: String? = null,
    val sizeBytes: Long = 0L,
    val thumbSizeBytes: Long = 0L,
    val sha256Hex: String = "",
    val thumbSha256Hex: String? = null,
    val lastAccessTs: Long = 0L
)

data class TransferBundleManifest(
    val roomArchiveId: String = "",
    val roomTitle: String = "Watch Party Chat",
    val cutSeq: Long = 0L,
    val totalMessages: Long = 0L,
    val pinnedMessageIds: List<String> = emptyList(),
    val pinnedMessageId: String? = null,
    val roster: List<TransferRosterEntry> = emptyList(),
    val mutedPeerIds: List<String> = emptyList(),
    val bannedIps: Map<String, Long> = emptyMap(),
    val pinPolicy: TransferPinPolicy = TransferPinPolicy(),
    val requireApproval: Boolean = true,
    val createdAtMs: Long = 0L,
    val keyMode: String? = null,
    val kdfSaltB64: String? = null,
    val kdfIterations: Int = 0,
    val keyCheckNonceB64: String? = null,
    val keyCheckCiphertextB64: String? = null,
    val wrappedRoomKeyIvB64: String? = null,
    val wrappedRoomKeyCtB64: String? = null,
    val segments: List<TransferSegmentFileEntry> = emptyList(),
    val media: List<TransferMediaFileEntry> = emptyList()
)

data class TransferHardDeleteTombstone(
    val msgId: String = "",
    val msgSeq: Long = 0L,
    val purgedMediaIds: List<String> = emptyList()
)

data class TransferDeltaBundle(
    val offerId: String = "",
    val transferEpoch: Long = 0L,
    val cutSeq: Long = 0L,
    val finalLastSeq: Long = 0L,
    val manifestSha256: String = "",
    val newRecords: List<ChatMessageRecord> = emptyList(),
    val editRecords: List<ChatMessageRecord> = emptyList(),
    val reactionRecords: List<ChatMessageRecord> = emptyList(),
    val pinRecords: List<ChatMessageRecord> = emptyList(),
    val pinnedMessageIds: List<String> = emptyList(),
    val pinnedMessageId: String? = null,
    val hardDeleteTombstones: List<TransferHardDeleteTombstone> = emptyList(),
    val rosterUpdates: List<TransferRosterEntry> = emptyList(),
    val mutedPeerIds: List<String> = emptyList(),
    val bannedIps: Map<String, Long> = emptyMap(),
    val payloadSha256: String = ""
)

data class TransferDeltaAck(
    val ok: Boolean = false,
    val error: String? = null,
    val offerId: String = "",
    val transferEpoch: Long = 0L,
    val finalLastSeq: Long = 0L,
    val manifestSha256: String = "",
    val droppedMediaCount: Int = 0,
    val droppedMediaBytes: Long = 0L,
    val newEndpointUrl: String = "",
    val newPort: Int = 0,
    val newRoomToken: String = "",
    val newTransportPublicKey: String = "",
    val reconnectTickets: Map<String, String> = emptyMap()
)

data class TransferImportResult(
    val importedMessages: Long = 0L,
    val importedSegments: Int = 0,
    val importedMediaCount: Int = 0,
    val importedMediaBytes: Long = 0L,
    val droppedMediaCount: Int = 0,
    val droppedMediaBytes: Long = 0L,
    val cutSeq: Long = 0L,
    val manifestSha256: String = ""
)

data class TransferHealthResponse(
    val ok: Boolean = false,
    val transferEpoch: Long = 0L,
    val staging: Boolean = false,
    val ready: Boolean = false,
    val heapCapMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
    val mediaQuotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB
)

data class ChatEnvelope(
    val v: Int = ChatProtocolConstants.PROTOCOL_VERSION,
    val type: String = "",
    val reqId: String? = null,
    // Handshake fields
    val serverX25519Pub: String? = null,
    val clientX25519Pub: String? = null,
    val ciphertext: String? = null,
    val iv: String? = null,
    val requirePin: Boolean? = null,
    val requireApproval: Boolean? = null,
    val roomId: String? = null,
    val roomTitle: String? = null,
    val maxUploadBytes: Long? = null,
    val mediaQuotaBytes: Long? = null,
    val heapCapMb: Int? = null,
    val supportsChatTransfer: Boolean = false,
    // Auth payloads (inside encrypted envelope)
    val token: String? = null,
    val pin: String? = null,
    val accountUsername: String? = null,
    val displayName: String? = null,
    val reconnectKey: String? = null,
    val reconnectTicket: String? = null,
    val peerId: String? = null,
    val isHost: Boolean? = null,
    val knockId: String? = null,
    val code: String? = null,
    val error: String? = null,
    // Messaging fields
    val message: ChatMessageRecord? = null,
    val messages: List<ChatMessageRecord>? = null,
    val text: String? = null,
    val moviePosMs: Long? = null,
    val replyToMsgId: String? = null,
    val attachment: ChatAttachment? = null,
    val attachments: List<ChatAttachment>? = null,
    val targetMsgId: String? = null,
    val editRevision: Int? = null,
    val emoji: String? = null,
    val isTyping: Boolean? = null,
    // Layer-2 E2EE opaque payload (relayed blindly by server)
    val e2eeVersion: Int? = null,
    val e2eeIv: String? = null,
    val e2eePayload: String? = null,
    val e2eeAad: String? = null,
    // History pagination
    val beforeSeq: Long? = null,
    val limit: Int? = null,
    val filterSenderAccount: String? = null,
    val beforeTimestampMs: Long? = null,
    val hasMore: Boolean? = null,
    val oldestSeq: Long? = null,
    val lastSeq: Long? = null,
    val pinnedMsgIds: List<String>? = null,
    // Presence & system
    val participants: List<ChatParticipant>? = null,
    val timestampMs: Long? = null,
    val reason: String? = null,
    // Live host ownership transfer payloads
    val transferOffer: TransferOfferDto? = null,
    val transferAccept: TransferAcceptDto? = null,
    val transferDecline: TransferDeclineDto? = null,
    val transferPreparing: TransferPreparingDto? = null,
    val transferCancelled: TransferCancelledDto? = null,
    val transferCommit: TransferCommitDto? = null,
    val chatTransferred: ChatTransferredDto? = null
)

data class ChatControlCommand(
    val cmd: String = "",
    val pin: String? = null,
    val requireApproval: Boolean? = null,
    val knockId: String? = null,
    val peerId: String? = null,
    val ip: String? = null,
    val muted: Boolean? = null,
    val keepHistoryOnExit: Boolean? = null,
    val keepMediaOnExit: Boolean? = null,
    val mediaQuotaMb: Int? = null,
    val reason: String? = null,
    val offerId: String? = null,
    val transferEpoch: Long? = null,
    val transferSourceUrl: String? = null,
    val transferToken: String? = null,
    val targetEndpointUrl: String? = null,
    val targetTransferToken: String? = null,
    val targetPeerId: String? = null
)

data class ChatControlEvent(
    val event: String = "",
    val bindAddress: String? = null,
    val port: Int? = null,
    val inviteUrl: String? = null,
    val roomArchiveId: String? = null,
    val heapStats: ChatHeapStats? = null,
    val participants: List<ChatParticipant>? = null,
    val pendingKnocks: List<ChatKnockRequest>? = null,
    val securityAlert: ChatSecurityAlert? = null,
    val error: String? = null,
    val savedArchiveId: String? = null,
    val savedMessageCount: Long? = null,
    val staging: Boolean? = null,
    val transferEpoch: Long? = null,
    val offerId: String? = null,
    val serverX25519Pub: String? = null,
    val transferReady: Boolean? = null,
    val chatDataBytes: Long? = null,
    val mediaBytes: Long? = null,
    val droppedMediaCount: Int? = null,
    val droppedMediaBytes: Long? = null,
    val finalLastSeq: Long? = null,
    val mediaQuotaMb: Int? = null,
    val transferError: String? = null
)

/**
 * Public-only participant suggestion item exposed to `@mention` autocomplete.
 * Never carries email addresses or canonical `accountUsername` strings.
 */
data class ChatMentionCandidate(
    val peerId: String,
    val displayName: String,
    val isHost: Boolean,
    val isEveryone: Boolean = false
) {
    val roleLabel: String
        get() = when {
            isEveryone -> "All"
            isHost -> "Host"
            else -> "Viewer"
        }
}

/**
 * Pure Kotlin/JVM boundary-safe `@mention` query, resolution, and pill-range helpers.
 * Zero Compose/AWT imports so `ChatServerMain` remains completely headless.
 */
object ChatMentionHelper {
    const val EVERYONE_TOKEN = "everyone"
    const val MAX_MENTION_QUERY_LEN = 32

    data class MentionQuery(
        val prefix: String,
        val startIndex: Int,
        val endIndex: Int
    )

    data class MentionRange(
        val start: Int,
        val end: Int,
        val isEveryone: Boolean
    )

    data class ResolvedMentions(
        val mentionedPeerIds: List<String>,
        val mentionEveryone: Boolean
    )

    fun isValidBoundaryBefore(text: String, atIndex: Int): Boolean {
        if (atIndex <= 0) return true
        val prev = text[atIndex - 1]
        return prev.isWhitespace() ||
            prev == '(' ||
            prev == '[' ||
            prev == '{' ||
            prev == '"' ||
            prev == '\'' ||
            prev == '*' ||
            prev == '~'
    }

    fun isValidBoundaryAfter(text: String, endIndex: Int): Boolean {
        if (endIndex >= text.length) return true
        val next = text[endIndex]
        return !next.isLetterOrDigit() && next != '_'
    }

    fun findAutocompleteQuery(
        text: String,
        cursorIndex: Int,
        participantDisplayNames: Collection<String> = emptyList()
    ): MentionQuery? {
        if (text.isEmpty()) return null
        val cursor = cursorIndex.coerceIn(0, text.length)
        if (cursor <= 0) return null

        val minIdx = (cursor - MAX_MENTION_QUERY_LEN - 1).coerceAtLeast(0)
        var atIdx = -1
        for (i in cursor - 1 downTo minIdx) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') return null
            if (ch == '@') {
                atIdx = i
                break
            }
            // Disallow punctuation separators that indicate a previous closed token.
            if (ch == ',' || ch == ';' || ch == '!' || ch == '?' || ch == '(' || ch == ')' ||
                ch == '[' || ch == ']' || ch == '{' || ch == '}' || ch == ':' || ch == '"'
            ) {
                return null
            }
        }
        if (atIdx < 0 || !isValidBoundaryBefore(text, atIdx)) return null

        val rawQuery = text.substring(atIdx + 1, cursor)
        if (rawQuery.isEmpty()) {
            return MentionQuery(prefix = "", startIndex = atIdx, endIndex = cursor)
        }
        // Trailing space means the mention token is complete (e.g. right after inserting `@Alex `).
        if (rawQuery.last().isWhitespace()) return null
        if (rawQuery.any { it == '\t' }) return null

        if (rawQuery.contains(' ')) {
            val lowered = rawQuery.lowercase()
            val matchesMultiWord = participantDisplayNames.any { name ->
                name.contains(' ') && name.lowercase().startsWith(lowered)
            }
            if (!matchesMultiWord) return null
        }

        return MentionQuery(
            prefix = rawQuery.lowercase(),
            startIndex = atIdx,
            endIndex = cursor
        )
    }

    fun resolveOutgoingMentions(
        text: String,
        participants: List<ChatParticipant>,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ): ResolvedMentions {
        if (text.indexOf('@') < 0) return ResolvedMentions(emptyList(), false)

        val mentionEveryone = containsToken(text, EVERYONE_TOKEN) || containsToken(text, "all")
        val idByLowerName = LinkedHashMap<String, String>()
        // Prioritize explicit selections recorded from autocomplete (handles renames/spaces).
        for ((nameKey, peerId) in pendingMentionPeerIds) {
            val cleanName = nameKey.trim().lowercase()
            if (cleanName.isNotEmpty() && peerId.isNotBlank()) {
                idByLowerName[cleanName] = peerId
            }
        }
        for (p in participants) {
            val cleanName = p.displayName.trim().lowercase()
            if (cleanName.isNotEmpty() && p.peerId.isNotBlank() && cleanName !in idByLowerName) {
                idByLowerName[cleanName] = p.peerId
            }
        }

        val sortedCandidates = idByLowerName.keys.sortedByDescending { it.length }
        val matchedIds = LinkedHashSet<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '@' && isValidBoundaryBefore(text, i)) {
                var matchedLen = 0
                var matchedPeerId: String? = null
                for (cand in sortedCandidates) {
                    val end = i + 1 + cand.length
                    if (end <= text.length &&
                        text.regionMatches(i + 1, cand, 0, cand.length, ignoreCase = true) &&
                        isValidBoundaryAfter(text, end)
                    ) {
                        matchedLen = cand.length
                        matchedPeerId = idByLowerName[cand]
                        break
                    }
                }
                if (matchedLen > 0 && matchedPeerId != null) {
                    matchedIds.add(matchedPeerId)
                    i += 1 + matchedLen
                    continue
                }
            }
            i++
        }
        return ResolvedMentions(mentionedPeerIds = matchedIds.toList(), mentionEveryone = mentionEveryone)
    }

    fun isMessageTaggedForMe(
        msg: ChatMessageRecord,
        localPeerId: String,
        localDisplayName: String
    ): Boolean {
        if (msg.deleted || msg.recordType != ChatProtocolConstants.RECORD_MESSAGE) return false
        if (msg.mentionEveryone) return true
        if (localPeerId.isNotBlank() && msg.mentionedPeerIds.contains(localPeerId)) return true
        if (msg.text.indexOf('@') < 0) return false
        if (containsToken(msg.text, EVERYONE_TOKEN) || containsToken(msg.text, "all")) return true
        val cleanLocalName = localDisplayName.trim()
        return cleanLocalName.isNotEmpty() && containsToken(msg.text, cleanLocalName)
    }

    fun findMentionRanges(
        text: String,
        mentionedPeerIds: List<String>,
        mentionEveryone: Boolean,
        participants: List<ChatParticipant>,
        localPeerId: String = "",
        localDisplayName: String = ""
    ): List<MentionRange> {
        if (text.indexOf('@') < 0) return emptyList()

        data class Token(val lower: String, val isEveryone: Boolean)
        val tokenMap = LinkedHashMap<String, Token>()
        tokenMap[EVERYONE_TOKEN] = Token(EVERYONE_TOKEN, true)
        tokenMap["all"] = Token("all", true)

        val mentionedSet = mentionedPeerIds.toSet()
        for (p in participants) {
            val clean = p.displayName.trim()
            if (clean.isNotEmpty() && (p.peerId in mentionedSet || clean.isNotEmpty())) {
                tokenMap.putIfAbsent(clean.lowercase(), Token(clean.lowercase(), false))
            }
        }
        if (localDisplayName.isNotBlank() && (mentionEveryone || localPeerId in mentionedSet || text.contains("@", false))) {
            tokenMap.putIfAbsent(localDisplayName.trim().lowercase(), Token(localDisplayName.trim().lowercase(), false))
        }

        val sortedTokens = tokenMap.values.sortedByDescending { it.lower.length }
        val ranges = ArrayList<MentionRange>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '@' && isValidBoundaryBefore(text, i)) {
                var matched: Token? = null
                for (tok in sortedTokens) {
                    val end = i + 1 + tok.lower.length
                    if (end <= text.length &&
                        text.regionMatches(i + 1, tok.lower, 0, tok.lower.length, ignoreCase = true) &&
                        isValidBoundaryAfter(text, end)
                    ) {
                        matched = tok
                        break
                    }
                }
                if (matched != null) {
                    val end = i + 1 + matched.lower.length
                    ranges.add(MentionRange(start = i, end = end, isEveryone = matched.isEveryone))
                    i = end
                    continue
                }
            }
            i++
        }
        return ranges
    }

    fun containsToken(text: String, tokenWithoutAt: String): Boolean {
        val clean = tokenWithoutAt.trim()
        if (clean.isEmpty() || text.indexOf('@') < 0) return false
        var idx = text.indexOf('@')
        while (idx >= 0) {
            val end = idx + 1 + clean.length
            if (end <= text.length &&
                isValidBoundaryBefore(text, idx) &&
                text.regionMatches(idx + 1, clean, 0, clean.length, ignoreCase = true) &&
                isValidBoundaryAfter(text, end)
            ) {
                return true
            }
            idx = text.indexOf('@', idx + 1)
        }
        return false
    }
}
