/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.stats

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** How far back the Listening Stats look. */
sealed interface StatsRange {
    data object Last7 : StatsRange
    data object Last30 : StatsRange
    data object Last90 : StatsRange
    data object ThisYear : StatsRange
    data object AllTime : StatsRange
    data class Custom(val from: LocalDate, val to: LocalDate) : StatsRange

    /** The first and last day this range covers; [firstDay] is where an all-time range begins. */
    fun resolve(today: LocalDate, firstDay: LocalDate?): Pair<LocalDate, LocalDate> = when (this) {
        Last7 -> today.minusDays(6) to today
        Last30 -> today.minusDays(29) to today
        Last90 -> today.minusDays(89) to today
        ThisYear -> LocalDate.of(today.year, 1, 1) to today
        AllTime -> (firstDay ?: today) to today
        is Custom -> if (to.isBefore(from)) to to from else from to to
    }
}

/** An artist, track or album in a ranking; [share] is its part of all listening time in the range, 0 to 1. */
data class RankedItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val artwork: String?,
    val ms: Long,
    val plays: Int,
    val share: Float,
)

/** One day of the range; days with no listening are present with zeros. */
data class DayPoint(val date: LocalDate, val ms: Long, val plays: Int)

/** Everything the Listening Stats screen shows for one range. All of it comes from recorded listening. */
data class ListeningSummary(
    val from: LocalDate,
    val to: LocalDate,
    /** The first day Melo has any listening for, so the screen can say where the data begins. */
    val dataSince: LocalDate?,
    val totalMs: Long,
    val plays: Int,
    val uniqueTracks: Int,
    val activeDays: Int,
    /** Days from the first day with data in the range to its end, the divisor of the daily average. */
    val spanDays: Int,
    val averageDailyMs: Long,
    val sessions: Int,
    val averageSessionMs: Long,
    val days: List<DayPoint>,
    val hourMs: List<Long>,
    /** Monday first. */
    val weekdayMs: List<Long>,
    val monthMs: Map<YearMonth, Long>,
    val artists: List<RankedItem>,
    val tracks: List<RankedItem>,
    val albums: List<RankedItem>,
    val mostReplayed: RankedItem?,
    val peakHour: Int?,
    val busiestWeekday: DayOfWeek?,
    val busiestMonth: YearMonth?,
    val longestStreak: Int,
    val nightMs: Long,
    val daytimeMs: Long,
    /** Listening in the equally long range before this one, or null when Melo has no data that far back. */
    val previousMs: Long?,
) {
    val isEmpty: Boolean get() = totalMs <= 0L && plays == 0
}

/** Night is 22:00 to 05:59. */
private fun isNight(hour: Int) = hour >= 22 || hour < 6

