package com.clotube.desktop.chat

import com.google.gson.JsonParser
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.BreakIterator
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Pure Kotlin/JVM offline Discord-style emoji shortcode catalog backed by `/emoji_shortcodes.json`.
 *
 * Uses lazy thread-safe loading with existing Gson 2.11.0 (zero extra deps, zero runtime network calls)
 * and UTF-16 `Char` offsets so surrogate-pair emojis (e.g. `😂`, `🔥`) preserve exact cursor placement.
 */
object WatchPartyChatEmojiCatalog {

    const val MIN_SHORTCODE_LENGTH: Int = 2
    const val MAX_SHORTCODE_LENGTH: Int = 32
    const val DEFAULT_SEARCH_LIMIT: Int = 8
    private const val RESOURCE_PATH: String = "/emoji_shortcodes.json"

    val CLASSIC_EMOTICONS: Map<String, String> = linkedMapOf(
        ":)" to "🙂",
        ":-)" to "🙂",
        ":D" to "😄",
        ":-D" to "😄",
        ":(" to "🙁",
        ":-(" to "🙁",
        ";)" to "😉",
        ";-)" to "😉",
        "<3" to "❤️",
        "</3" to "💔",
        ":P" to "😛",
        ":p" to "😛",
        ":-P" to "😛",
        ":-p" to "😛",
        ":O" to "😮",
        ":o" to "😮",
        ":-O" to "😮",
        ":-o" to "😮",
        ":'(" to "😢",
        ":'-(" to "😢",
        ":'D" to "😂",
        "XD" to "😆",
        "xD" to "😆",
        ":/" to "😕",
        ":-/" to "😕",
        ":|" to "😐",
        ":-|" to "😐",
        ":*" to "😘",
        ":-*" to "😘",
        "B)" to "😎",
        "8)" to "😎",
        "^_^" to "😊"
    )

    private val logger = Logger.getLogger(WatchPartyChatEmojiCatalog::class.java.name)

    data class EmojiMatch(
        val shortcode: String,
        val emoji: String
    )

    data class EmojiQuery(
        val prefix: String,
        val startIndex: Int,
        val endIndex: Int
    )

    data class EmojiReplacement(
        val newText: String,
        val newCursorIndex: Int,
        val originalToken: String,
        val insertedEmoji: String,
        val startIndex: Int
    )

    private class CatalogIndex(
        val map: Map<String, String>,
        val sortedEntries: List<EmojiMatch>
    )

