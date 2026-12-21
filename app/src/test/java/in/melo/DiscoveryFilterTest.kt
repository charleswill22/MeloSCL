/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo

import `in`.melo.data.model.SearchFilterType
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryFilterTest {
    @Test fun videosFallBackToAllWhenTheSourceHasNoVideos() {
        val videos = Discovery(filter = SearchFilterType.VIDEOS)
        assertEquals(SearchFilterType.VIDEOS, videos.activeFilter)
        assertEquals(SearchFilterType.VIDEOS, videos.copy(source = SearchSource.YouTubeMusic).activeFilter)
        assertEquals(SearchFilterType.ALL, videos.copy(source = SearchSource.Local).activeFilter)
        assertEquals(SearchFilterType.ALL, videos.copy(source = SearchSource.Spotify, spotifyEnabled = true).activeFilter)
        // Spotify picked but signed out searches everything, YouTube included.
        assertEquals(SearchFilterType.VIDEOS, videos.copy(source = SearchSource.Spotify).activeFilter)
    }

    @Test fun otherTabsStayAsPicked() {
        val songs = Discovery(filter = SearchFilterType.SONGS, source = SearchSource.Local)
        assertEquals(SearchFilterType.SONGS, songs.activeFilter)
    }
}
