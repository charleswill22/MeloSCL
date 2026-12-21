/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.stats

import android.content.Context
import java.io.File

/** The one [ListeningStatsStore] of the app, shared by the player that fills it and the screens that read it. */
object ListeningStats {
    @Volatile private var instance: ListeningStatsStore? = null

    fun store(context: Context): ListeningStatsStore = instance ?: synchronized(this) {
        instance ?: ListeningStatsStore(File(context.applicationContext.filesDir, "listening-stats")).also { instance = it }
    }

    /** Pictures and genres of the artists listened to, kept beside the stats. */
    fun artistFacts(context: Context): ArtistFacts =
        ArtistFactsHolder.get(File(context.applicationContext.filesDir, "listening-stats-facts/artist-facts.json"))
}

private object ArtistFactsHolder {
    @Volatile private var instance: ArtistFacts? = null
    fun get(file: File): ArtistFacts = instance ?: synchronized(this) { instance ?: ArtistFacts(file).also { instance = it } }
}
