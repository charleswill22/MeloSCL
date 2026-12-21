/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.rpc

import com.my.kizzy.gateway.entities.presence.Presence
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contracts only: every field of a presence within the limits Discord enforces. */
class PresenceLimitsTest {
    @Test fun longTextIsCutToTheLimitWithAnEllipsis() {
        val cut = PresenceLimits.text("a".repeat(300))!!
        assertEquals(128, cut.length)
        assertTrue(cut.endsWith("…"))
    }

    @Test fun anEmojiIsNeverCutInHalf() {
        // The note emoji straddles the 127th character, where the cut falls.
        val cut = PresenceLimits.text("a".repeat(126) + "\uD83C\uDFB5" + "tail")!!
        assertTrue(cut.length <= 128)
        cut.forEachIndexed { i, c ->
            if (Character.isHighSurrogate(c)) assertTrue("half an emoji", i + 1 < cut.length && Character.isLowSurrogate(cut[i + 1]))
            if (Character.isLowSurrogate(c)) assertTrue("half an emoji", i > 0 && Character.isHighSurrogate(cut[i - 1]))
        }
    }

    @Test fun aOneCharacterTitleIsPaddedToTwo() {
        val padded = PresenceLimits.text("7")!!
        assertEquals(2, padded.length)
        assertTrue(padded.startsWith("7"))
        assertTrue(padded[1].isWhitespace().not())
    }

    @Test fun blankTextSendsNothing() {
        assertNull(PresenceLimits.text(""))
        assertNull(PresenceLimits.text("   \n\t "))
        assertNull(PresenceLimits.text(null))
    }

    @Test fun lineBreaksAndControlCharactersBecomeSpaces() {
        assertEquals("Song Part 2", PresenceLimits.text("Song\n\u0000Part\t 2"))
    }

    @Test fun unicodeAndEmojiSurviveUntouched() {
        val title = "Café del Mar — 夜に駆ける 🎶"
        assertEquals(title, PresenceLimits.text(title))
    }

    @Test fun buttonsAreLimitedInLabelCountAndUrl() {
        val buttons = PresenceLimits.buttons(
            listOf(
                "Listen to a song with a very long name indeed" to "https://music.youtube.com/watch?v=abc123def45",
                "Bad link" to "javascript:alert(1)",
                "Visit Melo" to "https://github.com/aarush-io/melo",
                "Third" to "https://example.com",
            ),
        )!!
        assertEquals(2, buttons.size)
        assertTrue(buttons[0].first.length <= 32)
        assertEquals("Visit Melo", buttons[1].first)
    }

    @Test fun noValidButtonSendsNoButtons() {
        assertNull(PresenceLimits.buttons(listOf("x" to "ftp://nope")))
        assertNull(PresenceLimits.buttons(null))
    }

    @Test fun builtPresenceStaysWithinLimits() {
        val presence = KizzyRPC.buildPresence(
            name = "Melo · " + "Very long title ".repeat(20),
            state = "",
            details = "T".repeat(500),
            largeImage = null,
            smallImage = null,
            largeText = "Lossless · FLAC",
            buttons = listOf("{song_name} ".repeat(5) to "https://music.youtube.com/watch?v=abc123def45"),
            startTime = 1_000L,
            endTime = 500L,
            applicationId = "123",
        )
        val activity = presence.activities!!.single()!!
        assertTrue(activity.name!!.length <= 128)
        assertEquals(128, activity.details!!.length)
        assertNull("an empty artist must send no state", activity.state)
        assertNull("hover text without an image", activity.assets!!.largeText)
        assertNull("an end before the start", activity.timestamps!!.end)
        assertEquals(1_000L, activity.timestamps.start)
        assertTrue(activity.buttons!!.single()!!.length <= 32)
        assertEquals("123", activity.applicationId)
    }

    @Test fun presenceWithoutButtonsHasNoButtonFields() {
        val presence = KizzyRPC.buildPresence(name = "Melo", state = "Artist", details = "Song", largeImage = null, smallImage = null)
        val json = encodingJson.encodeToJsonElement(Presence.serializer(), presence).jsonObject
        val activity = json["activities"]!!.jsonArray.single().jsonObject
        assertEquals("null", activity["buttons"].toString())
        assertEquals("null", activity["metadata"].toString())
        assertEquals("Song", activity["details"]!!.jsonPrimitive.content)
    }

    private val encodingJson = Json { encodeDefaults = true }
}
