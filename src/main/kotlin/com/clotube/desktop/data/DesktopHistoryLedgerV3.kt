package com.clotube.desktop.data

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class HistoryRecordFieldVersionV3(
    val ts: Long = 0L,
    val dev: String = ""
) : Comparable<HistoryRecordFieldVersionV3> {
    override fun compareTo(other: HistoryRecordFieldVersionV3): Int {
        val aTs = DesktopHistoryLedgerV3.normalizeEpochMs(ts)
        val bTs = DesktopHistoryLedgerV3.normalizeEpochMs(other.ts)
        if (aTs != bTs) return aTs.compareTo(bTs)
        return dev.compareTo(other.dev)
    }

    fun normalized(): HistoryRecordFieldVersionV3 {
        return HistoryRecordFieldVersionV3(DesktopHistoryLedgerV3.normalizeEpochMs(ts), dev)
    }
}

/**
 * Shared cross-platform V3 per-item watch history record (`lww_v3`).
 * Wire-compatible between Clotube Desktop and Clotube Android inside `clotube_history_v3.json.gz`.
 */
data class HistoryRecordV3(
    val p: Long = 0L,
    val d: Long = 0L,
    val w: Boolean = false,
    val ts: Long = 0L,
    val del: Boolean = false,
    val sid: String? = null,
    val sn: Int = 0,
    val en: Int = 0,
    val t: String = "",
    val st: String = "",
    val thumb: String = "",
    val pc: Int = 0,
    val dev: String = "",
    val dt: Long = 0L,
    val fv: Map<String, HistoryRecordFieldVersionV3> = emptyMap()
) {
    val progressFraction: Float
        get() = if (d > 0L) (p.toFloat() / d.toFloat()).coerceIn(0f, 1f) else 0f

    val isSeries: Boolean
        get() = !sid.isNullOrBlank() || sn > 0 || en > 0

    val isWatchedEffective: Boolean
        get() = !del && (w || progressFraction >= 0.90f)

    val isInProgress: Boolean
        get() = !del && !isWatchedEffective && p >= 2000L && progressFraction < 0.90f

    val isContinueWatchingEligible: Boolean
        get() = !del && !isWatchedEffective && p >= 3000L && progressFraction in 0.01f..0.90f

    fun effectiveDelTs(): Long {
        val normDt = DesktopHistoryLedgerV3.normalizeEpochMs(dt)
        return if (del) maxOf(normDt, DesktopHistoryLedgerV3.normalizeEpochMs(ts)) else normDt
    }

    fun fieldVersion(field: String): HistoryRecordFieldVersionV3 {
        return fv[field]?.normalized()
            ?: HistoryRecordFieldVersionV3(DesktopHistoryLedgerV3.normalizeEpochMs(ts), dev)
    }

    private fun presentFieldVersions(): Map<String, HistoryRecordFieldVersionV3> {
        if (del) return emptyMap()
        val result = LinkedHashMap<String, HistoryRecordFieldVersionV3>()
        if (d > 0L) result["d"] = fieldVersion("d")
        if (!sid.isNullOrBlank()) result["sid"] = fieldVersion("sid")
        if (sn > 0) result["sn"] = fieldVersion("sn")
        if (en > 0) result["en"] = fieldVersion("en")
        if (t.isNotBlank()) result["t"] = fieldVersion("t")
        if (st.isNotBlank()) result["st"] = fieldVersion("st")
        if (thumb.isNotBlank()) result["thumb"] = fieldVersion("thumb")
        if (pc > 0) result["pc"] = fieldVersion("pc")
        return result
    }

    fun toJsonObject(): JsonObject = JsonObject().apply {
        val normTs = DesktopHistoryLedgerV3.normalizeEpochMs(ts)
        val normDt = DesktopHistoryLedgerV3.normalizeEpochMs(dt)
        if (p > 0L) addProperty("p", p)
        if (d > 0L) addProperty("d", d)
        if (w) addProperty("w", true)
        addProperty("ts", normTs)
        if (del) addProperty("del", true)
        if (!sid.isNullOrBlank()) addProperty("sid", sid)
        if (sn > 0) addProperty("sn", sn)
        if (en > 0) addProperty("en", en)
        if (t.isNotBlank()) addProperty("t", t)
        if (st.isNotBlank()) addProperty("st", st)
        if (thumb.isNotBlank()) addProperty("thumb", thumb)
        if (pc > 0) addProperty("pc", pc)
        if (dev.isNotBlank()) addProperty("dev", dev)
        if (!del && normDt > 0L) addProperty("dt", normDt)
        if (!del && fv.isNotEmpty()) {
            val winnerVer = HistoryRecordFieldVersionV3(normTs, dev)
            val fvObj = JsonObject()
            fv.entries.sortedBy { it.key }.forEach { (key, rawVer) ->
                val normVer = rawVer.normalized()
                if (normVer != winnerVer) {
                    fvObj.add(key, JsonArray().apply {
                        add(normVer.ts)
                        add(normVer.dev)
                    })
                }
            }
            if (fvObj.size() > 0) {
                add("fv", fvObj)
            }
        }
    }

    fun semanticallyEquals(other: HistoryRecordV3): Boolean {
        return p == other.p &&
            d == other.d &&
            w == other.w &&
            DesktopHistoryLedgerV3.normalizeEpochMs(ts) == DesktopHistoryLedgerV3.normalizeEpochMs(other.ts) &&
            del == other.del &&
            sid.orEmpty() == other.sid.orEmpty() &&
            sn == other.sn &&
            en == other.en &&
            t == other.t &&
            st == other.st &&
            thumb == other.thumb &&
            pc == other.pc &&
            effectiveDelTs() == other.effectiveDelTs() &&
            presentFieldVersions() == other.presentFieldVersions()
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): HistoryRecordV3 {
            val pos = (optLong(obj, "p") ?: optLong(obj, "positionMs") ?: 0L).coerceAtLeast(0L)
            val dur = (optLong(obj, "d") ?: optLong(obj, "durationMs") ?: 0L).coerceAtLeast(0L)
            val watched = optBoolean(obj, "w") ?: optBoolean(obj, "isWatched") ?: false
            val ts = DesktopHistoryLedgerV3.normalizeEpochMs(
                optLong(obj, "ts") ?: optLong(obj, "timestamp") ?: optLong(obj, "timestampMs") ?: 0L
            )
            val deleted = optBoolean(obj, "del") ?: optBoolean(obj, "isDeleted") ?: false
            val seriesId = (optString(obj, "sid") ?: optString(obj, "seriesId"))?.trim()?.ifBlank { null }
            val sNum = (optInt(obj, "sn") ?: optInt(obj, "s") ?: optInt(obj, "seasonNumber") ?: 0).coerceAtLeast(0)
            val eNum = (optInt(obj, "en") ?: optInt(obj, "e") ?: optInt(obj, "episodeNumber") ?: 0).coerceAtLeast(0)
            val title = (optString(obj, "t") ?: optString(obj, "title")).orEmpty()
            val seriesTitle = (optString(obj, "st") ?: optString(obj, "seriesTitle")).orEmpty()
            val thumb = (optString(obj, "thumb") ?: optString(obj, "thumbnailUrl")).orEmpty()
            val playCount = (optInt(obj, "pc") ?: optInt(obj, "playCount") ?: 0).coerceAtLeast(0)
            val deviceId = (optString(obj, "dev") ?: optString(obj, "deviceId")).orEmpty()
            val delTs = DesktopHistoryLedgerV3.normalizeEpochMs(optLong(obj, "dt") ?: 0L).coerceAtLeast(0L)
            val fieldVersions = optFieldVersions(obj, "fv")

            return HistoryRecordV3(
                p = pos,
                d = dur,
                w = watched,
                ts = ts,
                del = deleted,
                sid = seriesId,
                sn = sNum,
                en = eNum,
                t = title,
                st = seriesTitle,
                thumb = thumb,
                pc = playCount,
                dev = deviceId,
                dt = if (deleted) 0L else delTs,
                fv = if (deleted) emptyMap() else fieldVersions
            )
        }

        private fun optFieldVersions(obj: JsonObject, key: String): Map<String, HistoryRecordFieldVersionV3> {
            val fvObj = obj.get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
            val parsed = LinkedHashMap<String, HistoryRecordFieldVersionV3>()
            fvObj.entrySet().forEach { (field, el) ->
                if (field.isBlank() || el == null || el.isJsonNull) return@forEach
                val ver = when {
                    el.isJsonArray -> {
                        val arr = el.asJsonArray
                        val vTs = if (arr.size() >= 1 && arr[0].isJsonPrimitive) {
                            runCatching { arr[0].asLong }.getOrNull() ?: 0L
                        } else 0L
                        val vDev = if (arr.size() >= 2 && arr[1].isJsonPrimitive) {
                            runCatching { arr[1].asString }.getOrNull().orEmpty()
                        } else ""
                        HistoryRecordFieldVersionV3(DesktopHistoryLedgerV3.normalizeEpochMs(vTs), vDev)
                    }
                    el.isJsonObject -> {
                        val vObj = el.asJsonObject
                        val vTs = DesktopHistoryLedgerV3.normalizeEpochMs(optLong(vObj, "ts") ?: 0L)
                        val vDev = optString(vObj, "dev").orEmpty()
                        HistoryRecordFieldVersionV3(vTs, vDev)
                    }
                    else -> null
                }
                if (ver != null && ver.ts > 0L) {
                    parsed[field] = ver
                }
            }
            return parsed
        }

        private fun optString(obj: JsonObject, key: String): String? {
            val el: JsonElement = obj.get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asString }.getOrNull()
        }

        private fun optLong(obj: JsonObject, key: String): Long? {
            val el: JsonElement = obj.get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asLong }.getOrNull()
        }

        private fun optInt(obj: JsonObject, key: String): Int? {
            val el: JsonElement = obj.get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asInt }.getOrNull()
        }

        private fun optBoolean(obj: JsonObject, key: String): Boolean? {
            val el: JsonElement = obj.get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asBoolean }.getOrNull()
        }
    }
}

