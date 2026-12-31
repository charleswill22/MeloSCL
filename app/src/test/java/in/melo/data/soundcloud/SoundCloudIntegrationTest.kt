/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import `in`.melo.data.MusicSource
import `in`.melo.data.musicSourceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundCloudIntegrationTest {

    @Test
    fun extractsClientIdFromHydrationHtml() {
        val html = """<script>window.__sc_hydration = [{"hydratable":"apiClient","data":{"id":"A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6","isConsumer":true}}];</script>"""
        assertEquals("A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6", SoundCloudClient.extractClientIdFromHydration(html))
    }

    @Test
    fun extractsClientIdFromJsBundleFallback() {
        val js = """var e={client_id:"Z9y8X7w6V5u4T3s2R1q0P9o8N7m6L5k4",env:"prod"};"""
        assertEquals("Z9y8X7w6V5u4T3s2R1q0P9o8N7m6L5k4", SoundCloudClient.extractClientIdFromJs(js))
    }

    @Test
    fun extractsMobileClientIdAndVersions() {
        val mobileHtml = """<script id="__NEXT_DATA__">{"props":{"clientId":"KKzJxmw11tYpCs6T24P4uUYhqmjalG6M","buildVersion":"1796671152"}}</script>"""
        assertEquals("KKzJxmw11tYpCs6T24P4uUYhqmjalG6M", SoundCloudClient.extractMobileClientId(mobileHtml))
        assertEquals("1796671152", SoundCloudClient.extractMobileBuildVersion(mobileHtml))

        val desktopHtml = """<script>window.__sc_version="1796661248"</script>"""
        assertEquals("1796661248", SoundCloudClient.extractDesktopAppVersion(desktopHtml))

        val url = SoundCloudClient.appendClientParams(
            "https://api-v2.soundcloud.com/users/1/track_likes/2",
            SoundCloudClient.ClientProfile("KKzJxmw11tYpCs6T24P4uUYhqmjalG6M", "1796671152", isMobile = true),
        )
        assertEquals(
            "https://api-v2.soundcloud.com/users/1/track_likes/2?client_id=KKzJxmw11tYpCs6T24P4uUYhqmjalG6M&app_version=1796671152&app_locale=en",
            url,
        )
    }

    @Test
    fun detectsGoPlusConsumerHighTierSubscription() {
        val (isGoPlus, label) = SoundCloudAccount.detectGoPlusProduct("consumer-high-tier", "")
        assertTrue(isGoPlus)
        assertEquals("SoundCloud Go+", label)
    }

    @Test
    fun normalizesOAuthTokenFromRawAndHeader() {
        assertEquals("2-298612-102030-ValidToken9999", SoundCloudAccount.normalizeOAuthToken("OAuth 2-298612-102030-ValidToken9999"))
        assertNull(SoundCloudAccount.normalizeOAuthToken("   "))
    }

    @Test
    fun validatesSoundCloudUrlsAndRewritesArtwork() {
        assertTrue(SoundCloudUris.isSoundCloudUrl("https://soundcloud.com/artist/track"))
        assertTrue(SoundCloudUris.isSoundCloudUrl("https://on.soundcloud.com/abc123"))
        assertFalse(SoundCloudUris.isSoundCloudUrl("http://soundcloud.com/artist/track"))
        assertFalse(SoundCloudUris.isSoundCloudUrl("https://evil.example.com/soundcloud.com"))
        assertEquals(
            "https://i1.sndcdn.com/artworks-123-t500x500.jpg",
            SoundCloudUris.artworkUrl("https://i1.sndcdn.com/artworks-123-large.jpg", large = true),
        )
    }

    @Test
    fun ranksTranscodingsRejectingDrmAndSnippedPreviews() {
        val list = listOf(
            SoundCloudTranscoding("https://api-v2.soundcloud.com/media/1/stream/hls", "aac_256k", "hq", snipped = false, protocol = "ctr-encrypted-hls"),
            SoundCloudTranscoding("https://api-v2.soundcloud.com/media/2/preview/mp3", "mp3_0_0", "sq", snipped = true, protocol = "progressive"),
            SoundCloudTranscoding("https://api-v2.soundcloud.com/media/3/stream/hls", "opus_0_0", "sq", snipped = false, protocol = "hls"),
            SoundCloudTranscoding("https://api-v2.soundcloud.com/media/4/stream/progressive", "mp3_0_1", "sq", snipped = false, protocol = "progressive"),
            SoundCloudTranscoding("https://api-v2.soundcloud.com/media/5/stream/encrypted-hls", "aac_256k", "hq", snipped = false, protocol = "encrypted-hls"),
        )
        val freeRanked = SoundCloudStreamResolver.rankTranscodings(list, preferHq = false, preferProgressive = true)
        assertEquals(3, freeRanked.size)
        assertEquals("mp3_0_1", freeRanked.first().preset)

        val hqRanked = SoundCloudStreamResolver.rankTranscodings(list, preferHq = true, preferProgressive = true)
        assertEquals("aac_256k", hqRanked.first().preset)
        assertEquals("encrypted-hls", hqRanked.first().protocol)
    }

    @Test
    fun identifiesSoundCloudMusicSource() {
        assertEquals(MusicSource.SoundCloud, musicSourceOf("sc:track:123456"))
        assertEquals(MusicSource.SoundCloud, musicSourceOf("sc:playlist:999"))
        assertEquals(MusicSource.SoundCloud, musicSourceOf("sc:user:42"))
        assertEquals(MusicSource.SoundCloud, musicSourceOf(SC_LIKES_ID))
    }

    @Test
    fun mergesHybridLocalAndRemoteSoundCloudLikes() {
        SoundCloudLocalLikesStore.clearInMemoryForTest()
        val remoteA = `in`.melo.data.Music("sc:track:1", "Track A", "Artist A", `in`.melo.data.MusicKind.Track)
        val remoteB = `in`.melo.data.Music("sc:track:2", "Track B", "Artist B", `in`.melo.data.MusicKind.Track)
        val localC = `in`.melo.data.Music("sc:track:3", "Track C", "Artist C", `in`.melo.data.MusicKind.Track)

        SoundCloudLocalLikesStore.like(localC)
        SoundCloudLocalLikesStore.unlike(remoteA.id)

        val merged = SoundCloudLocalLikesStore.mergeWithRemote(listOf(remoteA, remoteB))
        assertEquals(listOf("sc:track:3", "sc:track:2"), merged.map { it.id })

        // Re-liking a previously unliked remote track restores it at the top.
        SoundCloudLocalLikesStore.like(remoteA)
        val restored = SoundCloudLocalLikesStore.mergeWithRemote(listOf(remoteA, remoteB))
        assertEquals(listOf("sc:track:1", "sc:track:3", "sc:track:2"), restored.map { it.id })
        SoundCloudLocalLikesStore.clearInMemoryForTest()
    }

    @Test
    fun parsesOAuthRefreshTokenResponse() {
        val json = """{"access_token":"2-298612-102030-NewAccessToken99","refresh_token":"rt_rotated_token_12345","expires_in":3600}"""
        val parsed = SoundCloudClient.parseRefreshTokenResponse(json)
        assertEquals("2-298612-102030-NewAccessToken99", parsed?.first)
        assertEquals("rt_rotated_token_12345", parsed?.second)
        assertNull(SoundCloudClient.parseRefreshTokenResponse("""{"error":"invalid_grant"}"""))
    }

    @Test
    fun supportsSoundCloudInChangeSourcePicker() {
        assertTrue(`in`.melo.data.sources.SourcePicks.canChange("sc:track:987654"))
        val track = `in`.melo.data.Music("sc:track:987654", "Lost Edit", "GABSS", `in`.melo.data.MusicKind.Track, durationMs = 240_000)
        val row = `in`.melo.data.sources.SourceSearch.soundCloudRowOf(track)!!
        assertTrue(row.pick.isSoundCloud)
        assertEquals(987654L, row.pick.soundCloudTrackId)
        assertEquals("SoundCloud", row.pick.sourceName)
        assertEquals(240, row.pick.durationSec)
    }
}
