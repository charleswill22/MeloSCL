/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPrefsTest {
    @Test fun everyKindOfValueComesBackAsTheSameType() {
        val values = mapOf(
            "animated_lyrics" to true,
            "lyrics_alignment" to 2,
            "saved_at" to 1_700_000_000_000L,
            "lyrics_scale" to 1.25f,
            "translation_language" to "de",
            "disliked_tracks" to setOf("spotify:track:1", "ytm:track:abc"),
        )
        val restored = BackupPrefs.decode(JSONObject(BackupPrefs.encode(values).toString()))
        assertEquals(values, restored)
    }

    @Test fun anUnreadableEntryIsLeftOut() {
        val json = JSONObject()
            .put("good", JSONObject().put("type", "Integer").put("value", "3"))
            .put("bad", JSONObject().put("type", "Integer").put("value", "three"))
            .put("odd", JSONObject().put("type", "Bitmap").put("value", "x"))
        assertEquals(mapOf("good" to 3), BackupPrefs.decode(json))
    }

    @Test fun onlyTheListenersChoicesAreBackedUp() {
        assertTrue(BackupPrefs.isUiChoice("disliked_tracks"))
        assertTrue(BackupPrefs.isUiChoice("playlist_sort_abc"))
        assertTrue(BackupPrefs.isUiChoice("lyrics_offset_spotify:track:1"))
        assertFalse(BackupPrefs.isUiChoice("measured_quality"))
        assertFalse(BackupPrefs.isUiChoice("search_history"))
    }
}
