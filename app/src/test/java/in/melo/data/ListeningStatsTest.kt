/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data

import `in`.melo.data.stats.Granularity
import `in`.melo.data.stats.RankedItem
import `in`.melo.data.stats.genreBreakdown
import `in`.melo.data.stats.usefulTags
import `in`.melo.data.stats.ListenCredit
import `in`.melo.data.stats.ListeningMeter
import `in`.melo.data.stats.ListeningStatsStore
import `in`.melo.data.stats.MeteredTrack
import `in`.melo.data.stats.StatsRange
import `in`.melo.data.stats.bucketize
import `in`.melo.data.stats.leadArtist
import `in`.melo.data.stats.summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ListeningStatsTest {
    @get:Rule val folder = TemporaryFolder()

    private val song = MeteredTrack("t1", "Song", "Lead & Guest", "Album", "art", 200_000)

    private fun meter(out: MutableList<ListenCredit>) = ListeningMeter { out += it }

    @Test fun pauseAndSeekAddNoTime() {
        val out = mutableListOf<ListenCredit>()
        val m = meter(out)
        m.update(0, 1_000_000, true, song)
        m.update(10_000, 1_010_000, false, song)          // 10 s played, then paused
        m.update(3_600_000, 4_600_000, false, song)       // an hour paused adds nothing
        m.update(3_600_000, 4_600_000, true, song)
        m.update(3_610_000, 4_610_000, true, song)        // 10 s more; a seek in between is invisible
        assertEquals(20_000L, out.sumOf { it.ms })
    }

    @Test fun aStalledTickIsCapped() {
        val out = mutableListOf<ListenCredit>()
        val m = meter(out)
        m.update(0, 1_000_000, true, song)
        m.update(600_000, 1_600_000, true, song)
        assertEquals(ListeningMeter.MAX_STEP_MS, out.single().ms)
    }

    @Test fun aPlayCountsOnceAtHalfTheTrack() {
        val out = mutableListOf<ListenCredit>()
        val m = meter(out)
        var t = 0L
        m.update(t, t, true, song)
        repeat(9) { t += 10_000; m.update(t, t, true, song) }   // 90 s of a 200 s track: not yet
        assertEquals(0, out.count { it.countsAsPlay })
        repeat(9) { t += 10_000; m.update(t, t, true, song) }   // 180 s: past 100 s, counted once
        assertEquals(1, out.count { it.countsAsPlay })
    }

    @Test fun aRepeatedTrackIsANewPlay() {
        val out = mutableListOf<ListenCredit>()
        val m = meter(out)
        var t = 0L
        m.update(t, t, true, song)
        repeat(12) { t += 10_000; m.update(t, t, true, song) }
        m.update(t, t, true, song, repeated = true)
        repeat(12) { t += 10_000; m.update(t, t, true, song) }
        assertEquals(2, out.count { it.countsAsPlay })
    }

    @Test fun aLongGapStartsASession() {
        val out = mutableListOf<ListenCredit>()
        val m = meter(out)
        m.update(0, 1_000, true, song)
        m.update(10_000, 11_000, true, song)
        m.update(10_000, 3_600_000, false, song)
        m.update(10_000, 3_600_000, true, song)
        m.update(20_000, 3_610_000, true, song)
        assertEquals(listOf(true, true), out.map { it.newSession })
        assertEquals(2, out.size)
    }

    @Test fun thresholdIsHalfBetweenThirtySecondsAndFourMinutes() {
        assertEquals(30_000L, ListeningMeter.threshold(40_000))
        assertEquals(100_000L, ListeningMeter.threshold(200_000))
        assertEquals(240_000L, ListeningMeter.threshold(900_000))
        assertEquals(30_000L, ListeningMeter.threshold(0))
    }

    @Test fun spokenWordIsNotMusic() {
        assertFalse(`in`.melo.data.stats.isMusicId("spotify:episode:abc"))
        assertFalse(`in`.melo.data.stats.isMusicId("addon:librivox:book/ch1.mp3"))
        assertFalse(`in`.melo.data.stats.isMusicId("ytm:podcast:x"))
        assertTrue(`in`.melo.data.stats.isMusicId("spotify:track:abc"))
    }

    @Test fun leadArtistIsTheFirstNamed() {
        assertEquals("Lead", leadArtist("Lead & Guest"))
        assertEquals("Lead", leadArtist("Lead feat. Guest"))
        assertEquals("AC/DC", leadArtist("AC/DC"))
    }

    private fun credit(id: String, ms: Long, plays: Boolean, atUtc: LocalDate, hour: Int = 12, artist: String = "A") = ListenCredit(
        id, id, artist, "Alb", null, ms, plays, false,
        atUtc.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
    )

    @Test fun storedListeningSurvivesARestartAndSums() {
        val utc = { ZoneId.of("UTC") }
        val dir = folder.newFolder("s")
        val day = LocalDate.of(2026, 12, 10)
        ListeningStatsStore(dir, utc).apply {
            record(credit("a", 60_000, true, day))
            record(credit("a", 60_000, false, day, hour = 23))
            record(credit("b", 30_000, true, day.plusDays(1)))
            flush()
        }
        val reopened = ListeningStatsStore(dir, utc)
        val s = reopened.summary(StatsRange.Custom(day, day.plusDays(1)), today = day.plusDays(1))
        assertEquals(150_000L, s.totalMs)
        assertEquals(2, s.plays)
        assertEquals(2, s.uniqueTracks)
        assertEquals(2, s.activeDays)
        assertEquals("a", s.tracks.first().key)
        assertEquals(1.0f, s.artists.first().share, 0.0001f)
        assertEquals(12, s.peakHour)
        assertEquals(day, reopened.firstDay())
    }

    @Test fun aPlayAtMidnightLandsOnTheDeviceDay() {
        val zone = ZoneId.of("Asia/Kolkata")
        val store = ListeningStatsStore(folder.newFolder("tz")) { zone }
        // 20:00 UTC on 9 Dec is 01:30 on 10 Dec in Kolkata.
        val at = LocalDate.of(2026, 12, 9).atTime(20, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        store.record(ListenCredit("a", "a", "A", "", null, 60_000, true, true, at))
        assertEquals(LocalDate.of(2026, 12, 10), store.firstDay())
    }

    @Test fun periodWithoutDataIsEmptyAndHasNoComparison() {
        val store = ListeningStatsStore(folder.newFolder("e")) { ZoneId.of("UTC") }
        val s = store.summary(StatsRange.Last7, today = LocalDate.of(2026, 12, 14))
        assertTrue(s.isEmpty)
        assertNull(s.previousMs)
        assertNull(s.dataSince)
        assertEquals(7, s.days.size)
    }

    @Test fun averageStartsFromTheFirstRecordedDay() {
        val utc = { ZoneId.of("UTC") }
        val store = ListeningStatsStore(folder.newFolder("avg"), utc)
        val today = LocalDate.of(2026, 12, 14)
        store.record(credit("a", 120_000, false, today.minusDays(1)))
        val s = store.summary(StatsRange.Last30, today)
        assertEquals(2, s.spanDays)
        assertEquals(60_000L, s.averageDailyMs)
        assertNull(s.previousMs)
    }

    @Test fun streakIsConsecutiveDays() {
        val utc = { ZoneId.of("UTC") }
        val store = ListeningStatsStore(folder.newFolder("streak"), utc)
        val d = LocalDate.of(2026, 12, 1)
        listOf(0L, 1, 2, 4, 5).forEach { store.record(credit("a", 60_000, false, d.plusDays(it))) }
        assertEquals(3, store.summary(StatsRange.Custom(d, d.plusDays(6)), d.plusDays(6)).longestStreak)
    }

    @Test fun bucketsGroupByWeekAndMonth() {
        val utc = { ZoneId.of("UTC") }
        val store = ListeningStatsStore(folder.newFolder("b"), utc)
        val start = LocalDate.of(2026, 11, 30)   // a Monday
        store.record(credit("a", 60_000, true, start))
        store.record(credit("a", 60_000, true, start.plusDays(8)))
        val s = store.summary(StatsRange.Custom(start, start.plusDays(13)), start.plusDays(13))
        assertEquals(14, bucketize(s.days, Granularity.Day).size)
        assertEquals(listOf(60_000L, 60_000L), bucketize(s.days, Granularity.Week).map { it.ms })
        val months = bucketize(s.days, Granularity.Month)
        assertEquals(2, months.size)
        assertFalse(months[0].from.month == months[1].from.month)
    }

    @Test fun aBackupRestoresEveryMonth() {
        val utc = { ZoneId.of("UTC") }
        val source = ListeningStatsStore(folder.newFolder("from"), utc)
        val a = LocalDate.of(2026, 11, 30)
        source.record(credit("a", 60_000, true, a))
        source.record(credit("b", 90_000, true, a.plusDays(1)))
        val exported = source.exportJson()
        val target = ListeningStatsStore(folder.newFolder("to"), utc)
        target.record(credit("old", 1_000, false, LocalDate.of(2020, 1, 1)))
        target.replaceAll(exported)
        val s = target.summary(StatsRange.Custom(a, a.plusDays(1)), a.plusDays(1))
        assertEquals(150_000L, s.totalMs)
        assertEquals(a, target.firstDay())
    }

    @Test fun genresSplitAnArtistsTimeAndReportCoverage() {
        fun artist(name: String, ms: Long) = RankedItem(name.lowercase(), name, null, null, ms, 1, 0f)
        val artists = listOf(artist("A", 600_000), artist("B", 300_000), artist("C", 100_000))
        val tags = mapOf("a" to listOf("hip-hop", "rap"), "b" to listOf("pop"))
        val result = genreBreakdown(artists, tags, 1_000_000)
        assertEquals(0.9f, result.coverage, 0.0001f)
        assertEquals(setOf("Hip-Hop", "Rap", "Pop"), result.genres.map { it.name }.toSet())
        assertEquals(1.0f, result.genres.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
    }

    @Test fun tagsDropNoiseAndWeakOnes() {
        val tags = listOf("Seen Live" to 100, "hip-hop" to 90, "A" to 50, "rare" to 5)
        assertEquals(listOf("hip-hop", "a"), usefulTags("A Band", tags))
        assertEquals(listOf("hip-hop"), usefulTags("a", tags))
    }
}
