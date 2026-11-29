package dev.veigapunk.stremapk.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginHeadersTest {
    private val headers = mapOf("Referer" to "https://site.example/")
    private val stream = "https://cdn.example/hls/master?id=7"
    private val scope = OriginHeaders(stream, headers, subtitleUrls = listOf("https://cdn.example/subs/en.srt"))

    @Test
    fun streamOriginGetsHeadersIncludingSegments() {
        assertEquals(headers, scope.forHop(listOf(stream)))
        assertEquals(headers, scope.forHop(listOf("https://cdn.example/hls/seg-001.ts")))
        assertEquals(headers, scope.forHop(listOf("https://CDN.example:443/hls/720p.m3u8")))
    }

    @Test
    fun otherOriginsGetNothing() {
        assertTrue(scope.forHop(listOf("https://other.example/hls/seg-001.ts")).isEmpty())
        assertTrue(scope.forHop(listOf("http://cdn.example/hls/seg-001.ts")).isEmpty())
        assertTrue(scope.forHop(listOf("https://cdn.example:8443/hls/seg-001.ts")).isEmpty())
        assertTrue(scope.forHop(listOf("https://sub.cdn.example/x")).isEmpty())
    }

    @Test
    fun redirectAwayStopsTheHeadersForTheRestOfTheChain() {
        assertEquals(headers, scope.forHop(listOf(stream, "https://cdn.example/moved")))
        assertTrue(scope.forHop(listOf(stream, "https://mirror.example/file")).isEmpty())
        assertTrue(scope.forHop(listOf(stream, "https://mirror.example/file", "https://cdn.example/back")).isEmpty())
        assertTrue(scope.forHop(listOf("https://other.example/x", "https://cdn.example/x")).isEmpty())
    }

    @Test
    fun subtitleFilesNeverGetThemEvenOnTheStreamOrigin() {
        assertTrue(scope.forHop(listOf("https://cdn.example/subs/en.srt")).isEmpty())
    }

    @Test
    fun localServerAndLoopbackStreamsNeverGetThem() {
        val local = OriginHeaders("http://127.0.0.1:11470/${"ab".repeat(20)}/0", headers)
        assertFalse(local.active)
        assertTrue(local.forHop(listOf("http://127.0.0.1:11470/${"ab".repeat(20)}/0")).isEmpty())
        assertFalse(OriginHeaders("http://localhost:8080/live", headers).active)
        assertFalse(OriginHeaders("http://[::1]:8080/live", headers).active)
        assertTrue(scope.forHop(listOf(stream, "http://127.0.0.1:11470/x")).isEmpty())
    }

    @Test
    fun noHeadersOrNoUsableUrlMeansInactive() {
        assertFalse(OriginHeaders(stream, emptyMap()).active)
        assertFalse(OriginHeaders("not a url", headers).active)
        assertFalse(OriginHeaders("ftp://cdn.example/file", headers).active)
        assertTrue(scope.active)
    }

    @Test
    fun originNormalisesCaseAndDefaultPorts() {
        assertEquals(Origin("https", "a.example", 443), Origin.of("HTTPS://A.example/x"))
        assertEquals(Origin("http", "a.example", 80), Origin.of("http://a.example:80/x"))
        assertEquals(null, Origin.of("magnet:?xt=urn:btih:abc"))
    }
}