    private val index: CatalogIndex by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        loadCatalog()
    }

    val size: Int
        get() = index.map.size

    fun lookup(shortcode: String): String? {
        val normalized = shortcode.trim().removeSurrounding(":").lowercase(Locale.ROOT)
        if (normalized.length !in MIN_SHORTCODE_LENGTH..MAX_SHORTCODE_LENGTH) return null
        return index.map[normalized]
    }

    fun search(prefix: String, limit: Int = DEFAULT_SEARCH_LIMIT): List<EmojiMatch> {
        if (limit <= 0) return emptyList()
        val query = prefix.trim().removePrefix(":").lowercase(Locale.ROOT)
        if (query.isEmpty()) return emptyList()

        val entries = index.sortedEntries
        val results = ArrayList<EmojiMatch>(limit)
        val exact = index.map[query]
        if (exact != null) {
            results.add(EmojiMatch(query, exact))
            if (results.size >= limit) return results
        }

        // Prefix matches first (entries are already pre-sorted by length then lexicographically).
        for (entry in entries) {
            val code = entry.shortcode
            if (code == query) continue
            if (code.startsWith(query)) {
                results.add(entry)
                if (results.size >= limit) return results
            }
        }

        // Substring matches second to fill remaining slots.
        for (entry in entries) {
            val code = entry.shortcode
            if (code == query || code.startsWith(query)) continue
            if (code.contains(query)) {
                results.add(entry)
                if (results.size >= limit) return results
            }
        }
        return results
    }

    fun findAutocompleteQuery(text: String, cursorIndex: Int): EmojiQuery? {
        if (text.isEmpty()) return null
        val cursor = cursorIndex.coerceIn(0, text.length)
        if (cursor < MIN_SHORTCODE_LENGTH + 1) return null

        var i = cursor - 1
        var scanned = 0
        while (i >= 0 && isShortcodeChar(text[i])) {
            scanned++
            if (scanned > MAX_SHORTCODE_LENGTH) return null
            i--
        }

        if (i < 0 || text[i] != ':') return null
        if (scanned < MIN_SHORTCODE_LENGTH) return null
        if (!isValidOpeningBoundary(text, i)) return null

        val prefix = text.substring(i + 1, cursor).lowercase(Locale.ROOT)
        return EmojiQuery(prefix = prefix, startIndex = i, endIndex = cursor)
    }

    fun tryConvertCompletedShortcodeAtCursor(text: String, cursorIndex: Int): EmojiReplacement? {
        if (text.isEmpty()) return null
        val cursor = cursorIndex.coerceIn(0, text.length)
        if (cursor < MIN_SHORTCODE_LENGTH + 2) return null
        if (text[cursor - 1] != ':') return null

        val closeIdx = cursor - 1
        var i = closeIdx - 1
        var scanned = 0
        while (i >= 0 && isShortcodeChar(text[i])) {
            scanned++
            if (scanned > MAX_SHORTCODE_LENGTH) return null
            i--
        }

        if (i < 0 || text[i] != ':') return null
        if (scanned < MIN_SHORTCODE_LENGTH) return null
        if (!isValidOpeningBoundary(text, i)) return null

        val code = text.substring(i + 1, closeIdx).lowercase(Locale.ROOT)
        val emoji = index.map[code] ?: return null
        val originalToken = text.substring(i, closeIdx + 1)
        val newText = buildString(text.length - originalToken.length + emoji.length) {
            append(text, 0, i)
            append(emoji)
            append(text, closeIdx + 1, text.length)
        }
        return EmojiReplacement(
            newText = newText,
            newCursorIndex = i + emoji.length,
            originalToken = originalToken,
            insertedEmoji = emoji,
            startIndex = i
        )
    }

    fun replaceQuery(text: String, query: EmojiQuery, emoji: String): EmojiReplacement {
        val safeStart = query.startIndex.coerceIn(0, text.length)
        val safeEnd = query.endIndex.coerceIn(safeStart, text.length)
        val originalToken = text.substring(safeStart, safeEnd)
        val newText = buildString(text.length - (safeEnd - safeStart) + emoji.length) {
            append(text, 0, safeStart)
            append(emoji)
            append(text, safeEnd, text.length)
        }
        return EmojiReplacement(
            newText = newText,
            newCursorIndex = safeStart + emoji.length,
            originalToken = originalToken,
            insertedEmoji = emoji,
            startIndex = safeStart
        )
    }

    fun tryConvertCompletedEmoticonBeforeWhitespace(text: String, cursorIndex: Int): EmojiReplacement? {
        if (text.length < 3) return null
        val cursor = cursorIndex.coerceIn(0, text.length)
        if (cursor < 3) return null
        val trailingWs = text[cursor - 1]
        if (trailingWs != ' ' && trailingWs != '\n') return null

        val tokenEnd = cursor - 1
        var tokenStart = tokenEnd - 1
        while (tokenStart >= 0 && !text[tokenStart].isWhitespace()) {
            tokenStart--
        }
        tokenStart++

        val tokenLen = tokenEnd - tokenStart
        if (tokenLen !in 2..4) return null

        val token = text.substring(tokenStart, tokenEnd)
        val emoji = CLASSIC_EMOTICONS[token] ?: return null
        val replacementToken = "$emoji$trailingWs"
        val originalWithWs = "$token$trailingWs"
        val newText = buildString(text.length - originalWithWs.length + replacementToken.length) {
            append(text, 0, tokenStart)
            append(replacementToken)
            append(text, cursor, text.length)
        }
        return EmojiReplacement(
            newText = newText,
            newCursorIndex = tokenStart + replacementToken.length,
            originalToken = originalWithWs,
            insertedEmoji = replacementToken,
            startIndex = tokenStart
        )
    }

    fun convertAllShortcodes(text: String): String {
        val afterShortcodes = if (text.length < MIN_SHORTCODE_LENGTH + 2 || text.indexOf(':') < 0) {
            text
        } else {
            var out: StringBuilder? = null
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                if (ch == ':' && isValidOpeningBoundary(text, i)) {
                    var j = i + 1
                    var codeLen = 0
                    while (j < len && codeLen <= MAX_SHORTCODE_LENGTH && isShortcodeChar(text[j])) {
                        j++
                        codeLen++
                    }
                    if (j < len && text[j] == ':' && codeLen in MIN_SHORTCODE_LENGTH..MAX_SHORTCODE_LENGTH) {
                        val code = text.substring(i + 1, j).lowercase(Locale.ROOT)
                        val emoji = index.map[code]
                        if (emoji != null) {
                            if (out == null) {
                                out = StringBuilder(len)
                                out.append(text, 0, i)
                            }
                            out.append(emoji)
                            i = j + 1
                            continue
                        }
                    }
                }
                out?.append(ch)
                i++
            }
            out?.toString() ?: text
        }
        return convertAllEmoticons(afterShortcodes)
    }

    fun convertAllEmoticons(text: String): String {
        if (text.length < 2) return text
        var out: StringBuilder? = null
        var i = 0
        val len = text.length
        while (i < len) {
            if (text[i].isWhitespace()) {
                out?.append(text[i])
                i++
                continue
            }
            val start = i
            while (i < len && !text[i].isWhitespace()) {
                i++
            }
            val tokenLen = i - start
            val emoji = if (tokenLen in 2..4) CLASSIC_EMOTICONS[text.substring(start, i)] else null
            if (emoji != null) {
                if (out == null) {
                    out = StringBuilder(len)
                    out.append(text, 0, start)
                }
                out.append(emoji)
            } else {
                out?.append(text, start, i)
            }
        }
        return out?.toString() ?: text
    }

    /**
     * Returns `true` strictly when [text] (ignoring leading/trailing whitespace) consists of
     * exactly ONE Unicode emoji grapheme cluster — supporting VS-16, skin tones, keycaps,
     * Regional Indicator flag pairs, and ZWJ sequences (`👨‍👩‍👧‍👦`, `👩🏽‍💻`).
     *
     * Rejects empty/whitespace strings, multiple emojis (`😂😂`, `😂 😂`), mixed text+emoji,
     * bare digits/punctuation (`1`, `#`, `*`), plain letters, CJK, and bare text-default symbols
     * (`©`, `®`, `™` without `\uFE0F`).
     */
    fun isSingleEmojiOnly(text: String): Boolean {
        if (text.isBlank()) return false
        val trimmed = text.trim()
        val rawClusters = splitGraphemeClusters(trimmed)
        if (rawClusters.isEmpty()) return false

        // Merge any ZWJ / modifier / variation / Regional Indicator pair splits caused by JVM BreakIterator.
        val mergedClusters = ArrayList<String>(rawClusters.size)
        for (cluster in rawClusters) {
            if (mergedClusters.isEmpty()) {
                mergedClusters.add(cluster)
                continue
            }
            val prev = mergedClusters.last()
            val prevCps = prev.codePoints().toArray()
            val curCps = cluster.codePoints().toArray()
            val shouldMerge = prevCps.isNotEmpty() && curCps.isNotEmpty() && (
                prevCps.last() == CODE_POINT_ZWJ ||
                    curCps.first() == CODE_POINT_ZWJ ||
                    curCps.first() == CODE_POINT_VS16 ||
                    curCps.first() == CODE_POINT_KEYCAP ||
                    isSkinToneModifier(curCps.first()) ||
                    isTagChar(curCps.first()) ||
                    (prevCps.size == 1 && curCps.size == 1 &&
                        isRegionalIndicator(prevCps[0]) && isRegionalIndicator(curCps[0]))
                )
            if (shouldMerge) {
                mergedClusters[mergedClusters.lastIndex] = prev + cluster
            } else {
                mergedClusters.add(cluster)
            }
        }

        if (mergedClusters.size != 1) return false
        return isSingleEmojiCodePointSequence(mergedClusters[0].codePoints().toArray())
    }

    private fun splitGraphemeClusters(text: String): List<String> {
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(text)
        val out = ArrayList<String>(4)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            if (end > start) {
                out.add(text.substring(start, end))
            }
            start = end
            end = it.next()
        }
        return out
    }

    private fun isSingleEmojiCodePointSequence(cps: IntArray): Boolean {
        if (cps.isEmpty()) return false
        val first = cps[0]

        // 1. Keycap sequence: [0-9#*] + optional FE0F + 20E3 (rejects bare "1", "#", "*")
        if (isKeycapBase(first)) {
            return (cps.size == 2 && cps[1] == CODE_POINT_KEYCAP) ||
                (cps.size == 3 && cps[1] == CODE_POINT_VS16 && cps[2] == CODE_POINT_KEYCAP)
        }

        // 2. Regional Indicator flag pair (e.g. 🇮🇳)
        if (isRegionalIndicator(first)) {
            return cps.size == 2 && isRegionalIndicator(cps[1])
        }

        // 3. Tag flag sequence (e.g. 🏴󠁧󠁢󠁥󠁮󠁧󠁿)
        if (first == 0x1F3F4 && cps.size >= 3 && cps.last() == 0xE007F) {
            for (i in 1 until cps.lastIndex) {
                if (cps[i] !in 0xE0020..0xE007E) return false
            }
            return true
        }

        // 4. Standard / VS-16 / skin-tone / ZWJ emoji sequence
        if (!isEmojiBaseCodePoint(first)) return false
        if (isTextDefaultLegalSymbol(first) && !cps.contains(CODE_POINT_VS16)) return false

        var afterZwj = false
        for (i in 1 until cps.size) {
            val cp = cps[i]
            when {
                cp == CODE_POINT_ZWJ -> {
                    // Reject leading/double/trailing ZWJ.
                    if (afterZwj || i == cps.lastIndex) return false
                    afterZwj = true
                }
                cp == CODE_POINT_VS16 || isSkinToneModifier(cp) || isTagChar(cp) -> {
                    if (afterZwj) return false
                }
                isEmojiBaseCodePoint(cp) -> {
                    // Two unjoined emoji bases are multiple emojis, not one.
                    if (!afterZwj) return false
                    afterZwj = false
                }
                else -> return false
            }
        }
        return !afterZwj
    }

    private fun isKeycapBase(cp: Int): Boolean =
        cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isSkinToneModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

    private fun isTagChar(cp: Int): Boolean = cp in 0xE0020..0xE007F

    private fun isTextDefaultLegalSymbol(cp: Int): Boolean =
        cp == 0x00A9 || cp == 0x00AE || cp == 0x2122

    private fun isEmojiBaseCodePoint(cp: Int): Boolean =
        Character.isEmojiPresentation(cp) || Character.isExtendedPictographic(cp)

    private const val CODE_POINT_ZWJ = 0x200D
    private const val CODE_POINT_VS16 = 0xFE0F
    private const val CODE_POINT_KEYCAP = 0x20E3

    fun isShortcodeChar(ch: Char): Boolean {
        return ch in 'a'..'z' ||
            ch in 'A'..'Z' ||
            ch in '0'..'9' ||
            ch == '_' ||
            ch == '+' ||
            ch == '-'
    }

    fun isValidOpeningBoundary(text: String, colonIndex: Int): Boolean {
        if (colonIndex <= 0) return true
        val prev = text[colonIndex - 1]
        return prev.isWhitespace() ||
            prev == '(' ||
            prev == '[' ||
            prev == '{' ||
            prev == '"' ||
            prev == '\'' ||
            prev == '*' ||
            prev == '~'
    }

    private fun loadCatalog(): CatalogIndex {
        return try {
            val stream = WatchPartyChatEmojiCatalog::class.java.getResourceAsStream(RESOURCE_PATH)
            if (stream == null) {
                logger.warning("Emoji shortcode resource missing at $RESOURCE_PATH; autocomplete disabled.")
                return CatalogIndex(emptyMap(), emptyList())
            }
            stream.use { input ->
                InputStreamReader(input, StandardCharsets.UTF_8).use { reader ->
                    val root = JsonParser.parseReader(reader)
                    if (!root.isJsonObject) {
                        logger.warning("Emoji shortcode resource at $RESOURCE_PATH is not a JSON object.")
                        return CatalogIndex(emptyMap(), emptyList())
                    }
                    val obj = root.asJsonObject
                    val map = HashMap<String, String>(obj.size())
                    for ((rawKey, rawVal) in obj.entrySet()) {
                        val key = rawKey.lowercase(Locale.ROOT)
                        if (key.length !in MIN_SHORTCODE_LENGTH..MAX_SHORTCODE_LENGTH) continue
                        if (!rawVal.isJsonPrimitive) continue
                        val value = rawVal.asString
                        if (value.isNotEmpty()) {
                            map[key] = value
                        }
                    }
                    val sorted = map.entries
                        .map { EmojiMatch(it.key, it.value) }
                        .sortedWith(compareBy<EmojiMatch> { it.shortcode.length }.thenBy { it.shortcode })
                    CatalogIndex(map, sorted)
                }
            }
        } catch (ex: Exception) {
            logger.log(Level.WARNING, "Failed to load emoji shortcode catalog from $RESOURCE_PATH", ex)
            CatalogIndex(emptyMap(), emptyList())
        }
    }
}
