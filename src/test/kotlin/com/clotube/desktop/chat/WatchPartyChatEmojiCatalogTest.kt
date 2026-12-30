package com.clotube.desktop.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchPartyChatEmojiCatalogTest {

    @Test
    fun catalogLoadsAtLeast1500EntriesWithRequiredEmojisAndFe0f() {
        assertTrue(
            WatchPartyChatEmojiCatalog.size >= 1500,
            "Expected at least 1500 emoji shortcodes, got ${WatchPartyChatEmojiCatalog.size}"
        )

        assertEquals("😂", WatchPartyChatEmojiCatalog.lookup("joy"))
        assertEquals("😂", WatchPartyChatEmojiCatalog.lookup(":joy:"))
        assertEquals("😂", WatchPartyChatEmojiCatalog.lookup("JOY"))
        assertEquals("🤣", WatchPartyChatEmojiCatalog.lookup("rofl"))
        assertEquals("🤣", WatchPartyChatEmojiCatalog.lookup("rolling_on_the_floor_laughing"))
        assertEquals("👍", WatchPartyChatEmojiCatalog.lookup("+1"))
        assertEquals("👍", WatchPartyChatEmojiCatalog.lookup("thumbsup"))
        assertEquals("🔥", WatchPartyChatEmojiCatalog.lookup("fire"))
        assertEquals("💀", WatchPartyChatEmojiCatalog.lookup("skull"))
        assertEquals("😭", WatchPartyChatEmojiCatalog.lookup("sob"))
        assertEquals("👀", WatchPartyChatEmojiCatalog.lookup("eyes"))

        val heart = WatchPartyChatEmojiCatalog.lookup("heart")
        assertNotNull(heart)
        assertTrue(heart.contains('\uFE0F'), "Expected :heart: to contain FE0F variation selector, got $heart")

        val warning = WatchPartyChatEmojiCatalog.lookup("warning")
        assertNotNull(warning)
        assertTrue(warning.contains('\uFE0F'), "Expected :warning: to contain FE0F variation selector")

        val sunny = WatchPartyChatEmojiCatalog.lookup("sunny")
        assertNotNull(sunny)
        assertTrue(sunny.contains('\uFE0F'), "Expected :sunny: to contain FE0F variation selector")

        val check = WatchPartyChatEmojiCatalog.lookup("heavy_check_mark")
        assertNotNull(check)
        assertTrue(check.contains('\uFE0F'), "Expected :heavy_check_mark: to contain FE0F variation selector")

        val skullCross = WatchPartyChatEmojiCatalog.lookup("skull_and_crossbones")
        assertNotNull(skullCross)
        assertTrue(skullCross.contains('\uFE0F'), "Expected :skull_and_crossbones: to contain FE0F variation selector")
    }

    @Test
    fun timestampsAndUrlsRemainCompletelyUntouched() {
        val samples = listOf(
            "01:45:07",
            "12:34:56",
            "seek to 01:45:07 please",
            "http://192.168.0.158:8080/chat",
            "https://example.com:8443/:joy:/path"
        )
        for (sample in samples) {
            assertEquals(sample, WatchPartyChatEmojiCatalog.convertAllShortcodes(sample))
            for (cursor in 1..sample.length) {
                if (sample[cursor - 1] == ':') {
                    assertNull(
                        WatchPartyChatEmojiCatalog.tryConvertCompletedShortcodeAtCursor(sample, cursor),
                        "Should not convert inside '$sample' at cursor $cursor"
                    )
                }
            }
        }

        // Autocomplete must not fire on timestamp or URL segments.
        assertNull(WatchPartyChatEmojiCatalog.findAutocompleteQuery("01:45", 5))
        assertNull(WatchPartyChatEmojiCatalog.findAutocompleteQuery("http://192.168.0.158:80", 23))
    }

    @Test
    fun midSentenceSurrogatePairCursorMathIsExact() {
        val input = "hi :joy: bro"
        val replacement = WatchPartyChatEmojiCatalog.tryConvertCompletedShortcodeAtCursor(input, 8)
        assertNotNull(replacement)
        assertEquals("hi 😂 bro", replacement.newText)
        assertEquals(3, replacement.startIndex)
        assertEquals(":joy:", replacement.originalToken)
        assertEquals("😂", replacement.insertedEmoji)
        assertEquals(2, replacement.insertedEmoji.length)
        // "hi " (3 chars) + "😂" (2 UTF-16 chars) == 5
        assertEquals(5, replacement.newCursorIndex)
    }

    @Test
    fun convertAllShortcodesHandlesMixedPastedTextAndBoundaries() {
        assertEquals(
            "nice 🔥 👍 at 01:45:07 http://192.168.0.158:8080/chat",
            WatchPartyChatEmojiCatalog.convertAllShortcodes("nice :fire: :thumbsup: at 01:45:07 http://192.168.0.158:8080/chat")
        )
        assertEquals("(😂)", WatchPartyChatEmojiCatalog.convertAllShortcodes("(:joy:)"))
        assertEquals("[🤣]", WatchPartyChatEmojiCatalog.convertAllShortcodes("[:rofl:]"))
        assertEquals("hi :not_a_real_code_xyz: 😂", WatchPartyChatEmojiCatalog.convertAllShortcodes("hi :not_a_real_code_xyz: :joy:"))
    }

    @Test
    fun autocompleteQueryAndSearchOrderPrefixBeforeSubstring() {
        val query = WatchPartyChatEmojiCatalog.findAutocompleteQuery("watch :jo", 9)
        assertNotNull(query)
        assertEquals("jo", query.prefix)
        assertEquals(6, query.startIndex)
        assertEquals(9, query.endIndex)

        assertNull(WatchPartyChatEmojiCatalog.findAutocompleteQuery("watch :j", 8))

        val matches = WatchPartyChatEmojiCatalog.search("jo", limit = 8)
        assertTrue(matches.isNotEmpty())
        assertTrue(matches.size <= 8)
        assertTrue(matches.any { it.shortcode == "joy" && it.emoji == "😂" })

        val firstNonPrefixIdx = matches.indexOfFirst { !it.shortcode.startsWith("jo") }
        if (firstNonPrefixIdx != -1) {
            for (i in 0 until firstNonPrefixIdx) {
                assertTrue(matches[i].shortcode.startsWith("jo"))
            }
            for (i in firstNonPrefixIdx until matches.size) {
                assertTrue(!matches[i].shortcode.startsWith("jo"))
            }
        }
    }

    @Test
    fun classicEmoticonsConvertBeforeWhitespaceAndAtSendTime() {
        val smiley = WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace(":) ", 3)
        assertNotNull(smiley)
        assertEquals("🙂 ", smiley.newText)
        assertEquals(3, smiley.newCursorIndex) // "🙂" (2 chars) + " " (1 char)
        assertEquals(":) ", smiley.originalToken)
        assertEquals("🙂 ", smiley.insertedEmoji)

        assertEquals("😄 ", WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace(":D ", 3)?.newText)
        assertEquals("🙁 ", WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace(":( ", 3)?.newText)
        assertEquals("😉 ", WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace(";) ", 3)?.newText)

        val heart = WatchPartyChatEmojiCatalog.convertAllShortcodes("<3")
        assertEquals("❤️", heart)
        assertTrue(heart.contains('\uFE0F'), "Expected <3 heart to include FE0F variation selector")
        assertEquals("hi 🙂 🔥 ❤️", WatchPartyChatEmojiCatalog.convertAllShortcodes("hi :) :fire: <3"))

        // Mid-sentence surrogate cursor math: cursor sits right after trailing space of converted emoji.
        val mid = WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace("ok :) bro", 6)
        assertNotNull(mid)
        assertEquals("ok 🙂 bro", mid.newText)
        assertEquals(3, mid.startIndex)
        assertEquals(6, mid.newCursorIndex) // "ok " (3) + "🙂" (2) + " " (1)
    }

    @Test
    fun classicEmoticonsDoNotCorruptUrlsPathsTimestampsOrMath() {
        val protectedSamples = listOf(
            "http://192.168.0.158:8080",
            "https://a.com/x:/y",
            "C:/Users/test",
            "01:45:07",
            "16:9",
            "if x<3"
        )
        for (sample in protectedSamples) {
            assertEquals(sample, WatchPartyChatEmojiCatalog.convertAllShortcodes(sample))
            assertNull(
                WatchPartyChatEmojiCatalog.tryConvertCompletedEmoticonBeforeWhitespace("$sample ", sample.length + 1),
                "Should not convert emoticon inside '$sample'"
            )
        }
        assertEquals("foo:Dbar", WatchPartyChatEmojiCatalog.convertAllShortcodes("foo:Dbar"))
        assertEquals("a<3b", WatchPartyChatEmojiCatalog.convertAllShortcodes("a<3b"))
    }

    @Test
    fun isSingleEmojiOnlyAcceptsSingleClustersAndRejectsMultipleOrPlainText() {
        val shouldMatch = listOf(
            "🙁",
            " 😂 ",
            "❤️",
            "👍🏽",
            "1️⃣",
            "🇮🇳",
            "👨‍👩‍👧‍👦",
            "👩🏽‍💻",
            "❤"
        )
        for (sample in shouldMatch) {
            assertTrue(
                WatchPartyChatEmojiCatalog.isSingleEmojiOnly(sample),
                "Expected isSingleEmojiOnly('$sample') to be true"
            )
        }

        val shouldReject = listOf(
            "",
            "   ",
            "😂😂",
            "😂 😂",
            "hi 🙂",
            "🙂!",
            "1️⃣2️⃣",
            "1",
            "#",
            "*",
            "A",
            "©",
            "hello",
            "01:45:07"
        )
        for (sample in shouldReject) {
            assertFalse(
                WatchPartyChatEmojiCatalog.isSingleEmojiOnly(sample),
                "Expected isSingleEmojiOnly('$sample') to be false"
            )
        }
    }
}
