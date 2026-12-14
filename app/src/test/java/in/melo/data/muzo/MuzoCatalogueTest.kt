/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.muzo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MuzoCatalogueTest {
    private val none: (String) -> String? = { null }

    @Test fun aYouTubeMusicTrackGivesItsOwnId() {
        assertEquals("dQw4w9WgXcQ", MuzoCatalogue.videoIdOf("ytm:track:dQw4w9WgXcQ", none))
        assertEquals("dQw4w9WgXcQ", MuzoCatalogue.videoIdOf("ytm:track:dQw4w9WgXcQ?list=x", none))
    }

    @Test fun aSpotifyTrackGivesItsMatch() {
        assertEquals("R-hYM3BqTbA", MuzoCatalogue.videoIdOf("spotify:track:abc") { "R-hYM3BqTbA" })
        assertNull(MuzoCatalogue.videoIdOf("spotify:track:abc", none))
    }

    @Test fun anythingElseGivesNothing() {
        assertNull(MuzoCatalogue.videoIdOf(null, none))
        assertNull(MuzoCatalogue.videoIdOf("file:///sdcard/a.flac", none))
        assertNull(MuzoCatalogue.videoIdOf("ytm:track:short", none))
        assertNull(MuzoCatalogue.videoIdOf("spotify:track:abc") { "not a video id" })
    }

    @Test fun theOldestSentIdsAreForgottenFirst() {
        val ids = linkedSetOf("a", "b", "c", "d")
        MuzoCatalogue.trimSent(ids, 2)
        assertEquals(listOf("c", "d"), ids.toList())
    }
}
