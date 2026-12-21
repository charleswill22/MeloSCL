/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.stats

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** One slice of listening: how long a track played, and whether that slice completed a counted play. */
data class ListenCredit(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artwork: String?,
    val ms: Long,
    val countsAsPlay: Boolean,
    val newSession: Boolean,
    val atMillis: Long,
)

/** One track's totals inside a day. */
class TrackTotals(
    val id: String,
    var title: String,
    var artist: String,
    var album: String,
    var artwork: String?,
    var ms: Long = 0,
    var plays: Int = 0,
)

/** An artist's or album's totals inside a day; [sub] is the album's artist. */
class NameTotals(
    val name: String,
    var sub: String?,
    var artwork: String?,
    var ms: Long = 0,
    var plays: Int = 0,
)

/** Everything listened to on one calendar day of the device's time zone. */
class DayStats(val date: LocalDate) {
    var ms = 0L
    var plays = 0
    var sessions = 0
    val hours = LongArray(24)
    val tracks = LinkedHashMap<String, TrackTotals>()
    val artists = LinkedHashMap<String, NameTotals>()
    val albums = LinkedHashMap<String, NameTotals>()

    internal fun add(credit: ListenCredit, hour: Int) {
        ms += credit.ms
        hours[hour] += credit.ms
        if (credit.countsAsPlay) plays++
        if (credit.newSession) sessions++
        val track = tracks.getOrPut(credit.trackId) {
            TrackTotals(credit.trackId, credit.title, credit.artist, credit.album, credit.artwork)
        }
        track.ms += credit.ms
        if (credit.countsAsPlay) track.plays++
        if (track.artwork == null) track.artwork = credit.artwork
        val lead = leadArtist(credit.artist)
        if (lead.isNotEmpty()) {
            val artist = artists.getOrPut(lead.lowercase()) { NameTotals(lead, null, credit.artwork) }
            artist.ms += credit.ms
            if (credit.countsAsPlay) artist.plays++
        }
        if (credit.album.isNotBlank()) {
            val album = albums.getOrPut(albumKey(credit.album, lead)) { NameTotals(credit.album, lead.ifEmpty { null }, credit.artwork) }
            album.ms += credit.ms
            if (credit.countsAsPlay) album.plays++
            if (album.artwork == null) album.artwork = credit.artwork
        }
    }

    internal fun toJson(): JSONObject = JSONObject().put("ms", ms).put("plays", plays).put("sessions", sessions)
        .put("hours", JSONArray(hours.toList()))
        .put("tracks", JSONArray(tracks.values.map {
            JSONArray(listOf(it.id, it.title, it.artist, it.album, it.artwork ?: "", it.ms, it.plays))
        }))
        .put("artists", JSONArray(artists.values.map { JSONArray(listOf(it.name, it.artwork ?: "", it.ms, it.plays)) }))
        .put("albums", JSONArray(albums.values.map { JSONArray(listOf(it.name, it.sub ?: "", it.artwork ?: "", it.ms, it.plays)) }))

    internal companion object {
        fun fromJson(date: LocalDate, json: JSONObject): DayStats = DayStats(date).also { day ->
            day.ms = json.optLong("ms")
            day.plays = json.optInt("plays")
            day.sessions = json.optInt("sessions")
            json.optJSONArray("hours")?.let { for (i in 0 until minOf(24, it.length())) day.hours[i] = it.optLong(i) }
            json.optJSONArray("tracks")?.forEachArray { a ->
                val id = a.optString(0)
                if (id.isNotEmpty()) day.tracks[id] = TrackTotals(id, a.optString(1), a.optString(2), a.optString(3), a.optString(4).ifEmpty { null }, a.optLong(5), a.optInt(6))
            }
            json.optJSONArray("artists")?.forEachArray { a ->
                val name = a.optString(0)
                if (name.isNotEmpty()) day.artists[name.lowercase()] = NameTotals(name, null, a.optString(1).ifEmpty { null }, a.optLong(2), a.optInt(3))
            }
            json.optJSONArray("albums")?.forEachArray { a ->
                val name = a.optString(0)
                val sub = a.optString(1)
                if (name.isNotEmpty()) day.albums[albumKey(name, sub)] = NameTotals(name, sub.ifEmpty { null }, a.optString(2).ifEmpty { null }, a.optLong(3), a.optInt(4))
            }
        }

        private fun JSONArray.forEachArray(block: (JSONArray) -> Unit) {
            for (i in 0 until length()) optJSONArray(i)?.let(block)
        }
    }
}

private val CREDIT_SEPARATOR = Regex("""\s*,\s*|\s+&\s+|\s+＆\s+|\s*[•·]\s*|\s+feat\.?\s+|\s+ft\.?\s+|\s+x\s+""", RegexOption.IGNORE_CASE)

/** The artist a play is filed under: the first one named, so "A & B" is a play of A and not of a third artist. */
internal fun leadArtist(credit: String): String = credit.split(CREDIT_SEPARATOR, limit = 2).first().trim()

private fun albumKey(album: String, artist: String) = album.trim().lowercase() + "\u001f" + artist.trim().lowercase()

/**
 * Listening on this device, one JSON file per calendar month (`listening-stats/YYYY-MM.json`), each holding a
 * record per day. Totals are added on the way in, so a screen sums a few finished records instead of reading
 * every play. Months follow the device's time zone at the moment of the play; a record is never moved afterwards.
 * Nothing leaves the device.
 */