data class HistoryLedgerPayloadV3(
    val v: Int = DesktopHistoryLedgerV3.SCHEMA_VERSION,
    val schema: String = DesktopHistoryLedgerV3.SCHEMA_NAME,
    val updatedAt: Long = 0L,
    val clearedAt: Long = 0L,
    val items: Map<String, HistoryRecordV3> = emptyMap()
) {
    fun effectiveUpdatedAt(): Long {
        val maxItemTs = items.values.maxOfOrNull { DesktopHistoryLedgerV3.normalizeEpochMs(it.ts) } ?: 0L
        return maxOf(
            DesktopHistoryLedgerV3.normalizeEpochMs(clearedAt),
            DesktopHistoryLedgerV3.normalizeEpochMs(updatedAt),
            maxItemTs
        )
    }

    fun toJsonObject(): JsonObject = JsonObject().apply {
        addProperty("v", DesktopHistoryLedgerV3.SCHEMA_VERSION)
        addProperty("schema", DesktopHistoryLedgerV3.SCHEMA_NAME)
        addProperty("updatedAt", effectiveUpdatedAt())
        if (clearedAt > 0L) {
            addProperty("clearedAt", DesktopHistoryLedgerV3.normalizeEpochMs(clearedAt))
        }
        val itemsObj = JsonObject()
        items.entries.sortedBy { it.key }.forEach { (id, record) ->
            if (id.isNotBlank()) {
                itemsObj.add(id, record.toJsonObject())
            }
        }
        add("items", itemsObj)
    }

    fun toJsonString(): String = DesktopHistoryLedgerV3.toCompactJson(this)

    fun differsFrom(other: HistoryLedgerPayloadV3?): Boolean {
        if (other == null) return true
        if (DesktopHistoryLedgerV3.normalizeEpochMs(clearedAt) != DesktopHistoryLedgerV3.normalizeEpochMs(other.clearedAt)) {
            return true
        }
        if (items.size != other.items.size) return true
        for ((id, rec) in items) {
            val otherRec = other.items[id] ?: return true
            if (!rec.semanticallyEquals(otherRec)) return true
        }
        return false
    }
}

