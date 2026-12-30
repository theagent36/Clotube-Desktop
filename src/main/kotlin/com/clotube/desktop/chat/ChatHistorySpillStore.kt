package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Memory-bounded hot/cold chat history store with indexed JSONL disk spillover.
 *
 * Concurrency invariant (mirrors v2.4.8 WatchPartySyncController.playStateLock fix):
 * - Allocating `msgSeq`, appending to the hot RAM tier, triggering spillover, and invoking
 *   `onCommitted` broadcast enqueue all happen inside one `synchronized(chatStateLock)` block
 *   so concurrent senders, edits, deletes, and `HISTORY_PAGE` reads never observe out-of-order
 *   sequence numbers.
 *
 * Identity invariant:
 * - Every persisted record stores canonical `senderAccountUsername` (never the nickname).
 */
class ChatHistorySpillStore(
    val roomArchiveId: String,
    val roomTitle: String,
    val sessionRootDir: File,
    val historyRootDir: File,
    val heapCapMb: Int = ChatProtocolConstants.DEFAULT_HEAP_CAP_MB,
    private val spillTriggerBytesOverride: Long? = null,
    private val spillTargetRecordCountOverride: Int? = null,
    private val runtimeUsedBytesProvider: () -> Long = {
        val rt = Runtime.getRuntime()
        rt.totalMemory() - rt.freeMemory()
    }
) {
    private val gson = Gson()
    private val chatStateLock = Any()

    private val segmentsDir: File = File(sessionRootDir, "segments").apply { mkdirs() }
    private val indexFile: File = File(segmentsDir, "index.jsonl")
    private val metaFile: File = File(sessionRootDir, "meta.json")

    private val hotRecords = ArrayDeque<ChatMessageRecord>()
    private val indexEntries = mutableListOf<ChatSegmentIndexEntry>()
    private val pinnedMsgIds = linkedSetOf<String>()

    private var lastSeq: Long = 0L
    private var totalMessageCount: Long = 0L
    private var hotEstimatedBytes: Long = 0L
    private var createdAtMs: Long = System.currentTimeMillis()
    private var spilledDiskBytes: Long = 0L
    private var savedKeyManifest: WatchPartyChatCrypto.ArchiveKeyManifest? = null

    // Bounded live-transfer snapshot & mutation journal state (guarded by chatStateLock).
    @Volatile private var transferFrozen: Boolean = false
    private var activeTransferOfferId: String? = null
    private var activeTransferEpoch: Long = 0L
    private var activeTransferCutSeq: Long = 0L
    private var transferSnapshotDir: File? = null
    private var mutationJournalOverflowed: Boolean = false
    private val journalNewRecords = ArrayList<ChatMessageRecord>()
    private val journalEditRecords = ArrayList<ChatMessageRecord>()
    private val journalReactionRecords = ArrayList<ChatMessageRecord>()
    private val journalPinRecords = ArrayList<ChatMessageRecord>()
    private val journalHardDeletes = LinkedHashMap<String, TransferHardDeleteTombstone>()

    private val capBytes: Long = heapCapMb.coerceAtLeast(1) * 1024L * 1024L
    private val softSpillBytes: Long = spillTriggerBytesOverride ?: (capBytes * ChatProtocolConstants.SOFT_SPILL_RATIO).toLong()
    private val hardBackpressureBytes: Long = (capBytes * ChatProtocolConstants.HARD_BACKPRESSURE_RATIO).toLong()

    init {
        loadExistingIndexIfPresent()
    }

    /**
     * Copies a previously saved archive from `%APPDATA%\Clotube\chat-history\<roomArchiveId>`
     * into the active session directory and hydrates `lastSeq` from `index.jsonl` so resumed
     * rooms continue strictly at `lastSeq + 1`.
     */
    private fun loadExistingIndexIfPresent() {
        synchronized(chatStateLock) {
            if (metaFile.exists() && metaFile.length() > 0L) {
                try {
                    val meta = gson.fromJson(metaFile.readText(StandardCharsets.UTF_8), ChatSavedRoomMeta::class.java)
                    if (meta != null) {
                        createdAtMs = meta.createdAtMs.takeIf { it > 0L } ?: createdAtMs
                        lastSeq = maxOf(lastSeq, meta.lastSeq)
                        totalMessageCount = maxOf(totalMessageCount, meta.totalMessages)
                        if (meta.hasKeyCheck) {
                            savedKeyManifest = WatchPartyChatCrypto.ArchiveKeyManifest(
                                keyMode = meta.keyMode ?: WatchPartyChatCrypto.ARCHIVE_KEY_MODE_RECOVERY_KEY,
                                kdfSaltB64 = meta.kdfSaltB64,
                                kdfIterations = meta.kdfIterations,
                                keyCheckNonceB64 = meta.keyCheckNonceB64!!,
                                keyCheckCiphertextB64 = meta.keyCheckCiphertextB64!!,
                                wrappedRoomKeyIvB64 = meta.wrappedRoomKeyIvB64,
                                wrappedRoomKeyCtB64 = meta.wrappedRoomKeyCtB64
                            )
                        }
                    }
                } catch (_: Exception) {}
            }
            if (indexFile.exists() && indexFile.length() > 0L) {
                indexEntries.clear()
                spilledDiskBytes = 0L
                indexFile.forEachLine(StandardCharsets.UTF_8) { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) return@forEachLine
                    try {
                        val entry = gson.fromJson(trimmed, ChatSegmentIndexEntry::class.java) ?: return@forEachLine
                        indexEntries.add(entry)
                        spilledDiskBytes += entry.byteSize
                        if (entry.lastSeq > lastSeq) lastSeq = entry.lastSeq
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun currentLastSeq(): Long = synchronized(chatStateLock) { lastSeq }

    fun currentPinnedIds(): List<String> = synchronized(chatStateLock) { pinnedMsgIds.toList() }

    fun isBackpressureActive(): Boolean {
        val runtimeUsed = runtimeUsedBytesProvider().coerceAtLeast(0L)
        return hotEstimatedBytes >= hardBackpressureBytes || runtimeUsed >= hardBackpressureBytes
    }

    fun heapStats(mediaDiskBytes: Long, mediaQuotaMb: Int, mode: String): ChatHeapStats {
        synchronized(chatStateLock) {
            val runtimeUsed = runtimeUsedBytesProvider().coerceAtLeast(0L)
            return ChatHeapStats(
                capMb = heapCapMb,
                // Process JVM baseline heap (~15-25 MB on JDK 21) — reported separately from Chat Data Size.
                usedBytes = runtimeUsed,
                maxBytes = capBytes,
                hotRecordCount = hotRecords.size,
                // Exact accounted bytes of active chat messages/ciphertext (a few KB for short chats).
                hotEstimatedBytes = hotEstimatedBytes,
                spilledSegmentCount = indexEntries.size,
                spilledDiskBytes = spilledDiskBytes,
                mediaDiskBytes = mediaDiskBytes,
                mediaQuotaMb = mediaQuotaMb,
                lastSeq = lastSeq,
                backpressureActive = hotEstimatedBytes >= hardBackpressureBytes || runtimeUsed >= hardBackpressureBytes,
                mode = mode
            )
        }
    }

    class TransferInProgressException(message: String) : RuntimeException(message)

    sealed class EditCommitResult {
        data class Committed(val record: ChatMessageRecord) : EditCommitResult()
        data object NotFoundOrDeleted : EditCommitResult()
        data object SystemMessage : EditCommitResult()
        data object ForbiddenNotSender : EditCommitResult()
        data class RevisionConflict(val currentRevision: Int) : EditCommitResult()
        data object TransferInProgress : EditCommitResult()
    }

    /**
     * Atomically validates sender ownership (zero Host override), monotonic `editRevision`,
     * and non-deleted/non-system status across hot RAM + spilled disk segments, appends the
     * opaque edit tombstone, and invokes [onCommitted] inside `synchronized(chatStateLock)`.
     */
    fun commitEditAtomic(
        targetMsgId: String,
        requestingPeerId: String,
        requestingAccountUsername: String,
        requestedEditRevision: Int?,
        e2eeVersion: Int,
        e2eeIv: String,
        e2eePayload: String,
        e2eeAad: String?,
        serverTimestampMs: Long = System.currentTimeMillis(),
        onCommitted: ((ChatMessageRecord) -> Unit)? = null
    ): EditCommitResult {
        if (targetMsgId.isBlank()) return EditCommitResult.NotFoundOrDeleted
        synchronized(chatStateLock) {
            if (transferFrozen) return EditCommitResult.TransferInProgress
            val target = findMaterializedLocked(targetMsgId) ?: return EditCommitResult.NotFoundOrDeleted
            if (target.deleted) return EditCommitResult.NotFoundOrDeleted
            if (target.recordType == ChatProtocolConstants.RECORD_SYSTEM) return EditCommitResult.SystemMessage

            val isSameSender = target.senderPeerId == requestingPeerId ||
                (target.senderAccountUsername.isNotBlank() &&
                    requestingAccountUsername.isNotBlank() &&
                    target.senderAccountUsername.equals(requestingAccountUsername, ignoreCase = true))
            if (!isSameSender) return EditCommitResult.ForbiddenNotSender

            val nextRevision = target.editRevision + 1
            if (requestedEditRevision != null && requestedEditRevision != nextRevision) {
                return EditCommitResult.RevisionConflict(currentRevision = target.editRevision)
            }

            val seq = lastSeq + 1L
            val rec = ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_EDIT,
                msgSeq = seq,
                msgId = UUID.randomUUID().toString(),
                senderPeerId = requestingPeerId,
                senderAccountUsername = requestingAccountUsername,
                senderDisplayName = "",
                sentAtMs = serverTimestampMs,
                editedAtMs = serverTimestampMs,
                editRevision = nextRevision,
                targetMsgId = target.msgId,
                targetMsgSeq = target.msgSeq,
                editSenderPeerId = requestingPeerId,
                text = "",
                e2eeVersion = e2eeVersion,
                e2eeIv = e2eeIv,
                e2eePayload = e2eePayload,
                e2eeAad = e2eeAad
            )
            lastSeq = seq
            hotRecords.addLast(rec)
            hotEstimatedBytes += accountedRecordBytes(rec)
            recordJournalMutationLocked(rec)
            maybeSpillOldestLocked()
            onCommitted?.invoke(rec)
            return EditCommitResult.Committed(rec)
        }
    }

    fun findMaterializedMessage(targetMsgId: String): ChatMessageRecord? {
        if (targetMsgId.isBlank()) return null
        return synchronized(chatStateLock) { findMaterializedLocked(targetMsgId) }
    }

    private fun findMaterializedLocked(targetMsgId: String): ChatMessageRecord? {
        var base: ChatMessageRecord? = null
        val overlays = ArrayList<ChatMessageRecord>()

        for (rec in hotRecords) {
            when {
                rec.msgId == targetMsgId &&
                    (rec.recordType == ChatProtocolConstants.RECORD_MESSAGE ||
                        rec.recordType == ChatProtocolConstants.RECORD_SYSTEM) -> base = rec
                rec.targetMsgId == targetMsgId &&
                    rec.recordType != ChatProtocolConstants.RECORD_MESSAGE &&
                    rec.recordType != ChatProtocolConstants.RECORD_SYSTEM -> overlays.add(rec)
            }
        }

        if (base == null) {
            for (idx in indexEntries.size - 1 downTo 0) {
                val recs = readSegment(indexEntries[idx].fileName)
                for (i in recs.size - 1 downTo 0) {
                    val rec = recs[i]
                    if (rec.msgId == targetMsgId &&
                        (rec.recordType == ChatProtocolConstants.RECORD_MESSAGE ||
                            rec.recordType == ChatProtocolConstants.RECORD_SYSTEM)
                    ) {
                        base = rec
                    } else if (rec.targetMsgId == targetMsgId &&
                        rec.recordType != ChatProtocolConstants.RECORD_MESSAGE &&
                        rec.recordType != ChatProtocolConstants.RECORD_SYSTEM
                    ) {
                        overlays.add(rec)
                    }
                }
                if (base != null) break
            }
        } else {
            val minSeq = base.msgSeq
            for (entry in indexEntries) {
                if (entry.lastSeq < minSeq) continue
                val recs = readSegment(entry.fileName)
                for (rec in recs) {
                    if (rec.targetMsgId == targetMsgId &&
                        rec.recordType != ChatProtocolConstants.RECORD_MESSAGE &&
                        rec.recordType != ChatProtocolConstants.RECORD_SYSTEM
                    ) {
                        overlays.add(rec)
                    }
                }
            }
        }

        var current = base ?: return null
        val seenOverlayIds = HashSet<String>(overlays.size)
        val orderedOverlays = overlays
            .filter { it.msgId.isBlank() || seenOverlayIds.add(it.msgId) }
            .sortedBy { it.msgSeq }
        for (op in orderedOverlays) {
            current = applyOverlay(current, op)
        }
        return current
    }

    /**
     * Atomically assigns `msgSeq`, stores the record in the hot RAM tier, spills oldest records
     * to an indexed JSONL segment when crossing the soft threshold, and invokes [onCommitted]
     * inside the same lock to strictly preserve broadcast ordering.
     */
    fun appendRecord(
        builder: (seq: Long) -> ChatMessageRecord,
        onCommitted: ((ChatMessageRecord) -> Unit)? = null
    ): ChatMessageRecord {
        synchronized(chatStateLock) {
            if (transferFrozen) {
                throw TransferInProgressException("Chat transfer in progress; retry shortly")
            }
            val seq = lastSeq + 1L
            val record = builder(seq)
            lastSeq = seq
            hotRecords.addLast(record)
            hotEstimatedBytes += accountedRecordBytes(record)

            if (record.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                totalMessageCount += 1L
            } else if (record.recordType == ChatProtocolConstants.RECORD_PIN && !record.targetMsgId.isNullOrBlank()) {
                if (record.pinned) pinnedMsgIds.add(record.targetMsgId) else pinnedMsgIds.remove(record.targetMsgId)
            }
            recordJournalMutationLocked(record)

            maybeSpillOldestLocked()
            onCommitted?.invoke(record)
            return record
        }
    }

    fun recentMaterializedMessages(limit: Int = ChatProtocolConstants.INITIAL_TAIL_SIZE): Pair<List<ChatMessageRecord>, Boolean> {
        val page = queryHistoryPage(beforeSeq = null, limit = limit)
        return page.messages to page.hasMore
    }

    /**
     * Lazily returns a page of materialized message objects strictly older than [beforeSeq]
     * (or the latest messages when [beforeSeq] is null), reading ONLY matching JSONL segment(s)
     * from disk and overlaying append-only edit/delete/reaction/pin tombstones.
     */
    fun queryHistoryPage(
        beforeSeq: Long?,
        limit: Int = ChatProtocolConstants.DEFAULT_HISTORY_PAGE_SIZE,
        filterSenderAccount: String? = null,
        beforeTimestampMs: Long? = null
    ): HistoryPageResult {
        val safeLimit = limit.coerceIn(1, ChatProtocolConstants.MAX_HISTORY_PAGE_SIZE)
        val senderFilter = filterSenderAccount?.trim()?.takeIf { it.isNotEmpty() }

        synchronized(chatStateLock) {
            // Collect base message records and overlay events from hot RAM + only relevant disk segments.
            val baseMessages = LinkedHashMap<String, ChatMessageRecord>()
            val overlayRecords = ArrayList<ChatMessageRecord>()

            val neededSegments = indexEntries.filter { entry ->
                val seqMatch = beforeSeq == null || entry.firstSeq < beforeSeq
                val tsMatch = beforeTimestampMs == null || entry.firstTimestampMs <= beforeTimestampMs
                val senderMatch = senderFilter == null || entry.senderAccountUsernames.any {
                    it.equals(senderFilter, ignoreCase = true)
                }
                seqMatch && tsMatch && senderMatch
            }

            // Read segments from newest to oldest so we can stop once we satisfy `safeLimit + 1` messages
            // (always scanning overlays newer than the oldest loaded base message).
            val chosenBaseById = LinkedHashMap<String, ChatMessageRecord>()
            var scannedAllMatchingSegments = true
            var earliestNeededSeq = Long.MAX_VALUE

            // First gather all base messages in hot RAM that match filters.
            val hotMatching = mutableListOf<ChatMessageRecord>()
            for (rec in hotRecords) {
                when (rec.recordType) {
                    ChatProtocolConstants.RECORD_MESSAGE, ChatProtocolConstants.RECORD_SYSTEM -> {
                        val seqOk = beforeSeq == null || rec.msgSeq < beforeSeq
                        val tsOk = beforeTimestampMs == null || rec.sentAtMs <= beforeTimestampMs
                        val senderOk = senderFilter == null || rec.senderAccountUsername.equals(senderFilter, ignoreCase = true)
                        if (seqOk && tsOk && senderOk) {
                            hotMatching.add(rec)
                        }
                    }
                    else -> overlayRecords.add(rec)
                }
            }
            for (m in hotMatching.asReversed()) {
                chosenBaseById[m.msgId] = m
                if (m.msgSeq < earliestNeededSeq) earliestNeededSeq = m.msgSeq
            }

            // Scan spilled segments newest-first until we have > safeLimit base messages (to compute hasMore accurately).
            val loadedOverlaySegments = mutableSetOf<String>()
            for (segIdx in neededSegments.size - 1 downTo 0) {
                val entry = neededSegments[segIdx]
                if (chosenBaseById.size >= safeLimit + 1) {
                    scannedAllMatchingSegments = false
                    break
                }
                val recs = readSegment(entry.fileName)
                loadedOverlaySegments.add(entry.fileName)
                for (i in recs.size - 1 downTo 0) {
                    val rec = recs[i]
                    when (rec.recordType) {
                        ChatProtocolConstants.RECORD_MESSAGE, ChatProtocolConstants.RECORD_SYSTEM -> {
                            val seqOk = beforeSeq == null || rec.msgSeq < beforeSeq
                            val tsOk = beforeTimestampMs == null || rec.sentAtMs <= beforeTimestampMs
                            val senderOk = senderFilter == null || rec.senderAccountUsername.equals(senderFilter, ignoreCase = true)
                            if (seqOk && tsOk && senderOk && !chosenBaseById.containsKey(rec.msgId)) {
                                chosenBaseById[rec.msgId] = rec
                                if (rec.msgSeq < earliestNeededSeq) earliestNeededSeq = rec.msgSeq
                            }
                        }
                        else -> overlayRecords.add(rec)
                    }
                }
            }

            val hasMoreFromExtra = chosenBaseById.size > safeLimit
            val pageBases = chosenBaseById.values
                .sortedBy { it.msgSeq }
                .takeLast(safeLimit)
            val pageMsgIds = pageBases.map { it.msgId }.toSet()
            val pageMinSeq = pageBases.minOfOrNull { it.msgSeq } ?: Long.MAX_VALUE

            // Also scan any newer spilled segments not yet loaded that may hold edit/delete/reaction tombstones
            // targeting messages in `pageMsgIds`.
            if (pageMsgIds.isNotEmpty()) {
                for (entry in indexEntries) {
                    if (entry.fileName in loadedOverlaySegments) continue
                    if (entry.lastSeq < pageMinSeq) continue
                    val recs = readSegment(entry.fileName)
                    for (rec in recs) {
                        if (rec.recordType != ChatProtocolConstants.RECORD_MESSAGE &&
                            rec.recordType != ChatProtocolConstants.RECORD_SYSTEM &&
                            rec.targetMsgId in pageMsgIds
                        ) {
                            overlayRecords.add(rec)
                        }
                    }
                }
            }

            for (m in pageBases) {
                baseMessages[m.msgId] = m
            }

            // Apply overlay mutations in strict chronological msgSeq order.
            overlayRecords.sortedBy { it.msgSeq }.forEach { op ->
                val targetId = op.targetMsgId ?: return@forEach
                val existing = baseMessages[targetId] ?: return@forEach
                baseMessages[targetId] = applyOverlay(existing, op)
            }

            val sorted = baseMessages.values.sortedBy { it.msgSeq }
            val oldest = sorted.minOfOrNull { it.msgSeq } ?: beforeSeq ?: 0L
            val hasMore = hasMoreFromExtra || !scannedAllMatchingSegments
            return HistoryPageResult(
                messages = sorted,
                hasMore = hasMore,
                oldestSeq = oldest,
                lastSeq = lastSeq
            )
        }
    }

    /**
     * Forces a flush of every remaining hot-RAM record into an indexed JSONL segment on disk.
     * Used during graceful shutdown when `Keep history on exit` is enabled.
     */
    fun flushHotTailToDisk(): Int {
        synchronized(chatStateLock) {
            if (hotRecords.isEmpty()) {
                writeMetaLocked(keepMedia = false)
                return 0
            }
            val batch = ArrayList<ChatMessageRecord>(hotRecords.size)
            while (hotRecords.isNotEmpty()) {
                batch.add(hotRecords.removeFirst())
            }
            hotEstimatedBytes = 0L
            writeSegmentLocked(batch)
            writeMetaLocked(keepMedia = false)
            return batch.size
        }
    }

    /**
     * Copies flushed JSONL segments, `index.jsonl`, and `meta.json` (plus optional media files)
     * into `%APPDATA%\Clotube\chat-history\<roomArchiveId>\` so the Chat Host can resume later.
     * Never writes invite tokens, PIN hashes, or ephemeral encryption keys.
     */
    fun persistArchiveToHistoryDir(keepMedia: Boolean, mediaSourceDir: File? = null): ChatSavedRoomMeta {
        synchronized(chatStateLock) {
            flushHotTailToDisk()
            val targetDir = File(historyRootDir, safeArchiveId(roomArchiveId)).apply { mkdirs() }
            val targetSegDir = File(targetDir, "segments").apply { mkdirs() }
            val activeJsonlNames = segmentsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".jsonl") }
                ?.map { it.name }
                ?.toSet()
                .orEmpty()
            // Remove stale archive segments that were purged during hard-delete.
            targetSegDir.listFiles()?.forEach { existing ->
                if (existing.isFile && existing.name.endsWith(".jsonl") && existing.name !in activeJsonlNames) {
                    existing.delete()
                }
            }
            segmentsDir.listFiles()?.forEach { src ->
                if (src.isFile && src.name.endsWith(".jsonl")) {
                    src.copyTo(File(targetSegDir, src.name), overwrite = true)
                }
            }
            if (keepMedia && mediaSourceDir != null && mediaSourceDir.exists()) {
                val targetMediaDir = File(targetDir, "media").apply { mkdirs() }
                mediaSourceDir.listFiles()?.forEach { src ->
                    if (src.isFile) {
                        src.copyTo(File(targetMediaDir, src.name), overwrite = true)
                    }
                }
                val thumbsSourceDir = File(mediaSourceDir.parentFile ?: mediaSourceDir, "thumbs")
                if (thumbsSourceDir.exists() && thumbsSourceDir.isDirectory) {
                    val targetThumbsDir = File(targetDir, "thumbs").apply { mkdirs() }
                    thumbsSourceDir.listFiles()?.forEach { src ->
                        if (src.isFile) {
                            src.copyTo(File(targetThumbsDir, src.name), overwrite = true)
                        }
                    }
                }
            }
            // Refresh non-secret key manifest from target archive dir if stamped after launch.
            val targetMetaFile = File(targetDir, "meta.json")
            if (savedKeyManifest == null && targetMetaFile.exists()) {
                try {
                    val existing = gson.fromJson(targetMetaFile.readText(StandardCharsets.UTF_8), ChatSavedRoomMeta::class.java)
                    if (existing != null && existing.hasKeyCheck) {
                        savedKeyManifest = WatchPartyChatCrypto.ArchiveKeyManifest(
                            keyMode = existing.keyMode ?: WatchPartyChatCrypto.ARCHIVE_KEY_MODE_RECOVERY_KEY,
                            kdfSaltB64 = existing.kdfSaltB64,
                            kdfIterations = existing.kdfIterations,
                            keyCheckNonceB64 = existing.keyCheckNonceB64!!,
                            keyCheckCiphertextB64 = existing.keyCheckCiphertextB64!!,
                            wrappedRoomKeyIvB64 = existing.wrappedRoomKeyIvB64,
                            wrappedRoomKeyCtB64 = existing.wrappedRoomKeyCtB64
                        )
                    }
                } catch (_: Exception) {}
            }
            val meta = buildMetaLocked(keepMedia = keepMedia, rootForSize = targetDir)
            targetMetaFile.writeText(gson.toJson(meta), StandardCharsets.UTF_8)
            return meta
        }
    }

    /**
     * Zero-trace physical purge of a message across hot RAM, pending reply/pin references,
     * spilled JSONL segments, `index.jsonl`, and any existing saved archive directory.
     *
     * Preserves `lastSeq` monotonically so subsequent messages continue cleanly at `lastSeq + 1`.
     * Invokes [onDeleted] inside `synchronized(chatStateLock)` to keep broadcast ordering atomic.
     */
    fun hardDeleteMessage(
        targetMsgId: String,
        onDeleted: ((HardDeleteResult) -> Unit)? = null
    ): HardDeleteResult? {
        if (targetMsgId.isBlank()) return null
        synchronized(chatStateLock) {
            if (transferFrozen) {
                throw TransferInProgressException("Chat transfer in progress; retry shortly")
            }
            val result = purgeTargetLocked(targetMsgId, requireExistingBase = true) ?: return null
            recordJournalHardDeleteLocked(result.msgId, result.msgSeq, result.mediaIds)
            onDeleted?.invoke(result)
            return result
        }
    }

    private fun purgeTargetLocked(targetMsgId: String, requireExistingBase: Boolean): HardDeleteResult? {
        var removedSeq = 0L
        val removedMediaIds = linkedSetOf<String>()
        var foundBase = false
        var touchedAnyRecord = false

        // 1. Purge target, its overlay ops, and scrub reply quotes in hot RAM.
        val keptHot = ArrayDeque<ChatMessageRecord>(hotRecords.size)
        var nextHotBytes = 0L
        for (rec in hotRecords) {
            when {
                rec.msgId == targetMsgId -> {
                    touchedAnyRecord = true
                    if (rec.recordType == ChatProtocolConstants.RECORD_MESSAGE || rec.recordType == ChatProtocolConstants.RECORD_SYSTEM) {
                        foundBase = true
                        removedSeq = rec.msgSeq
                        rec.allAttachments.forEach { a ->
                            a.mediaId.takeIf { it.isNotBlank() }?.let { removedMediaIds.add(it) }
                        }
                    }
                }
                rec.targetMsgId == targetMsgId -> {
                    touchedAnyRecord = true
                    // Drop old EDIT/DELETE/REACTION/PIN records targeting the deleted message.
                }
                rec.replyToMsgId == targetMsgId -> {
                    touchedAnyRecord = true
                    val scrubbed = rec.copy(replyToMsgId = null, replyToDisplayName = null, replyToSnippet = null)
                    keptHot.addLast(scrubbed)
                    nextHotBytes += accountedRecordBytes(scrubbed)
                }
                else -> {
                    keptHot.addLast(rec)
                    nextHotBytes += accountedRecordBytes(rec)
                }
            }
        }
        hotRecords.clear()
        hotRecords.addAll(keptHot)
        hotEstimatedBytes = nextHotBytes

        // 2. Purge target, its overlay ops, and scrub reply quotes across spilled JSONL segments.
        var indexChanged = false
        val updatedIndex = mutableListOf<ChatSegmentIndexEntry>()
        var nextSpilledBytes = 0L

        for (entry in indexEntries) {
            val recs = readSegment(entry.fileName)
            if (recs.isEmpty()) {
                File(segmentsDir, File(entry.fileName).name).delete()
                indexChanged = true
                continue
            }
            var segDirty = false
            val kept = ArrayList<ChatMessageRecord>(recs.size)
            for (rec in recs) {
                when {
                    rec.msgId == targetMsgId -> {
                        segDirty = true
                        touchedAnyRecord = true
                        if (rec.recordType == ChatProtocolConstants.RECORD_MESSAGE || rec.recordType == ChatProtocolConstants.RECORD_SYSTEM) {
                            foundBase = true
                            removedSeq = rec.msgSeq
                            rec.allAttachments.forEach { a ->
                                a.mediaId.takeIf { it.isNotBlank() }?.let { removedMediaIds.add(it) }
                            }
                        }
                    }
                    rec.targetMsgId == targetMsgId -> {
                        segDirty = true
                        touchedAnyRecord = true
                    }
                    rec.replyToMsgId == targetMsgId -> {
                        segDirty = true
                        touchedAnyRecord = true
                        kept.add(rec.copy(replyToMsgId = null, replyToDisplayName = null, replyToSnippet = null))
                    }
                    else -> kept.add(rec)
                }
            }

            if (!segDirty) {
                updatedIndex.add(entry)
                nextSpilledBytes += entry.byteSize
            } else {
                indexChanged = true
                val safeName = File(entry.fileName).name
                val segFile = File(segmentsDir, safeName)
                if (kept.isEmpty()) {
                    segFile.delete()
                } else {
                    val rewritten = rewriteSegmentFileAtomicLocked(segFile, kept)
                    updatedIndex.add(rewritten)
                    nextSpilledBytes += rewritten.byteSize
                }
            }
        }

        if (indexChanged) {
            indexEntries.clear()
            indexEntries.addAll(updatedIndex)
            spilledDiskBytes = nextSpilledBytes
            rewriteIndexFileAtomicLocked()
        }

        if (requireExistingBase && !foundBase) {
            return null
        }

        val removedPin = pinnedMsgIds.remove(targetMsgId)
        if (foundBase) {
            totalMessageCount = (totalMessageCount - 1L).coerceAtLeast(0L)
        }
        if (foundBase || touchedAnyRecord || removedPin || !requireExistingBase) {
            writeMetaLocked(keepMedia = false)
            purgeSavedArchiveDirLocked(targetMsgId, removedMediaIds)
        }

        return HardDeleteResult(
            msgId = targetMsgId,
            msgSeq = removedSeq,
            mediaId = removedMediaIds.firstOrNull(),
            mediaIds = removedMediaIds.toList(),
            pinnedMsgIds = pinnedMsgIds.toList()
        )
    }

    // ==================== Live Transfer Snapshot, Delta & Tombstone Reconciliation ====================

    data class TransferSegmentSnapshot(
        val offerId: String,
        val transferEpoch: Long,
        val cutSeq: Long,
        val totalMessages: Long,
        val pinnedMsgIds: List<String>,
        val createdAtMs: Long,
        val snapshotDir: File,
        val segments: List<TransferSegmentFileEntry>,
        val keyManifest: WatchPartyChatCrypto.ArchiveKeyManifest?
    )

    data class DeltaApplyResult(
        val finalLastSeq: Long,
        val purgedMediaIds: List<String>,
        val appliedNewCount: Int,
        val appliedEditCount: Int,
        val appliedHardDeleteCount: Int
    )

    fun isTransferFrozen(): Boolean = synchronized(chatStateLock) { transferFrozen }

    fun beginTransferSnapshot(offerId: String, transferEpoch: Long): TransferSegmentSnapshot {
        require(offerId.isNotBlank()) { "offerId must not be blank" }
        synchronized(chatStateLock) {
            clearTransferStateLocked()
            flushHotTailToDisk()

            val snapDir = File(sessionRootDir, "transfer-snap-${transferEpoch}_${UUID.randomUUID().toString().take(6)}")
            val snapSegDir = File(snapDir, "segments").apply { mkdirs() }
            val segmentEntries = ArrayList<TransferSegmentFileEntry>(indexEntries.size)

            for (entry in indexEntries) {
                val safeName = File(entry.fileName).name
                val srcFile = File(segmentsDir, safeName)
                if (!srcFile.exists() || !srcFile.isFile) continue
                val dstFile = File(snapSegDir, safeName)
                linkOrCopyFile(srcFile, dstFile)
                val sha = computeFileSha256Hex(dstFile)
                segmentEntries.add(
                    TransferSegmentFileEntry(
                        fileName = safeName,
                        firstSeq = entry.firstSeq,
                        lastSeq = entry.lastSeq,
                        firstTimestampMs = entry.firstTimestampMs,
                        lastTimestampMs = entry.lastTimestampMs,
                        senderAccountUsernames = entry.senderAccountUsernames,
                        senderPeerIds = entry.senderPeerIds,
                        byteSize = dstFile.length(),
                        recordCount = entry.recordCount,
                        sha256Hex = sha
                    )
                )
            }

            activeTransferOfferId = offerId
            activeTransferEpoch = transferEpoch
            activeTransferCutSeq = lastSeq
            transferSnapshotDir = snapDir
            mutationJournalOverflowed = false

            return TransferSegmentSnapshot(
                offerId = offerId,
                transferEpoch = transferEpoch,
                cutSeq = lastSeq,
                totalMessages = totalMessageCount,
                pinnedMsgIds = pinnedMsgIds.toList(),
                createdAtMs = createdAtMs,
                snapshotDir = snapDir,
                segments = segmentEntries,
                keyManifest = savedKeyManifest
            )
        }
    }

    fun resolveSnapshotSegmentFile(fileName: String): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return null
        if (!fileName.endsWith(".jsonl")) return null
        val safeName = File(fileName).name
        if (safeName != fileName) return null
        val snapSegDir = synchronized(chatStateLock) { transferSnapshotDir?.let { File(it, "segments") } } ?: return null
        val candidate = File(snapSegDir, safeName)
        return try {
            val canonicalDir = snapSegDir.canonicalFile
            val canonicalFile = candidate.canonicalFile
            if (canonicalFile.parentFile == canonicalDir && canonicalFile.exists() && canonicalFile.isFile) {
                canonicalFile
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun freezeForTransferAndExportDelta(
        offerId: String,
        manifestSha256: String,
        rosterUpdates: List<TransferRosterEntry> = emptyList(),
        mutedPeerIds: List<String> = emptyList(),
        bannedIps: Map<String, Long> = emptyMap()
    ): TransferDeltaBundle {
        synchronized(chatStateLock) {
            check(activeTransferOfferId == offerId) { "No active transfer snapshot for offerId=$offerId" }
            check(!mutationJournalOverflowed) { "Transfer mutation journal exceeded maximum capacity" }
            transferFrozen = true

            val pins = pinnedMsgIds.toList()
            val unsigned = TransferDeltaBundle(
                offerId = offerId,
                transferEpoch = activeTransferEpoch,
                cutSeq = activeTransferCutSeq,
                finalLastSeq = lastSeq,
                manifestSha256 = manifestSha256,
                newRecords = journalNewRecords.sortedBy { it.msgSeq },
                editRecords = selectHighestEditRevisions(journalEditRecords),
                reactionRecords = journalReactionRecords.sortedBy { it.msgSeq },
                pinRecords = journalPinRecords.sortedBy { it.msgSeq },
                pinnedMessageIds = pins,
                pinnedMessageId = pins.firstOrNull(),
                hardDeleteTombstones = journalHardDeletes.values.toList(),
                rosterUpdates = rosterUpdates,
                mutedPeerIds = mutedPeerIds,
                bannedIps = bannedIps,
                payloadSha256 = ""
            )
            return unsigned.copy(payloadSha256 = computeDeltaPayloadSha256(unsigned))
        }
    }

    fun unfreezeAndClearTransfer(offerId: String? = null) {
        synchronized(chatStateLock) {
            if (offerId != null && activeTransferOfferId != null && activeTransferOfferId != offerId) return
            clearTransferStateLocked()
        }
    }

    fun importSegmentFileFromStream(entry: TransferSegmentFileEntry, input: InputStream): ChatSegmentIndexEntry {
        val rawName = entry.fileName
        if (rawName.isBlank() || rawName.contains('/') || rawName.contains('\\') || rawName.contains("..") || !rawName.endsWith(".jsonl")) {
            throw SecurityException("Rejected unsafe segment filename: $rawName")
        }
        val safeName = File(rawName).name
        if (safeName != rawName || entry.byteSize < 0L || entry.sha256Hex.length != 64) {
            throw SecurityException("Rejected malformed segment manifest entry: $rawName")
        }
        val canonicalDir = segmentsDir.canonicalFile
        val targetFile = File(segmentsDir, safeName)
        if (targetFile.canonicalFile.parentFile != canonicalDir) {
            throw SecurityException("Segment path traversal blocked: $rawName")
        }
        val tmpFile = File(segmentsDir, "$safeName.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
        var totalBytes = 0L
        try {
            FileOutputStream(tmpFile).use { fos ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    totalBytes += read
                    if (totalBytes > entry.byteSize) {
                        throw SecurityException("Segment exceeded declared byte size: $safeName")
                    }
                    digest.update(buf, 0, read)
                    fos.write(buf, 0, read)
                }
                fos.flush()
                fos.fd.sync()
            }
            if (totalBytes != entry.byteSize) {
                throw SecurityException("Segment size mismatch for $safeName (expected ${entry.byteSize}, got $totalBytes)")
            }
            val actualSha = bytesToHex(digest.digest())
            if (!WatchPartyChatCrypto.constantTimeEquals(actualSha, entry.sha256Hex.lowercase())) {
                throw SecurityException("Segment SHA-256 mismatch for $safeName")
            }
            try {
                Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            buf.fill(0)
        }
        return ChatSegmentIndexEntry(
            fileName = safeName,
            firstSeq = entry.firstSeq,
            lastSeq = entry.lastSeq,
            firstTimestampMs = entry.firstTimestampMs,
            lastTimestampMs = entry.lastTimestampMs,
            senderAccountUsernames = entry.senderAccountUsernames,
            senderPeerIds = entry.senderPeerIds,
            byteSize = totalBytes,
            recordCount = entry.recordCount
        )
    }

    fun hydrateFromImportedManifest(
        manifest: TransferBundleManifest,
        importedEntries: List<ChatSegmentIndexEntry>
    ) {
        synchronized(chatStateLock) {
            hotRecords.clear()
            hotEstimatedBytes = 0L
            indexEntries.clear()
            indexEntries.addAll(importedEntries.sortedBy { it.firstSeq })
            spilledDiskBytes = indexEntries.sumOf { it.byteSize }
            pinnedMsgIds.clear()
            manifest.pinnedMessageIds.filter { it.isNotBlank() }.forEach { pinnedMsgIds.add(it) }
            manifest.pinnedMessageId?.takeIf { it.isNotBlank() }?.let { pinnedMsgIds.add(it) }
            lastSeq = manifest.cutSeq
            totalMessageCount = manifest.totalMessages.coerceAtLeast(0L)
            createdAtMs = manifest.createdAtMs.takeIf { it > 0L } ?: createdAtMs
            savedKeyManifest = if (!manifest.keyCheckNonceB64.isNullOrBlank() && !manifest.keyCheckCiphertextB64.isNullOrBlank()) {
                WatchPartyChatCrypto.ArchiveKeyManifest(
                    keyMode = manifest.keyMode ?: WatchPartyChatCrypto.ARCHIVE_KEY_MODE_RECOVERY_KEY,
                    kdfSaltB64 = manifest.kdfSaltB64,
                    kdfIterations = manifest.kdfIterations,
                    keyCheckNonceB64 = manifest.keyCheckNonceB64,
                    keyCheckCiphertextB64 = manifest.keyCheckCiphertextB64,
                    wrappedRoomKeyIvB64 = manifest.wrappedRoomKeyIvB64,
                    wrappedRoomKeyCtB64 = manifest.wrappedRoomKeyCtB64
                )
            } else {
                null
            }
            rewriteIndexFileAtomicLocked()
            writeMetaLocked(keepMedia = false)
        }
    }

    fun applyTransferDelta(
        delta: TransferDeltaBundle,
        expectedManifestSha256: String
    ): DeltaApplyResult {
        if (delta.manifestSha256.isBlank() ||
            !WatchPartyChatCrypto.constantTimeEquals(delta.manifestSha256.lowercase(), expectedManifestSha256.lowercase())
        ) {
            throw SecurityException("Delta manifest SHA-256 mismatch")
        }
        val expectedPayloadSha = computeDeltaPayloadSha256(delta)
        if (delta.payloadSha256.isBlank() ||
            !WatchPartyChatCrypto.constantTimeEquals(delta.payloadSha256.lowercase(), expectedPayloadSha)
        ) {
            throw SecurityException("Delta payload SHA-256 mismatch")
        }
        if (delta.finalLastSeq < delta.cutSeq) {
            throw IllegalArgumentException("Delta finalLastSeq (${delta.finalLastSeq}) < cutSeq (${delta.cutSeq})")
        }

        synchronized(chatStateLock) {
            if (delta.cutSeq != lastSeq) {
                throw IllegalStateException("Delta cutSeq (${delta.cutSeq}) does not match staged lastSeq ($lastSeq)")
            }

            val hardDeletedIds = delta.hardDeleteTombstones.map { it.msgId }.filter { it.isNotBlank() }.toSet()
            val allPurgedMediaIds = linkedSetOf<String>()
            for (t in delta.hardDeleteTombstones) {
                t.purgedMediaIds.filter { it.isNotBlank() }.forEach { allPurgedMediaIds.add(it) }
            }

            val existingHotIds = hotRecords.mapTo(HashSet()) { it.msgId }
            var appliedNew = 0
            for (rec in delta.newRecords.sortedBy { it.msgSeq }) {
                if (rec.msgSeq <= delta.cutSeq) continue
                if (rec.msgId in hardDeletedIds) {
                    rec.allAttachments.forEach { a -> a.mediaId.takeIf { it.isNotBlank() }?.let { allPurgedMediaIds.add(it) } }
                    continue
                }
                if (rec.msgId.isNotBlank() && !existingHotIds.add(rec.msgId)) continue
                hotRecords.addLast(rec)
                hotEstimatedBytes += accountedRecordBytes(rec)
                if (rec.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                    totalMessageCount += 1L
                }
                appliedNew++
            }

            var appliedEdits = 0
            val bestEdits = selectHighestEditRevisions(delta.editRecords)
            for (edit in bestEdits) {
                val targetId = edit.targetMsgId?.takeIf { it.isNotBlank() } ?: continue
                if (targetId in hardDeletedIds || edit.msgId in hardDeletedIds) continue
                if (edit.msgId.isNotBlank() && !existingHotIds.add(edit.msgId)) continue
                val current = findMaterializedLocked(targetId) ?: continue
                if (current.deleted) continue
                val shouldApply = when {
                    edit.editRevision > current.editRevision -> true
                    edit.editRevision == 0 && current.editRevision == 0 && edit.msgSeq > current.msgSeq -> true
                    else -> false
                }
                if (shouldApply) {
                    hotRecords.addLast(edit)
                    hotEstimatedBytes += accountedRecordBytes(edit)
                    appliedEdits++
                }
            }

            for (rx in delta.reactionRecords.sortedBy { it.msgSeq }) {
                val targetId = rx.targetMsgId?.takeIf { it.isNotBlank() } ?: continue
                if (targetId in hardDeletedIds || rx.msgId in hardDeletedIds) continue
                if (rx.msgId.isNotBlank() && !existingHotIds.add(rx.msgId)) continue
                hotRecords.addLast(rx)
                hotEstimatedBytes += accountedRecordBytes(rx)
            }

            for (pin in delta.pinRecords.sortedBy { it.msgSeq }) {
                val targetId = pin.targetMsgId?.takeIf { it.isNotBlank() } ?: continue
                if (targetId in hardDeletedIds || pin.msgId in hardDeletedIds) continue
                if (pin.msgId.isNotBlank() && !existingHotIds.add(pin.msgId)) continue
                hotRecords.addLast(pin)
                hotEstimatedBytes += accountedRecordBytes(pin)
            }

            pinnedMsgIds.clear()
            delta.pinnedMessageIds.filter { it.isNotBlank() && it !in hardDeletedIds }.forEach { pinnedMsgIds.add(it) }
            delta.pinnedMessageId?.takeIf { it.isNotBlank() && it !in hardDeletedIds }?.let { pinnedMsgIds.add(it) }

            var appliedHardDeletes = 0
            for (tombstone in delta.hardDeleteTombstones) {
                if (tombstone.msgId.isBlank()) continue
                val purged = purgeTargetLocked(tombstone.msgId, requireExistingBase = false)
                purged?.mediaIds?.filter { it.isNotBlank() }?.forEach { allPurgedMediaIds.add(it) }
                pinnedMsgIds.remove(tombstone.msgId)
                appliedHardDeletes++
            }

            lastSeq = maxOf(lastSeq, delta.finalLastSeq)
            maybeSpillOldestLocked()
            writeMetaLocked(keepMedia = false)

            return DeltaApplyResult(
                finalLastSeq = lastSeq,
                purgedMediaIds = allPurgedMediaIds.toList(),
                appliedNewCount = appliedNew,
                appliedEditCount = appliedEdits,
                appliedHardDeleteCount = appliedHardDeletes
            )
        }
    }

    private fun recordJournalMutationLocked(record: ChatMessageRecord) {
        if (activeTransferOfferId == null || mutationJournalOverflowed) return
        val total = journalNewRecords.size + journalEditRecords.size + journalReactionRecords.size +
            journalPinRecords.size + journalHardDeletes.size
        if (total >= ChatProtocolConstants.MAX_TRANSFER_JOURNAL_ENTRIES) {
            mutationJournalOverflowed = true
            return
        }
        when (record.recordType) {
            ChatProtocolConstants.RECORD_MESSAGE, ChatProtocolConstants.RECORD_SYSTEM -> journalNewRecords.add(record)
            ChatProtocolConstants.RECORD_EDIT -> journalEditRecords.add(record)
            ChatProtocolConstants.RECORD_REACTION -> journalReactionRecords.add(record)
            ChatProtocolConstants.RECORD_PIN -> journalPinRecords.add(record)
        }
    }

    private fun recordJournalHardDeleteLocked(targetMsgId: String, removedSeq: Long, removedMediaIds: Collection<String>) {
        if (activeTransferOfferId == null || mutationJournalOverflowed) return
        journalNewRecords.removeAll { it.msgId == targetMsgId }
        for (i in journalNewRecords.indices) {
            val rec = journalNewRecords[i]
            if (rec.replyToMsgId == targetMsgId) {
                journalNewRecords[i] = rec.copy(replyToMsgId = null, replyToDisplayName = null, replyToSnippet = null)
            }
        }
        journalEditRecords.removeAll { it.targetMsgId == targetMsgId || it.msgId == targetMsgId }
        journalReactionRecords.removeAll { it.targetMsgId == targetMsgId || it.msgId == targetMsgId }
        journalPinRecords.removeAll { it.targetMsgId == targetMsgId || it.msgId == targetMsgId }
        val prev = journalHardDeletes[targetMsgId]
        val mergedMedia = linkedSetOf<String>()
        prev?.purgedMediaIds?.let { mergedMedia.addAll(it) }
        mergedMedia.addAll(removedMediaIds.filter { it.isNotBlank() })
        journalHardDeletes[targetMsgId] = TransferHardDeleteTombstone(
            msgId = targetMsgId,
            msgSeq = if (removedSeq > 0L) removedSeq else (prev?.msgSeq ?: 0L),
            purgedMediaIds = mergedMedia.toList()
        )
    }

    private fun clearTransferStateLocked() {
        transferFrozen = false
        activeTransferOfferId = null
        activeTransferEpoch = 0L
        activeTransferCutSeq = 0L
        mutationJournalOverflowed = false
        journalNewRecords.clear()
        journalEditRecords.clear()
        journalReactionRecords.clear()
        journalPinRecords.clear()
        journalHardDeletes.clear()
        val oldDir = transferSnapshotDir
        transferSnapshotDir = null
        if (oldDir != null && oldDir.exists()) {
            try { oldDir.deleteRecursively() } catch (_: Exception) {}
        }
    }

    private fun rewriteSegmentFileAtomicLocked(segFile: File, records: List<ChatMessageRecord>): ChatSegmentIndexEntry {
        val accounts = linkedSetOf<String>()
        val peerIds = linkedSetOf<String>()
        var firstSeq = Long.MAX_VALUE
        var lastSegSeq = 0L
        var firstTs = Long.MAX_VALUE
        var lastTs = 0L

        val content = buildString(records.size * 180) {
            for (rec in records) {
                if (rec.senderAccountUsername.isNotBlank()) accounts.add(rec.senderAccountUsername)
                if (rec.senderPeerId.isNotBlank()) peerIds.add(rec.senderPeerId)
                if (rec.msgSeq < firstSeq) firstSeq = rec.msgSeq
                if (rec.msgSeq > lastSegSeq) lastSegSeq = rec.msgSeq
                if (rec.sentAtMs in 1 until firstTs) firstTs = rec.sentAtMs
                if (rec.sentAtMs > lastTs) lastTs = rec.sentAtMs
                append(gson.toJson(rec))
                append('\n')
            }
        }
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        try {
            atomicWriteBytes(segFile, bytes)
        } finally {
            bytes.fill(0)
        }
        return ChatSegmentIndexEntry(
            fileName = segFile.name,
            firstSeq = if (firstSeq == Long.MAX_VALUE) 0L else firstSeq,
            lastSeq = lastSegSeq,
            firstTimestampMs = if (firstTs == Long.MAX_VALUE) 0L else firstTs,
            lastTimestampMs = lastTs,
            senderAccountUsernames = accounts.toList(),
            senderPeerIds = peerIds.toList(),
            byteSize = segFile.length(),
            recordCount = records.size
        )
    }

    private fun rewriteIndexFileAtomicLocked() {
        val content = buildString(indexEntries.size * 160) {
            for (entry in indexEntries) {
                append(gson.toJson(entry))
                append('\n')
            }
        }
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        try {
            atomicWriteBytes(indexFile, bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private fun purgeSavedArchiveDirLocked(targetMsgId: String, removedMediaIds: Collection<String> = emptyList()) {
        val archiveDir = File(historyRootDir, safeArchiveId(roomArchiveId))
        for (rawMediaId in removedMediaIds) {
            val safeMediaId = ChatMediaStore.sanitizeMediaId(rawMediaId) ?: continue
            for (sub in listOf("media", "thumbs")) {
                val dir = File(archiveDir, sub)
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.nameWithoutExtension.equals(safeMediaId, ignoreCase = true) ||
                                f.name.startsWith("$safeMediaId.", ignoreCase = true))
                        ) {
                            f.delete()
                        }
                    }
                }
            }
        }
        val archiveSegDir = File(archiveDir, "segments")
        if (!archiveSegDir.exists() || !archiveSegDir.isDirectory) return
        val archiveIndex = File(archiveSegDir, "index.jsonl")
        val keptEntries = mutableListOf<ChatSegmentIndexEntry>()

        if (archiveIndex.exists()) {
            archiveIndex.forEachLine(StandardCharsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEachLine
                val entry = try { gson.fromJson(trimmed, ChatSegmentIndexEntry::class.java) } catch (_: Exception) { null } ?: return@forEachLine
                val segFile = File(archiveSegDir, File(entry.fileName).name)
                if (!segFile.exists()) return@forEachLine
                val recs = mutableListOf<ChatMessageRecord>()
                segFile.forEachLine(StandardCharsets.UTF_8) { recLine ->
                    val rt = recLine.trim()
                    if (rt.isEmpty()) return@forEachLine
                    try { gson.fromJson(rt, ChatMessageRecord::class.java)?.let { recs.add(it) } } catch (_: Exception) {}
                }
                var dirty = false
                val kept = ArrayList<ChatMessageRecord>(recs.size)
                for (rec in recs) {
                    when {
                        rec.msgId == targetMsgId || rec.targetMsgId == targetMsgId -> dirty = true
                        rec.replyToMsgId == targetMsgId -> {
                            dirty = true
                            kept.add(rec.copy(replyToMsgId = null, replyToDisplayName = null, replyToSnippet = null))
                        }
                        else -> kept.add(rec)
                    }
                }
                if (!dirty) {
                    keptEntries.add(entry)
                } else if (kept.isEmpty()) {
                    segFile.delete()
                } else {
                    keptEntries.add(rewriteSegmentFileAtomicLocked(segFile, kept))
                }
            }
            val idxBytes = buildString {
                keptEntries.forEach { append(gson.toJson(it)); append('\n') }
            }.toByteArray(StandardCharsets.UTF_8)
            try {
                atomicWriteBytes(archiveIndex, idxBytes)
            } finally {
                idxBytes.fill(0)
            }
        }
        val archiveMetaFile = File(archiveDir, "meta.json")
        if (archiveMetaFile.exists()) {
            try {
                val existing = gson.fromJson(archiveMetaFile.readText(StandardCharsets.UTF_8), ChatSavedRoomMeta::class.java)
                val updatedMeta = buildMetaLocked(keepMedia = existing?.keepMedia ?: false, rootForSize = archiveDir)
                archiveMetaFile.writeText(gson.toJson(updatedMeta), StandardCharsets.UTF_8)
            } catch (_: Exception) {}
        }
    }

    private fun atomicWriteBytes(target: File, bytes: ByteArray) {
        val tmpFile = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmpFile).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(tmpFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    data class HardDeleteResult(
        val msgId: String,
        val msgSeq: Long,
        val mediaId: String?,
        val pinnedMsgIds: List<String>,
        val mediaIds: List<String> = listOfNotNull(mediaId)
    )

    /**
     * Force-spills records for tests or manual pressure relief.
     */
    fun forceSpillBatch(count: Int): Int {
        synchronized(chatStateLock) {
            val n = minOf(count, hotRecords.size)
            if (n <= 0) return 0
            val batch = ArrayList<ChatMessageRecord>(n)
            repeat(n) {
                val r = hotRecords.removeFirst()
                hotEstimatedBytes = (hotEstimatedBytes - accountedRecordBytes(r)).coerceAtLeast(0L)
                batch.add(r)
            }
            writeSegmentLocked(batch)
            return batch.size
        }
    }

    private fun maybeSpillOldestLocked() {
        // Trigger spillover on real chat data hitting 70% cap OR genuine JVM heap pressure at 85% cap
        // (never false-triggering from JDK 21's ~15-25 MB baseline heap warmup).
        val runtimeUsed = runtimeUsedBytesProvider().coerceAtLeast(0L)
        val thresholdHit = (hotEstimatedBytes >= softSpillBytes) || (runtimeUsed >= hardBackpressureBytes)
        val countOverrideHit = spillTargetRecordCountOverride != null && hotRecords.size >= spillTargetRecordCountOverride
        if (!thresholdHit && !countOverrideHit) return
        if (hotRecords.isEmpty()) return

        // Spill oldest ~25% of hot records (at least 1, capped at 250 per flush) so spillover stays fast & non-blocking.
        val spillCount = (hotRecords.size / 4).coerceIn(1, minOf(250, hotRecords.size))
        val batch = ArrayList<ChatMessageRecord>(spillCount)
        repeat(spillCount) {
            val rec = hotRecords.removeFirst()
            hotEstimatedBytes = (hotEstimatedBytes - accountedRecordBytes(rec)).coerceAtLeast(0L)
            batch.add(rec)
        }
        writeSegmentLocked(batch)
    }

    private fun writeSegmentLocked(batch: List<ChatMessageRecord>) {
        if (batch.isEmpty()) return
        val firstSeq = batch.first().msgSeq
        val lastBatchSeq = batch.last().msgSeq
        val fileName = "msg_${firstSeq}_${lastBatchSeq}_${UUID.randomUUID().toString().take(6)}.jsonl"
        val segFile = File(segmentsDir, fileName)
        val tmpFile = File(segmentsDir, "$fileName.tmp")

        val accounts = linkedSetOf<String>()
        val peerIds = linkedSetOf<String>()
        var firstTs = Long.MAX_VALUE
        var lastTs = 0L

        val content = buildString(batch.size * 180) {
            for (rec in batch) {
                if (rec.senderAccountUsername.isNotBlank()) accounts.add(rec.senderAccountUsername)
                if (rec.senderPeerId.isNotBlank()) peerIds.add(rec.senderPeerId)
                if (rec.sentAtMs in 1 until firstTs) firstTs = rec.sentAtMs
                if (rec.sentAtMs > lastTs) lastTs = rec.sentAtMs
                append(gson.toJson(rec))
                append('\n')
            }
        }
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        try {
            atomicWriteBytes(segFile, bytes)
        } finally {
            bytes.fill(0)
        }

        val entry = ChatSegmentIndexEntry(
            fileName = fileName,
            firstSeq = firstSeq,
            lastSeq = lastBatchSeq,
            firstTimestampMs = if (firstTs == Long.MAX_VALUE) 0L else firstTs,
            lastTimestampMs = lastTs,
            senderAccountUsernames = accounts.toList(),
            senderPeerIds = peerIds.toList(),
            byteSize = segFile.length(),
            recordCount = batch.size
        )
        indexEntries.add(entry)
        spilledDiskBytes += entry.byteSize

        val idxLine = gson.toJson(entry) + "\n"
        RandomAccessFile(indexFile, "rw").use { raf ->
            raf.seek(raf.length())
            raf.write(idxLine.toByteArray(StandardCharsets.UTF_8))
        }
    }

    private fun readSegment(fileName: String): List<ChatMessageRecord> {
        // Strict basename guard prevents any path traversal if index.jsonl is corrupted.
        val safeName = File(fileName).name
        val segFile = File(segmentsDir, safeName)
        if (!segFile.exists() || !segFile.isFile) return emptyList()
        val out = mutableListOf<ChatMessageRecord>()
        try {
            segFile.forEachLine(StandardCharsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEachLine
                try {
                    gson.fromJson(trimmed, ChatMessageRecord::class.java)?.let { out.add(it) }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        return out
    }

    private fun applyOverlay(base: ChatMessageRecord, op: ChatMessageRecord): ChatMessageRecord {
        return when (op.recordType) {
            ChatProtocolConstants.RECORD_EDIT -> {
                if (base.deleted) return base
                if ((op.editRevision > 0 || base.editRevision > 0) && op.editRevision <= base.editRevision) {
                    return base
                }
                if (!op.e2eePayload.isNullOrBlank()) {
                    // Blind server relay: keep latest opaque Layer-2 edit payload for clients to decrypt.
                    base.copy(
                        text = "",
                        editedAtMs = op.editedAtMs ?: op.sentAtMs,
                        editRevision = maxOf(base.editRevision, op.editRevision),
                        targetMsgId = op.targetMsgId ?: base.msgId,
                        targetMsgSeq = base.msgSeq,
                        editSenderPeerId = op.editSenderPeerId?.takeIf { it.isNotBlank() } ?: op.senderPeerId,
                        e2eeVersion = op.e2eeVersion,
                        e2eeIv = op.e2eeIv,
                        e2eePayload = op.e2eePayload,
                        e2eeAad = op.e2eeAad
                    )
                } else {
                    base.copy(
                        text = op.text,
                        editedAtMs = op.editedAtMs ?: op.sentAtMs,
                        editRevision = maxOf(base.editRevision, op.editRevision)
                    )
                }
            }
            ChatProtocolConstants.RECORD_DELETE -> {
                base.copy(text = "", attachment = null, deleted = true, editedAtMs = op.editedAtMs ?: op.sentAtMs)
            }
            ChatProtocolConstants.RECORD_PIN -> {
                base.copy(pinned = op.pinned)
            }
            ChatProtocolConstants.RECORD_REACTION -> {
                val emoji = op.reactionEmoji ?: return base
                val actor = op.reactionPeerId ?: op.senderPeerId
                if (actor.isBlank()) return base
                val mutable = base.reactions.mapValues { it.value.toMutableList() }.toMutableMap()
                val list = mutable.getOrPut(emoji) { mutableListOf() }
                if (op.reactionAdded == true) {
                    if (!list.contains(actor)) list.add(actor)
                } else {
                    list.remove(actor)
                }
                if (list.isEmpty()) mutable.remove(emoji)
                base.copy(reactions = mutable.mapValues { it.value.toList() })
            }
            else -> base
        }
    }

    private fun buildMetaLocked(keepMedia: Boolean, rootForSize: File): ChatSavedRoomMeta {
        val bytes = try {
            rootForSize.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) {
            spilledDiskBytes
        }
        val m = savedKeyManifest
        return ChatSavedRoomMeta(
            roomArchiveId = roomArchiveId,
            roomTitle = roomTitle,
            createdAtMs = createdAtMs,
            lastSavedAtMs = System.currentTimeMillis(),
            lastSeq = lastSeq,
            totalMessages = totalMessageCount,
            keepMedia = keepMedia,
            segmentCount = indexEntries.size,
            diskBytes = bytes,
            keyMode = m?.keyMode,
            kdfSaltB64 = m?.kdfSaltB64,
            kdfIterations = m?.kdfIterations ?: 0,
            keyCheckNonceB64 = m?.keyCheckNonceB64,
            keyCheckCiphertextB64 = m?.keyCheckCiphertextB64,
            wrappedRoomKeyIvB64 = m?.wrappedRoomKeyIvB64,
            wrappedRoomKeyCtB64 = m?.wrappedRoomKeyCtB64
        )
    }

    private fun writeMetaLocked(keepMedia: Boolean) {
        try {
            metaFile.writeText(gson.toJson(buildMetaLocked(keepMedia, sessionRootDir)), StandardCharsets.UTF_8)
        } catch (_: Exception) {}
    }

    data class HistoryPageResult(
        val messages: List<ChatMessageRecord>,
        val hasMore: Boolean,
        val oldestSeq: Long,
        val lastSeq: Long
    )

    companion object {
        private val ARCHIVE_ID_REGEX = Regex("[^a-zA-Z0-9_-]")
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
        const val PAYLOAD_FLAG_RAW: Byte = 0x00
        const val PAYLOAD_FLAG_DEFLATE: Byte = 0x01
        const val COMPRESS_MIN_BYTES = 64
        const val MAX_DECOMPRESSED_PAYLOAD_BYTES = 32 * 1024

        fun bytesToHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }

        fun computeFileSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
            try {
                file.inputStream().use { fis ->
                    while (true) {
                        val read = fis.read(buf)
                        if (read == -1) break
                        digest.update(buf, 0, read)
                    }
                }
            } finally {
                buf.fill(0)
            }
            return bytesToHex(digest.digest())
        }

        fun computeBytesSha256Hex(bytes: ByteArray): String {
            return bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        }

        fun computeDeltaPayloadSha256(delta: TransferDeltaBundle): String {
            val canonicalJson = Gson().toJson(delta.copy(payloadSha256 = ""))
            return computeBytesSha256Hex(canonicalJson.toByteArray(StandardCharsets.UTF_8))
        }

        fun computeManifestSha256(manifest: TransferBundleManifest): String {
            val canonicalJson = Gson().toJson(manifest)
            return computeBytesSha256Hex(canonicalJson.toByteArray(StandardCharsets.UTF_8))
        }

        internal fun linkOrCopyFile(src: File, dst: File) {
            dst.parentFile?.mkdirs()
            if (dst.exists()) dst.delete()
            try {
                Files.createLink(dst.toPath(), src.toPath())
            } catch (_: Exception) {
                src.copyTo(dst, overwrite = true)
            }
        }

        private fun selectHighestEditRevisions(edits: List<ChatMessageRecord>): List<ChatMessageRecord> {
            val bestByTarget = LinkedHashMap<String, ChatMessageRecord>()
            for (edit in edits) {
                val targetId = edit.targetMsgId?.takeIf { it.isNotBlank() } ?: continue
                val prev = bestByTarget[targetId]
                if (prev == null ||
                    edit.editRevision > prev.editRevision ||
                    (edit.editRevision == prev.editRevision && edit.msgSeq > prev.msgSeq)
                ) {
                    bestByTarget[targetId] = edit
                }
            }
            return bestByTarget.values.sortedBy { it.msgSeq }
        }

        /**
         * Tight UTF-8 byte accounting of actual chat record data (avoids inflated UTF-16 estimates).
         */
        fun accountedRecordBytes(rec: ChatMessageRecord): Long {
            var bytes = 64L
            bytes += rec.msgId.length.toLong()
            bytes += rec.senderPeerId.length.toLong()
            bytes += rec.senderAccountUsername.length.toLong()
            if (rec.senderDisplayName.isNotEmpty()) bytes += rec.senderDisplayName.toByteArray(StandardCharsets.UTF_8).size
            if (rec.text.isNotEmpty()) bytes += rec.text.toByteArray(StandardCharsets.UTF_8).size
            if (!rec.e2eePayload.isNullOrEmpty()) bytes += rec.e2eePayload.length.toLong()
            if (!rec.e2eeIv.isNullOrEmpty()) bytes += rec.e2eeIv.length.toLong()
            if (!rec.e2eeAad.isNullOrEmpty()) bytes += rec.e2eeAad.length.toLong()
            if (!rec.replyToSnippet.isNullOrEmpty()) bytes += rec.replyToSnippet.toByteArray(StandardCharsets.UTF_8).size
            for (a in rec.allAttachments) {
                bytes += 24L + a.mediaId.length + a.fileName.length + a.mimeType.length
            }
            return bytes
        }

        /**
         * Pure JDK 21 raw DEFLATE compression applied client-side BEFORE Layer-2 AES-256-GCM
         * encryption (since ciphertext itself is high-entropy and incompressible).
         * Keeps whichever of `[0x00] + raw` or `[0x01] + deflated` is strictly smaller.
         */
        fun compressPayload(plainUtf8: ByteArray): ByteArray {
            if (plainUtf8.size < COMPRESS_MIN_BYTES) {
                return ByteArray(1 + plainUtf8.size).also { out ->
                    out[0] = PAYLOAD_FLAG_RAW
                    System.arraycopy(plainUtf8, 0, out, 1, plainUtf8.size)
                }
            }
            val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
            val baos = java.io.ByteArrayOutputStream(plainUtf8.size)
            val buf = ByteArray(1024)
            return try {
                deflater.setInput(plainUtf8)
                deflater.finish()
                while (!deflater.finished()) {
                    val count = deflater.deflate(buf)
                    if (count <= 0) break
                    baos.write(buf, 0, count)
                }
                val compressed = baos.toByteArray()
                if (compressed.size < plainUtf8.size) {
                    ByteArray(1 + compressed.size).also { out ->
                        out[0] = PAYLOAD_FLAG_DEFLATE
                        System.arraycopy(compressed, 0, out, 1, compressed.size)
                    }
                } else {
                    ByteArray(1 + plainUtf8.size).also { out ->
                        out[0] = PAYLOAD_FLAG_RAW
                        System.arraycopy(plainUtf8, 0, out, 1, plainUtf8.size)
                    }
                }
            } finally {
                deflater.end()
                buf.fill(0)
            }
        }

        /**
         * Bounded decompression preventing zip bombs with a strict [maxBytes] cap.
         * Accepts legacy uncompressed JSON beginning with `'{'` (`0x7B`) seamlessly.
         */
        fun decompressPayload(framed: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_PAYLOAD_BYTES): ByteArray {
            if (framed.isEmpty()) return ByteArray(0)
            val flag = framed[0]
            if (flag == '{'.code.toByte()) {
                if (framed.size > maxBytes) throw java.io.IOException("Payload exceeds max size: ${framed.size}")
                return framed.copyOf()
            }
            return when (flag) {
                PAYLOAD_FLAG_RAW -> {
                    val len = framed.size - 1
                    if (len > maxBytes) throw java.io.IOException("Payload exceeds max size: $len")
                    framed.copyOfRange(1, framed.size)
                }
                PAYLOAD_FLAG_DEFLATE -> {
                    val inflater = Inflater(true)
                    val out = java.io.ByteArrayOutputStream(minOf(maxBytes, framed.size * 3))
                    val buf = ByteArray(1024)
                    var total = 0
                    try {
                        inflater.setInput(framed, 1, framed.size - 1)
                        while (!inflater.finished()) {
                            val count = inflater.inflate(buf)
                            if (count == 0) {
                                if (inflater.needsInput() || inflater.needsDictionary()) break
                                continue
                            }
                            total += count
                            if (total > maxBytes) {
                                throw java.io.IOException("Decompressed chat payload exceeded $maxBytes-byte safety cap")
                            }
                            out.write(buf, 0, count)
                        }
                        out.toByteArray()
                    } finally {
                        inflater.end()
                        buf.fill(0)
                    }
                }
                else -> throw java.io.IOException("Unknown payload compression flag: $flag")
            }
        }

        fun safeArchiveId(raw: String): String {
            return raw.trim().replace(ARCHIVE_ID_REGEX, "_").take(64).ifEmpty {
                "room_${System.currentTimeMillis()}"
            }
        }

        fun generateArchiveId(): String = "room_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"

        fun copySavedArchiveIntoSession(historyRootDir: File, roomArchiveId: String, sessionRootDir: File): Boolean {
            val sourceDir = File(historyRootDir, safeArchiveId(roomArchiveId))
            if (!sourceDir.exists() || !sourceDir.isDirectory) return false
            val srcSeg = File(sourceDir, "segments")
            val dstSeg = File(sessionRootDir, "segments").apply { mkdirs() }
            if (srcSeg.exists()) {
                srcSeg.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".jsonl")) {
                        f.copyTo(File(dstSeg, f.name), overwrite = true)
                    }
                }
            }
            val srcMeta = File(sourceDir, "meta.json")
            if (srcMeta.exists()) {
                srcMeta.copyTo(File(sessionRootDir, "meta.json"), overwrite = true)
            }
            val srcMedia = File(sourceDir, "media")
            if (srcMedia.exists()) {
                val dstMedia = File(sessionRootDir, "media").apply { mkdirs() }
                srcMedia.listFiles()?.forEach { f ->
                    if (f.isFile) {
                        f.copyTo(File(dstMedia, f.name), overwrite = true)
                    }
                }
            }
            val srcThumbs = File(sourceDir, "thumbs")
            if (srcThumbs.exists()) {
                val dstThumbs = File(sessionRootDir, "thumbs").apply { mkdirs() }
                srcThumbs.listFiles()?.forEach { f ->
                    if (f.isFile) {
                        f.copyTo(File(dstThumbs, f.name), overwrite = true)
                    }
                }
            }
            return true
        }

        fun listSavedArchives(historyRootDir: File): List<ChatSavedRoomMeta> {
            if (!historyRootDir.exists()) return emptyList()
            val gson = Gson()
            return historyRootDir.listFiles()
                ?.filter { it.isDirectory }
                ?.mapNotNull { dir ->
                    val metaFile = File(dir, "meta.json")
                    if (!metaFile.exists()) return@mapNotNull null
                    try {
                        gson.fromJson(metaFile.readText(StandardCharsets.UTF_8), ChatSavedRoomMeta::class.java)
                    } catch (_: Exception) {
                        null
                    }
                }
                ?.sortedByDescending { it.lastSavedAtMs }
                .orEmpty()
        }

        fun deleteSavedArchive(historyRootDir: File, roomArchiveId: String): Boolean {
            val dir = File(historyRootDir, safeArchiveId(roomArchiveId))
            if (!dir.exists()) return false
            return dir.deleteRecursively()
        }

        fun readArchiveMeta(historyRootDir: File, roomArchiveId: String): ChatSavedRoomMeta? {
            val metaFile = File(File(historyRootDir, safeArchiveId(roomArchiveId)), "meta.json")
            if (!metaFile.exists() || !metaFile.isFile) return null
            return try {
                Gson().fromJson(metaFile.readText(StandardCharsets.UTF_8), ChatSavedRoomMeta::class.java)
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Atomically stamps ONLY non-secret archive unlock manifest fields into
         * `chat-history/<roomArchiveId>/meta.json` (never keys, passphrases, tokens, or PINs).
         */
        fun stampArchiveKeyManifest(
            historyRootDir: File,
            roomArchiveId: String,
            roomTitle: String,
            manifest: WatchPartyChatCrypto.ArchiveKeyManifest
        ) {
            val safeId = safeArchiveId(roomArchiveId)
            val dir = File(historyRootDir, safeId).apply { mkdirs() }
            val metaFile = File(dir, "meta.json")
            val gson = Gson()
            val existing = readArchiveMeta(historyRootDir, safeId)
            val updated = (existing ?: ChatSavedRoomMeta(roomArchiveId = safeId, roomTitle = roomTitle, createdAtMs = System.currentTimeMillis()))
                .copy(
                    keyMode = manifest.keyMode,
                    kdfSaltB64 = manifest.kdfSaltB64,
                    kdfIterations = manifest.kdfIterations,
                    keyCheckNonceB64 = manifest.keyCheckNonceB64,
                    keyCheckCiphertextB64 = manifest.keyCheckCiphertextB64,
                    wrappedRoomKeyIvB64 = manifest.wrappedRoomKeyIvB64,
                    wrappedRoomKeyCtB64 = manifest.wrappedRoomKeyCtB64
                )
            val bytes = gson.toJson(updated).toByteArray(StandardCharsets.UTF_8)
            val tmpFile = File(dir, "meta.json.tmp")
            try {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    fos.fd.sync()
                }
                try {
                    Files.move(tmpFile.toPath(), metaFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmpFile.toPath(), metaFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                bytes.fill(0)
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }
}
