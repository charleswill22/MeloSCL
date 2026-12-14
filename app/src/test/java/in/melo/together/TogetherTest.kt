/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.together

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TogetherInviteTest {
    @Test fun readsAppLinks() {
        assertEquals(RoomInvite("ABC123", "https://together.example.com"),
            TogetherInvite.parse("melo://together/abc123?server=https%3A%2F%2Ftogether.example.com"))
        assertEquals(RoomInvite("ABC123"), TogetherInvite.parse("melo://together/ABC123"))
    }

    @Test fun readsTheServersInvitePage() {
        assertEquals(RoomInvite("XYZ789", "https://together.example.com"), TogetherInvite.parse("https://together.example.com/invite/xyz789"))
        assertEquals(RoomInvite("XYZ789", "http://localhost:8000"), TogetherInvite.parse("http://localhost:8000/invite/XYZ789"))
    }

    @Test fun readsATypedCode() {
        assertEquals(RoomInvite("ABC123"), TogetherInvite.parse(" abc-123 "))
        assertEquals(RoomInvite("ABC123"), TogetherInvite.parse("ABC 123"))
        assertNull(TogetherInvite.parse("ABC12"))
        assertNull(TogetherInvite.parse("https://example.com/other/ABC123"))
        assertNull(TogetherInvite.parse("spotify:track:ABC123"))
    }

    @Test fun buildsLinksThatReadBack() {
        val server = "https://together.example.com"
        assertEquals(RoomInvite("ABC123", server), TogetherInvite.parse(TogetherInvite.appUrl("abc123", server)))
        assertEquals(RoomInvite("ABC123", server), TogetherInvite.parse(TogetherInvite.webUrl("abc123", "$server/")))
    }

    @Test fun acceptsOnlyAnOriginAsServer() {
        assertEquals("https://together.example.com", TogetherInvite.sanitizeServer("together.example.com/"))
        assertEquals("http://192.168.1.5:8000", TogetherInvite.sanitizeServer("http://192.168.1.5:8000"))
        assertNull(TogetherInvite.sanitizeServer("https://together.example.com/api"))
        assertNull(TogetherInvite.sanitizeServer("https://together.example.com?x=1"))
        assertNull(TogetherInvite.sanitizeServer(""))
    }
}

class ServerClockTest {
    @Test fun keepsTheSampleWithTheShortestRoundTrip() {
        var now = 0L
        val clock = ServerClock { now }
        // 400 ms round trip, then a 20 ms one: the second is far more accurate and must win.
        clock.record(sentAtLocalMs = 1_000, serverMs = 10_100, receivedAtLocalMs = 1_400)
        clock.record(sentAtLocalMs = 2_000, serverMs = 10_810, receivedAtLocalMs = 2_020)
        assertEquals(8_800L, clock.offsetMs)
        assertEquals(20L, clock.roundTripMs)
        now = 3_000
        assertEquals(11_800L, clock.serverNowMs())
    }

    @Test fun forgetsEverythingOnReset() {
        val clock = ServerClock { 0 }
        clock.record(0, 5, 10)
        clock.reset()
        assertNull(clock.serverNowMs())
        assertTrue(!clock.synced)
    }
}

class RoomPositionTest {
    private val track = RoomTrack("spotify:track:1", durationMs = 200_000)

    @Test fun runsOnFromTheAnchorWhilePlaying() {
        val playback = RoomPlayback(track = track, isPlaying = true, positionMs = 30_000, anchorMs = 1_000_000)
        assertEquals(32_500L, roomPositionAt(playback, 1_002_500))
        // A start scheduled ahead holds at the position until its instant.
        assertEquals(30_000L, roomPositionAt(playback, 999_000))
        // Never past the end of the song.
        assertEquals(200_000L, roomPositionAt(playback, 9_000_000))
    }

    @Test fun holdsWhilePaused() {
        val playback = RoomPlayback(track = track, isPlaying = false, positionMs = 30_000, anchorMs = 1_000_000)
        assertEquals(30_000L, roomPositionAt(playback, 5_000_000))
    }

    @Test fun fallsBackToTheServersReadingBeforeTheClockIsMeasured() {
        val playback = RoomPlayback(track = track, isPlaying = true, positionMs = 30_000, anchorMs = 1, effectivePositionMs = 31_000)
        assertEquals(31_000L, roomPositionAt(playback, null))
        assertNull(roomPositionAt(RoomPlayback(), 5))
    }

    @Test fun findsTheCopyOfARepeatedTrackNearestTheIndex() {
        val a = RoomTrack("a"); val b = RoomTrack("b")
        val queue = RoomQueue(seq = 3, index = 2, items = listOf(a, b, a, b))
        assertEquals(2, roomQueueIndexOf(queue, RoomPlayback(queueSeq = 3, queueIndex = 2), "a"))
        assertEquals(3, roomQueueIndexOf(queue, RoomPlayback(queueSeq = 3, queueIndex = 2), "b"))
        assertEquals(-1, roomQueueIndexOf(queue, RoomPlayback(queueSeq = 3, queueIndex = 2), "c"))
    }
}

class NdefTagEmulatorTest {
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val ok = NdefTagEmulator.SW_OK

    @Test fun answersAReaderWithTheSharedMessage() {
        val tag = NdefTagEmulator()
        val message = ByteArray(300) { (it % 251).toByte() }
        assertArrayEquals(ok, tag.process(hex("00A4040007D276000085010100"), message))
        assertArrayEquals(ok, tag.process(hex("00A4000C02E103"), message))
        val cc = tag.process(hex("00B000000F"), message)
        assertEquals(17, cc.size)
        assertEquals(0x20, cc[2].toInt())
        assertArrayEquals(ok, tag.process(hex("00A4000C02E104"), message))
        val length = tag.process(hex("00B0000002"), message)
        assertArrayEquals(byteArrayOf(0x01, 0x2C) + ok, length)
        // Read the rest in chunks, as a reader does, and put it back together.
        val read = mutableListOf<Byte>()
        var offset = 2
        while (offset < 2 + message.size) {
            val chunk = tag.process(byteArrayOf(0x00, 0xB0.toByte(), (offset shr 8).toByte(), offset.toByte(), 0xF6.toByte()), message)
            val data = chunk.copyOfRange(0, chunk.size - 2)
            read += data.toList()
            offset += data.size
        }
        assertArrayEquals(message, read.toByteArray())
    }

    @Test fun answersNothingWhileNothingIsShared() {
        val tag = NdefTagEmulator()
        assertArrayEquals(NdefTagEmulator.SW_NOT_FOUND, tag.process(hex("00A4040007D276000085010100"), null))
        assertArrayEquals(NdefTagEmulator.SW_NOT_FOUND, tag.process(hex("00A4000C02E104"), null))
    }

    @Test fun refusesFilesBeforeTheApplication() {
        val tag = NdefTagEmulator()
        assertArrayEquals(NdefTagEmulator.SW_NOT_FOUND, tag.process(hex("00A4000C02E103"), byteArrayOf(1)))
        assertArrayEquals(NdefTagEmulator.SW_INS_NOT_SUPPORTED, tag.process(hex("00D6000001FF"), byteArrayOf(1)))
    }
}