/** Builds the summary of [days] (already limited to [from]..[to]); [previousMs] is the listening of the range before. */
fun summarize(
    days: List<DayStats>,
    from: LocalDate,
    to: LocalDate,
    dataSince: LocalDate?,
    previousMs: Long?,
    limit: Int = 50,
): ListeningSummary {
    var totalMs = 0L
    var plays = 0
    var sessions = 0
    val hours = LongArray(24)
    val weekdays = LongArray(7)
    val months = LinkedHashMap<YearMonth, Long>()
    val tracks = HashMap<String, TrackTotals>()
    val artists = HashMap<String, NameTotals>()
    val albums = HashMap<String, NameTotals>()
    val byDate = HashMap<LocalDate, DayStats>()
    days.forEach { day ->
        byDate[day.date] = day
        totalMs += day.ms
        plays += day.plays
        sessions += day.sessions
        for (h in 0 until 24) hours[h] += day.hours[h]
        weekdays[day.date.dayOfWeek.value - 1] += day.ms
        months.merge(YearMonth.from(day.date), day.ms, Long::plus)
        day.tracks.forEach { (id, t) ->
            tracks.getOrPut(id) { TrackTotals(id, t.title, t.artist, t.album, t.artwork) }.also { it.ms += t.ms; it.plays += t.plays; if (it.artwork == null) it.artwork = t.artwork }
        }
        day.artists.forEach { (key, a) ->
            artists.getOrPut(key) { NameTotals(a.name, null, a.artwork) }.also { it.ms += a.ms; it.plays += a.plays; if (it.artwork == null) it.artwork = a.artwork }
        }
        day.albums.forEach { (key, a) ->
            albums.getOrPut(key) { NameTotals(a.name, a.sub, a.artwork) }.also { it.ms += a.ms; it.plays += a.plays; if (it.artwork == null) it.artwork = a.artwork }
        }
    }

    val share = { ms: Long -> if (totalMs > 0) ms.toFloat() / totalMs else 0f }
    fun ranked(items: Collection<NameTotals>, key: (NameTotals) -> String) = items.sortedWith(compareByDescending<NameTotals> { it.ms }.thenByDescending { it.plays })
        .take(limit).map { RankedItem(key(it), it.name, it.sub, it.artwork, it.ms, it.plays, share(it.ms)) }
    val rankedTracks = tracks.values.sortedWith(compareByDescending<TrackTotals> { it.ms }.thenByDescending { it.plays })
        .take(limit).map { RankedItem(it.id, it.title, it.artist.ifBlank { null }, it.artwork, it.ms, it.plays, share(it.ms)) }
    val rankedArtists = ranked(artists.values) { it.name.lowercase() }
    val rankedAlbums = ranked(albums.values) { it.name.lowercase() + "\u001f" + it.sub.orEmpty().lowercase() }
    val mostReplayed = tracks.values.maxWithOrNull(compareBy<TrackTotals> { it.plays }.thenBy { it.ms })
        ?.takeIf { it.plays >= 2 }
        ?.let { RankedItem(it.id, it.title, it.artist.ifBlank { null }, it.artwork, it.ms, it.plays, share(it.ms)) }

    val point = ArrayList<DayPoint>()
    var date = from
    var streak = 0
    var longest = 0
    var active = 0
    while (!date.isAfter(to)) {
        val day = byDate[date]
        point += DayPoint(date, day?.ms ?: 0L, day?.plays ?: 0)
        if (day != null && day.ms > 0) { active++; streak++; if (streak > longest) longest = streak } else streak = 0
        date = date.plusDays(1)
    }

    val effectiveFrom = listOfNotNull(from, dataSince).max()
    val span = if (effectiveFrom.isAfter(to)) 0 else (ChronoUnit.DAYS.between(effectiveFrom, to) + 1).toInt()
    val peak = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 }
    val busiestWeekday = weekdays.indices.maxByOrNull { weekdays[it] }?.takeIf { weekdays[it] > 0 }?.let { DayOfWeek.of(it + 1) }
    val night = (0 until 24).filter(::isNight).sumOf { hours[it] }
    return ListeningSummary(
        from = from, to = to, dataSince = dataSince,
        totalMs = totalMs, plays = plays, uniqueTracks = tracks.size, activeDays = active,
        spanDays = span, averageDailyMs = if (span > 0) totalMs / span else 0L,
        sessions = sessions, averageSessionMs = if (sessions > 0) totalMs / sessions else 0L,
        days = point, hourMs = hours.toList(), weekdayMs = weekdays.toList(), monthMs = months,
        artists = rankedArtists, tracks = rankedTracks, albums = rankedAlbums, mostReplayed = mostReplayed,
        peakHour = peak, busiestWeekday = busiestWeekday, busiestMonth = months.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key,
        longestStreak = longest, nightMs = night, daytimeMs = totalMs - night, previousMs = previousMs,
    )
}

/** Reads and sums a [range] from [store]. Does disk work: call it off the main thread. */
fun ListeningStatsStore.summary(range: StatsRange, today: LocalDate = LocalDate.now()): ListeningSummary {
    val first = firstDay()
    val (from, to) = range.resolve(today, first)
    val length = ChronoUnit.DAYS.between(from, to) + 1
    val previous = if (range is StatsRange.Last7 || range is StatsRange.Last30 || range is StatsRange.Last90 || range is StatsRange.Custom) {
        val previousTo = from.minusDays(1)
        val previousFrom = previousTo.minusDays(length - 1)
        // Only a comparison against a period Melo was recording for the whole of it.
        if (first != null && !first.isAfter(previousFrom)) days(previousFrom, previousTo).sumOf { it.ms } else null
    } else null
    return summarize(days(from, to), from, to, first, previous)
}

/** How the activity chart groups days. */
enum class Granularity { Day, Week, Month }

/** One bar of the activity chart: [from]..[to] are the first and last day it covers. */
data class ActivityBucket(val from: LocalDate, val to: LocalDate, val ms: Long, val plays: Int)

/** Groups [days] (consecutive, oldest first) into days, calendar weeks starting Monday, or calendar months. */
fun bucketize(days: List<DayPoint>, granularity: Granularity): List<ActivityBucket> {
    if (granularity == Granularity.Day) return days.map { ActivityBucket(it.date, it.date, it.ms, it.plays) }
    fun start(date: LocalDate) = if (granularity == Granularity.Week) date.minusDays((date.dayOfWeek.value - 1).toLong()) else date.withDayOfMonth(1)
    val out = LinkedHashMap<LocalDate, ActivityBucket>()
    days.forEach { day ->
        val key = start(day.date)
        val bucket = out[key]
        out[key] = if (bucket == null) ActivityBucket(day.date, day.date, day.ms, day.plays)
        else bucket.copy(to = day.date, ms = bucket.ms + day.ms, plays = bucket.plays + day.plays)
    }
    return out.values.toList()
}