data class LocalHistoryLedgerEnvelopeV3(
    val deviceId: String,
    val dirty: Boolean,
    val ledger: HistoryLedgerPayloadV3
)

object DesktopHistoryLedgerV3 {
    const val SCHEMA_VERSION = 3
    const val SCHEMA_NAME = "lww_v3"
    const val CLOUD_FILE_NAME = "clotube_history_v3.json.gz"
    const val LOCAL_FILE_NAME = "history_v3_ledger.json"

    private val gson = GsonBuilder().disableHtmlEscaping().create()

    fun normalizeEpochMs(raw: Long): Long {
        if (raw <= 0L) return 0L
        return if (raw in 1L until 10_000_000_000L) raw * 1000L else raw
    }

    fun generateDeviceId(prefix: String = "d"): String {
        return "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
    }

    fun toCompactJson(payload: HistoryLedgerPayloadV3): String {
        return gson.toJson(payload.toJsonObject())
    }

    fun fromJsonString(json: String): HistoryLedgerPayloadV3 {
        if (json.isBlank()) return HistoryLedgerPayloadV3()
        val root = JsonParser.parseString(json).asJsonObject
        val v = runCatching { root.get("v")?.asInt }.getOrNull() ?: SCHEMA_VERSION
        val schema = runCatching { root.get("schema")?.asString }.getOrNull() ?: SCHEMA_NAME
        val clearedAt = normalizeEpochMs(runCatching { root.get("clearedAt")?.asLong }.getOrNull() ?: 0L)
        val rootUpdatedAt = normalizeEpochMs(runCatching { root.get("updatedAt")?.asLong }.getOrNull() ?: 0L)

        val itemsMap = LinkedHashMap<String, HistoryRecordV3>()
        val itemsObj = root.get("items")?.takeIf { it.isJsonObject }?.asJsonObject
        itemsObj?.entrySet()?.forEach { (id, el) ->
            val trimmedId = id.trim()
            if (trimmedId.isNotBlank() && el != null && el.isJsonObject) {
                val rec = HistoryRecordV3.fromJsonObject(el.asJsonObject)
                if (clearedAt <= 0L || rec.ts > clearedAt) {
                    itemsMap[trimmedId] = rec
                }
            }
        }
        val maxItemTs = itemsMap.values.maxOfOrNull { it.ts } ?: 0L
        return HistoryLedgerPayloadV3(
            v = v,
            schema = schema,
            updatedAt = maxOf(clearedAt, maxItemTs, if (itemsMap.isEmpty()) rootUpdatedAt else 0L),
            clearedAt = clearedAt,
            items = itemsMap
        )
    }

