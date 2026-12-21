/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.rpc

import com.my.kizzy.gateway.entities.presence.isEquivalentTo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceEquivalenceTest {
    private fun card(title: String = "Song", start: Long = 10_000, end: Long? = 200_000, since: Long = 1, status: String = "online") =
        KizzyRPC.buildPresence(
            name = "Melo", state = "Artist", details = title, largeImage = null, smallImage = null,
            startTime = start, endTime = end, since = since, status = status,
        )

    @Test fun timestampsWithinTheToleranceAreTheSameCard() {
        assertTrue(card().isEquivalentTo(card(start = 10_900, end = 200_900, since = 99), 2_000))
    }

    @Test fun aRealSeekIsADifferentCard() {
        assertFalse(card().isEquivalentTo(card(start = 15_000, end = 205_000), 2_000))
    }

    @Test fun anyTextOrStatusChangeIsADifferentCard() {
        assertFalse(card().isEquivalentTo(card(title = "Other"), 2_000))
        assertFalse(card().isEquivalentTo(card(status = "dnd"), 2_000))
        assertFalse(card().isEquivalentTo(card(end = null), 2_000))
    }
}