class ListeningStatsStore(
    private val directory: File,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val lock = Any()
    private var open: YearMonth? = null
    private var openDays = HashMap<LocalDate, DayStats>()
    private var dirty = false

    /** Adds a credit to the day it happened on. */
    fun record(credit: ListenCredit) {
        if (credit.trackId.isBlank() || (credit.ms <= 0 && !credit.countsAsPlay)) return
        val at = Instant.ofEpochMilli(credit.atMillis).atZone(zone())
        val date = at.toLocalDate()
        synchronized(lock) {
            val days = daysOfOpenMonth(YearMonth.from(date))
            days.getOrPut(date) { DayStats(date) }.add(credit, at.hour)
            dirty = true
        }
    }

    /** Writes what changed since the last call. Cheap when nothing did. */
    fun flush() {
        synchronized(lock) {
            val month = open ?: return
            if (!dirty) return
            dirty = false
            write(month, openDays)
        }
    }

    /** The days with listening in [from]..[to], oldest first. */
    fun days(from: LocalDate, to: LocalDate): List<DayStats> {
        if (to.isBefore(from)) return emptyList()
        val out = ArrayList<DayStats>()
        var month = YearMonth.from(from)
        val last = YearMonth.from(to)
        while (!month.isAfter(last)) {
            val days = synchronized(lock) { if (month == open) HashMap(openDays) else null } ?: read(month)
            days.values.filterTo(out) { !it.date.isBefore(from) && !it.date.isAfter(to) }
            month = month.plusMonths(1)
        }
        return out.sortedBy { it.date }
    }

    /** The first day with any listening, or null while there is none. */
    fun firstDay(): LocalDate? {
        val months = (files().mapNotNull(::monthOf) + listOfNotNull(synchronized(lock) { open })).distinct().sorted()
        for (month in months) {
            val days = synchronized(lock) { if (month == open) HashMap(openDays) else null } ?: read(month)
            days.keys.minOrNull()?.let { return it }
        }
        return null
    }

    /** Removes every record. */
    fun clear() {
        synchronized(lock) {
            open = null; openDays = HashMap(); dirty = false
            files().forEach { it.delete() }
        }
    }

    private fun daysOfOpenMonth(month: YearMonth): HashMap<LocalDate, DayStats> {
        if (open != month) {
            if (dirty) open?.let { write(it, openDays) }
            open = month
            openDays = read(month)
            dirty = false
        }
        return openDays
    }

    private fun files(): List<File> = directory.listFiles { f -> f.name.endsWith(".json") }?.toList().orEmpty()

    private fun monthOf(file: File): YearMonth? = runCatching { YearMonth.parse(file.name.removeSuffix(".json")) }.getOrNull()

    private fun fileOf(month: YearMonth) = File(directory, "$month.json")

    private fun read(month: YearMonth): HashMap<LocalDate, DayStats> {
        val out = HashMap<LocalDate, DayStats>()
        val file = fileOf(month)
        if (!file.exists()) return out
        runCatching {
            val days = JSONObject(file.readText()).optJSONObject("days") ?: return out
            days.keys().forEach { key ->
                val date = runCatching { LocalDate.parse(key) }.getOrNull() ?: return@forEach
                days.optJSONObject(key)?.let { out[date] = DayStats.fromJson(date, it) }
            }
        }
        return out
    }

    private fun monthJson(month: YearMonth, days: Map<LocalDate, DayStats>): JSONObject =
        JSONObject().put("version", 1).put("month", month.toString())
            .put("days", JSONObject().also { o -> days.forEach { (date, day) -> o.put(date.toString(), day.toJson()) } })

    private fun write(month: YearMonth, days: Map<LocalDate, DayStats>) {
        runCatching {
            directory.mkdirs()
            val temporary = File(directory, "$month.json.tmp")
            temporary.writeText(monthJson(month, days).toString())
            val target = fileOf(month)
            if (!temporary.renameTo(target)) { target.delete(); temporary.renameTo(target) }
        }
    }

    /** Every recorded month, for a backup. Call it off the main thread. */
    fun exportJson(): JSONObject {
        flush()
        val out = JSONObject()
        val months = (files().mapNotNull(::monthOf) + listOfNotNull(synchronized(lock) { open })).distinct().sorted()
        months.forEach { month ->
            val days = synchronized(lock) { if (month == open) HashMap(openDays) else null } ?: read(month)
            if (days.isNotEmpty()) out.put(month.toString(), monthJson(month, days))
        }
        return out
    }

    /** Makes the months of a backup's [exportJson] the whole record. Months that do not read are left out. */
    fun replaceAll(json: JSONObject) {
        clear()
        synchronized(lock) {
            json.keys().forEach { key ->
                val month = runCatching { YearMonth.parse(key) }.getOrNull() ?: return@forEach
                val days = json.optJSONObject(key)?.optJSONObject("days") ?: return@forEach
                val parsed = HashMap<LocalDate, DayStats>()
                days.keys().forEach { dayKey ->
                    val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return@forEach
                    if (YearMonth.from(date) != month) return@forEach
                    days.optJSONObject(dayKey)?.let { parsed[date] = DayStats.fromJson(date, it) }
                }
                if (parsed.isNotEmpty()) write(month, parsed)
            }
        }
    }
}