    fun encodeGzip(payload: HistoryLedgerPayloadV3): ByteArray {
        val raw = toCompactJson(payload).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            gz.write(raw)
        }
        return out.toByteArray()
    }

    fun isGzip(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()
    }

    fun decodeAuto(bytes: ByteArray): HistoryLedgerPayloadV3 {
        if (bytes.isEmpty()) return HistoryLedgerPayloadV3()
        val json = if (isGzip(bytes)) {
            GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            bytes.toString(Charsets.UTF_8)
        }
        return fromJsonString(json)
    }

    /**
     * Commutative, associative, idempotent CRDT LWW-register merge for two V3 ledgers.
     * - Advances `clearedAt` watermark and drops superseded entries (`ts <= clearedAt`).
     * - Tie-breaks exact timestamp collisions by `(del = true > false, dev lex order)`.
     * - Merges each metadata field (`d`, `sid`, `sn`, `en`, `t`, `st`, `thumb`, `pc`) as an
     *   independent LWW register retaining its own `(ts, dev)` provenance in `fv`, gated by
     *   `dt` (the highest tombstone timestamp observed), so merge order never changes watched state.
     */
    fun mergeRecords(a: HistoryRecordV3, b: HistoryRecordV3): HistoryRecordV3 {
        val aRec = a.copy(
            ts = normalizeEpochMs(a.ts),
            dt = normalizeEpochMs(a.dt)
        )
        val bRec = b.copy(
            ts = normalizeEpochMs(b.ts),
            dt = normalizeEpochMs(b.dt)
        )
        val winner: HistoryRecordV3
        when {
            aRec.ts > bRec.ts -> winner = aRec
            bRec.ts > aRec.ts -> winner = bRec
            aRec.del != bRec.del -> winner = if (aRec.del) aRec else bRec
            else -> winner = if (aRec.dev >= bRec.dev) aRec else bRec
        }

        val mergedDelTs = maxOf(aRec.effectiveDelTs(), bRec.effectiveDelTs())
        if (winner.del) {
            return winner.copy(
                dt = if (mergedDelTs > winner.ts) mergedDelTs else 0L,
                fv = emptyMap()
            )
        }

        val winnerVer = HistoryRecordFieldVersionV3(winner.ts, winner.dev)
        val mergedFv = LinkedHashMap<String, HistoryRecordFieldVersionV3>()

        fun <T> mergeField(
            key: String,
            aVal: T,
            aPresent: Boolean,
            bVal: T,
            bPresent: Boolean,
            defaultVal: T,
            tieBreak: (T, T) -> Int
        ): T {
            val aVer = aRec.fieldVersion(key)
            val bVer = bRec.fieldVersion(key)
            val aValid = !aRec.del && aPresent && aVer.ts > mergedDelTs
            val bValid = !bRec.del && bPresent && bVer.ts > mergedDelTs
            val chosenVal: T
            val chosenVer: HistoryRecordFieldVersionV3
            when {
                aValid && !bValid -> {
                    chosenVal = aVal
                    chosenVer = aVer
                }
                !aValid && bValid -> {
                    chosenVal = bVal
                    chosenVer = bVer
                }
                aValid && bValid -> {
                    val verCmp = aVer.compareTo(bVer)
                    if (verCmp > 0 || (verCmp == 0 && tieBreak(aVal, bVal) >= 0)) {
                        chosenVal = aVal
                        chosenVer = aVer
                    } else {
                        chosenVal = bVal
                        chosenVer = bVer
                    }
                }
                else -> return defaultVal
            }
            if (chosenVer != winnerVer) {
                mergedFv[key] = chosenVer
            }
            return chosenVal
        }

        val aSid = aRec.sid?.takeIf { it.isNotBlank() }
        val bSid = bRec.sid?.takeIf { it.isNotBlank() }

        return winner.copy(
            d = mergeField("d", aRec.d, aRec.d > 0L, bRec.d, bRec.d > 0L, 0L, Long::compareTo),
            sid = mergeField("sid", aSid, aSid != null, bSid, bSid != null, null) { x, y ->
                x.orEmpty().compareTo(y.orEmpty())
            },
            sn = mergeField("sn", aRec.sn, aRec.sn > 0, bRec.sn, bRec.sn > 0, 0, Int::compareTo),
            en = mergeField("en", aRec.en, aRec.en > 0, bRec.en, bRec.en > 0, 0, Int::compareTo),
            t = mergeField("t", aRec.t, aRec.t.isNotBlank(), bRec.t, bRec.t.isNotBlank(), "", String::compareTo),
            st = mergeField("st", aRec.st, aRec.st.isNotBlank(), bRec.st, bRec.st.isNotBlank(), "", String::compareTo),
            thumb = mergeField(
                "thumb",
                aRec.thumb,
                aRec.thumb.isNotBlank(),
                bRec.thumb,
                bRec.thumb.isNotBlank(),
                "",
                String::compareTo
            ),
            pc = mergeField("pc", aRec.pc, aRec.pc > 0, bRec.pc, bRec.pc > 0, 0, Int::compareTo),
            dt = mergedDelTs,
            fv = mergedFv
        )
    }

    fun mergeLedgers(local: HistoryLedgerPayloadV3, remote: HistoryLedgerPayloadV3): HistoryLedgerPayloadV3 {
        val mergedClearedAt = maxOf(normalizeEpochMs(local.clearedAt), normalizeEpochMs(remote.clearedAt))
        val mergedItems = LinkedHashMap<String, HistoryRecordV3>()
        val allIds = LinkedHashSet<String>()
        allIds.addAll(local.items.keys)
        allIds.addAll(remote.items.keys)

        for (id in allIds) {
            if (id.isBlank()) continue
            val l = local.items[id]
            val r = remote.items[id]
            val resolved = when {
                l != null && r != null -> mergeRecords(l, r)
                l != null -> l.copy(ts = normalizeEpochMs(l.ts))
                r != null -> r.copy(ts = normalizeEpochMs(r.ts))
                else -> continue
            }
            if (mergedClearedAt > 0L && resolved.ts <= mergedClearedAt) {
                continue
            }
            mergedItems[id] = resolved
        }

        val maxItemTs = mergedItems.values.maxOfOrNull { it.ts } ?: 0L
        return HistoryLedgerPayloadV3(
            v = SCHEMA_VERSION,
            schema = SCHEMA_NAME,
            updatedAt = maxOf(mergedClearedAt, maxItemTs),
            clearedAt = mergedClearedAt,
            items = mergedItems
        )
    }

    /**
     * Lossless one-time converter from legacy V2 active + archive payloads into a V3 ledger.
     */
    fun fromV2Sources(
        activeEntries: Map<String, DesktopTypedEntry>,
        archiveIds: Set<String>,
        archiveItems: Map<String, DesktopArchivedHistoryEntry>,
        fallbackDeviceId: String = "",
        clearedAt: Long = 0L
    ): HistoryLedgerPayloadV3 {
        val collected = LinkedHashMap<String, HistoryRecordV3>()
        val normClearedAt = normalizeEpochMs(clearedAt)

        fun putMerged(id: String, record: HistoryRecordV3) {
            if (id.isBlank()) return
            if (normClearedAt > 0L && record.ts > 0L && record.ts <= normClearedAt) return
            val existing = collected[id]
            collected[id] = if (existing == null) record else mergeRecords(existing, record)
        }

        // 1. Archive metadata items
        for ((id, arch) in archiveItems) {
            val ts = normalizeEpochMs(arch.timestamp)
            val isWatched = arch.isWatched || id in archiveIds
            putMerged(
                id,
                HistoryRecordV3(
                    p = arch.positionMs.coerceAtLeast(0L),
                    d = arch.durationMs.coerceAtLeast(0L),
                    w = isWatched,
                    ts = if (ts > 0L) ts else 1L,
                    del = false,
                    sid = arch.seriesId?.trim()?.ifBlank { null },
                    sn = arch.seasonNumber.coerceAtLeast(0),
                    en = arch.episodeNumber.coerceAtLeast(0),
                    t = arch.title,
                    pc = if (isWatched) 1 else 0,
                    dev = fallbackDeviceId
                )
            )
        }

        // 2. Archive watchedIds that lacked metadata entries
        for (id in archiveIds) {
            val trimmed = id.trim()
            if (trimmed.isBlank() || collected.containsKey(trimmed)) continue
            putMerged(
                trimmed,
                HistoryRecordV3(
                    w = true,
                    ts = 1L,
                    del = false,
                    pc = 1,
                    dev = fallbackDeviceId
                )
            )
        }

        // 3. Active typed entries (including resume metadata)
        val itemSuffixes = listOf(
            "_title", "_pos", "_dur", "_fraction", "_timestamp",
            "_is_watched", "_is_series", "_series_id", "_season_num", "_episode_num"
        )
        val activeIds = LinkedHashSet<String>()
        for (key in activeEntries.keys) {
            if (key.startsWith("series_resume_") || key.startsWith("global_")) continue
            val suffix = itemSuffixes.firstOrNull { key.endsWith(it) } ?: continue
            val id = key.removeSuffix(suffix)
            if (id.isNotBlank()) activeIds.add(id)
        }

        for (id in activeIds) {
            val title = (activeEntries["${id}_title"]?.value as? String).orEmpty()
            val pos = ((activeEntries["${id}_pos"]?.value as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            val dur = ((activeEntries["${id}_dur"]?.value as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            val frac = (activeEntries["${id}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val ts = normalizeEpochMs((activeEntries["${id}_timestamp"]?.value as? Number)?.toLong() ?: 0L)
            val explicitWatched = activeEntries["${id}_is_watched"]?.value as? Boolean
            val isWatched = explicitWatched ?: (frac >= 0.90f)
            val seriesId = (activeEntries["${id}_series_id"]?.value as? String)?.trim()?.ifBlank { null }
            val sNum = ((activeEntries["${id}_season_num"]?.value as? Number)?.toInt() ?: 0).coerceAtLeast(0)
            val eNum = ((activeEntries["${id}_episode_num"]?.value as? Number)?.toInt() ?: 0).coerceAtLeast(0)

            if (ts <= 0L && pos <= 0L && dur <= 0L && !isWatched) continue
            putMerged(
                id,
                HistoryRecordV3(
                    p = pos,
                    d = dur,
                    w = isWatched,
                    ts = if (ts > 0L) ts else 1L,
                    del = false,
                    sid = seriesId,
                    sn = sNum,
                    en = eNum,
                    t = title,
                    pc = if (isWatched) 1 else 0,
                    dev = fallbackDeviceId
                )
            )
        }

        val maxItemTs = collected.values.maxOfOrNull { it.ts } ?: 0L
        return HistoryLedgerPayloadV3(
            v = SCHEMA_VERSION,
            schema = SCHEMA_NAME,
            updatedAt = maxOf(normClearedAt, maxItemTs),
            clearedAt = normClearedAt,
            items = collected
        )
    }

    /**
     * Derives the active resume episode for [seriesId] straight from the per-item V3 table,
     * eliminating stale `series_resume_*` pointer drift.
     */
    fun resolveSeriesResume(
        items: Map<String, HistoryRecordV3>,
        seriesId: String
    ): Pair<String, HistoryRecordV3>? {
        if (seriesId.isBlank()) return null
        val inProgress = items.entries
            .filter { (_, rec) ->
                rec.sid == seriesId && rec.isInProgress
            }
            .maxByOrNull { (_, rec) -> normalizeEpochMs(rec.ts) }
        if (inProgress != null) return inProgress.key to inProgress.value

        val queuedNext = items.entries
            .filter { (_, rec) ->
                rec.sid == seriesId && !rec.del && !rec.isWatchedEffective && rec.p == 0L && rec.ts > 0L
            }
            .maxByOrNull { (_, rec) -> normalizeEpochMs(rec.ts) }
        return queuedNext?.let { it.key to it.value }
    }
}

object DesktopHistoryLedgerDiskStore {
    private val fileLock = Any()
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    fun getLedgerFile(email: String): File {
        return File(DesktopProfileManager.getProfileDir(email), DesktopHistoryLedgerV3.LOCAL_FILE_NAME)
    }

    fun load(email: String): LocalHistoryLedgerEnvelopeV3? {
        if (email.isBlank()) return null
        return synchronized(fileLock) {
            try {
                val file = getLedgerFile(email)
                if (!file.exists() || file.length() <= 0L) return@synchronized null
                val raw = file.readText(Charsets.UTF_8)
                val root = JsonParser.parseString(raw).asJsonObject
                val deviceId = runCatching { root.get("deviceId")?.asString }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: DesktopHistoryLedgerV3.generateDeviceId("d")
                val dirty = runCatching { root.get("dirty")?.asBoolean }.getOrNull() ?: false
                val ledgerObj = root.get("ledger")?.takeIf { it.isJsonObject }?.asJsonObject
                val ledger = if (ledgerObj != null) {
                    DesktopHistoryLedgerV3.fromJsonString(gson.toJson(ledgerObj))
                } else {
                    DesktopHistoryLedgerV3.fromJsonString(raw)
                }
                LocalHistoryLedgerEnvelopeV3(deviceId = deviceId, dirty = dirty, ledger = ledger)
            } catch (e: Exception) {
                System.err.println("[ClotubeSync] Failed reading local V3 ledger: ${e.message}")
                null
            }
        }
    }

    fun saveAtomic(
        email: String,
        deviceId: String,
        dirty: Boolean,
        ledger: HistoryLedgerPayloadV3
    ) {
        if (email.isBlank()) return
        synchronized(fileLock) {
            try {
                val target = getLedgerFile(email)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${DesktopHistoryLedgerV3.LOCAL_FILE_NAME}.tmp")
                val wrapper = JsonObject().apply {
                    addProperty("deviceId", deviceId.ifBlank { DesktopHistoryLedgerV3.generateDeviceId("d") })
                    addProperty("dirty", dirty)
                    add("ledger", ledger.toJsonObject())
                }
                tmp.writeText(gson.toJson(wrapper), Charsets.UTF_8)
                try {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: Throwable) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (e: Exception) {
                System.err.println("[ClotubeSync] Failed writing local V3 ledger: ${e.message}")
            }
        }
    }

    fun delete(email: String) {
        if (email.isBlank()) return
        synchronized(fileLock) {
            runCatching {
                val target = getLedgerFile(email)
                val tmp = File(target.parentFile, "${DesktopHistoryLedgerV3.LOCAL_FILE_NAME}.tmp")
                if (tmp.exists()) tmp.delete()
                if (target.exists()) target.delete()
            }
        }
    }
}
