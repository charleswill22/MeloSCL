/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.rpc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkCacheTest {
    @Test fun aHitIsNotFetchedAgain(): Unit = runBlocking {
        val cache = ArtworkCache()
        var fetches = 0
        repeat(3) { assertEquals("mp:a", cache.getOrFetch("a") { fetches++; "mp:a" }) }
        assertEquals(1, fetches)
    }

    @Test fun aFailureIsRememberedForAWhile(): Unit = runBlocking {
        var now = 0L
        val cache = ArtworkCache(failureTtlMs = 1_000, clock = { now })
        var fetches = 0
        repeat(3) { assertNull(cache.getOrFetch("a") { fetches++; null }) }
        assertEquals("every push for the track asked Discord again", 1, fetches)
        now = 2_000
        assertEquals("mp:a", cache.getOrFetch("a") { fetches++; "mp:a" })
        assertEquals(2, fetches)
    }

    @Test fun theCacheIsBounded(): Unit = runBlocking {
        val cache = ArtworkCache(capacity = 2)
        var fetches = 0
        for (key in listOf("a", "b", "c", "a")) cache.getOrFetch(key) { fetches++; "mp:$key" }
        assertEquals("the oldest entry should have gone", 4, fetches)
    }

    @Test fun aCancellationIsNotCachedAsAFailure(): Unit = runBlocking {
        val cache = ArtworkCache()
        val thrown = runCatching { cache.getOrFetch("a") { throw CancellationException("replaced") } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertEquals("mp:a", cache.getOrFetch("a") { "mp:a" })
    }

    @Test fun aFailedMirrorSendsNoImageRatherThanABrokenOne(): Unit = runBlocking {
        val image = RpcImage.ExternalImage("https://i.ytimg.com/vi/x/hq.jpg", fallbackDiscordAsset = null, cache = ArtworkCache())
        assertNull(image.resolveImage { null })
    }

    @Test fun theRequestBodyEscapesTheUrl() {
        val url = "https://example.com/a\"b\\c.jpg"
        val body = Json.parseToJsonElement(externalAssetRequestBody(url)).jsonObject
        assertEquals(url, body["urls"]!!.jsonArray.single().jsonPrimitive.content)
    }
}
