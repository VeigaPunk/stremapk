package dev.veigapunk.stremapk.server

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class StreamProtocolTest {
    @Test fun byteRanges() {
        assertNull(byteRange(null, 10))
        assertEquals(0L..0, byteRange("bytes=0-0", 10))
        assertEquals(6L..9, byteRange("bytes=6-", 10))
        assertEquals(6L..9, byteRange("bytes=6-999", 10))
        assertEquals(8L..9, byteRange("bytes=-2", 10))
        assertEquals(0L..9, byteRange("Bytes=-200", 10))
        assertEquals(4_500_000_000L..4_999_999_999L, byteRange("bytes=4500000000-", 5_000_000_000))
        // A last-byte-pos past the end (even one that overflows a Long) means "to the end".
        assertEquals(2L..9, byteRange("bytes=2-99999999999999999999", 10))
    }
    @Test fun ignoresUnknownUnitsAndMultipleRanges() {
        // RFC 9110 §14.2: an unknown unit MUST be ignored; a multi-range set may be served whole.
        assertNull(byteRange("items=0-1", 10))
        assertNull(byteRange("bytes=0-1,4-5", 10))
    }
    @Test fun rejectsUnsatisfiableRanges() {
        for (header in listOf("bytes=2-1", "bytes=10-", "bytes=-0", "bytes=-", "bytes=+1-", "bytes=9223372036854775808-")) {
            val failure = assertThrows(HttpFailure::class.java) { byteRange(header, 10) }
            assertEquals(416, failure.code)
            assertEquals("bytes */10", failure.contentRange)
        }
        assertEquals("bytes */0", assertThrows(HttpFailure::class.java) { byteRange("bytes=0-0", 0) }.contentRange)
    }
    private val hash = "A4".repeat(20)
    @Test fun readsRepeatedQueryAndIgnoresDisplayName() {
        val uri = URI("/$hash/-1/display%20name.mp4?tr=tracker%3Ahttps%3A%2F%2Fexample.org%2Fa%3Fx%3D1%26y%3D2&tr=udp://t.example:123/announce&tr=dht:$hash&f=Episode+2&f=1080p")
        assertEquals(TorrentPath(hash.lowercase(), -1, listOf("https://example.org/a?x=1&y=2", "udp://t.example:123/announce"), listOf("Episode 2", "1080p")), parseTorrentPath(uri))
        assertEquals(0, parseTorrentPath(URI("/$hash/0")).index)
    }
    @Test fun trackerlessCoreUrlMayEndWithQuestionMark() {
        assertEquals(TorrentPath(hash.lowercase(), 2, emptyList(), emptyList()), parseTorrentPath(URI("/$hash/2?")))
    }
    @Test fun localAddonIsAnEmptyValidAddon() {
        val manifest = localAddonResponse("/local-addon/manifest.json")!!
        assertTrue(manifest.contains("\"id\":\"org.stremio.local\""))
        assertTrue(manifest.contains("\"version\":\"1.10.0\""))
        assertEquals("""{"streams":[]}""", localAddonResponse("/local-addon/stream/movie/tt1727587.json"))
        assertEquals("""{"streams":[]}""", localAddonResponse("/local-addon/stream/series/tt0944947:1:2.json"))
        assertNull(localAddonResponse("/local-addon/meta/other/bt:abc.json"))
        assertNull(localAddonResponse("/local-addon/stream/movie/../../settings.json"))
        assertNull(localAddonResponse("/local-addon/"))
    }
    @Test fun rejectsBadStreamPaths() {
        for (path in listOf("/wrong/0", "/$hash/-2", "/$hash/0/name/extra", "/$hash/2147483648", "/$hash/%2e%2e", "/$hash/", "/$hash/x", "/${hash}00/0")) {
            assertThrows(HttpFailure::class.java) { parseTorrentPath(URI(path)) }
        }
    }
    @Test fun malformedPercentEncodingIsABadRequest() {
        for (target in listOf("/$hash/0?tr=%zz", "/$hash/0?f=%E")) {
            assertEquals(400, assertThrows(HttpFailure::class.java) { parseRequestHead("GET $target HTTP/1.1") }.code)
        }
    }
    @Test fun statisticsPathNeverStreams() {
        // stremio-core GetStatistics asks /{hash}/{idx}/stats.json; it must not start a download.
        assertEquals(404, assertThrows(HttpFailure::class.java) { parseTorrentPath(URI("/$hash/0/stats.json")) }.code)
    }
    @Test fun acceptsBase32InfoHash() {
        // Base32 of 20 bytes 0x00..0x13, as some magnet links carry it.
        val base32 = "AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQT"
        assertEquals("000102030405060708090a0b0c0d0e0f10111213", parseTorrentPath(URI("/$base32/1")).hash)
        assertEquals(hexInfoHash(base32), parseTorrentPath(URI("/${base32.lowercase()}/1")).hash)
    }
    @Test fun choosesLargestMatchingFileAndPreservesIndex() {
        val paths = listOf("sample.mkv", "Series.S02E03.1080p.mkv", "series.s02e03.720p.mkv", "other.mkv")
        val sizes = listOf(30L, 200L, 100L, 400L)
        fun choose(index: Int, includes: List<String>) = chooseFile(paths.size, index) {
            if (matchesFilename(paths[it], includes)) sizes[it] else -1L
        }
        assertEquals(3, choose(-1, emptyList()))
        assertEquals(1, choose(-1, listOf("series", "s02e03")))
        assertEquals(2, choose(-1, listOf("S02E03", "720p")))
        assertEquals(0, choose(0, emptyList()))
        assertThrows(HttpFailure::class.java) { choose(1, listOf("720p")) }
        assertThrows(HttpFailure::class.java) { choose(-1, listOf("absent")) }
        assertThrows(HttpFailure::class.java) { choose(5, emptyList()) }
        assertEquals(1, chooseFile(3, -1) { if (it == 0) -1 else 0 })
    }
    @Test fun mimeUsesActualFileExtension() {
        assertEquals("video/x-matroska", mediaType("Episode.MKV"))
        assertEquals("video/mp4", mediaType("multi.dot.mp4"))
        assertEquals("video/mp2t", mediaType("film.m2ts"))
        assertEquals("audio/flac", mediaType("sound.flac"))
        assertEquals("application/octet-stream", mediaType("README"))
    }
    @Test fun statusLinesMatchTheirCodes() {
        assertEquals("Forbidden", statusText(403))
        assertEquals("Length Required", statusText(411))
        assertEquals("Content Too Large", statusText(413))
        assertEquals("Service Unavailable", statusText(503))
    }
    @Test fun evictsLeastRecentlyUsedIdleTorrentsToFitTheBudget() {
        val lru = listOf(Triple("a", true, 500L), Triple("b", false, 900L), Triple("c", true, 300L), Triple("d", true, 100L))
        assertEquals(emptyList<String>(), evictionOrder(lru, null))
        assertEquals(listOf("a", "c"), evictionOrder(lru, 1_000L))
        assertEquals(emptyList<String>(), evictionOrder(lru, 2_000L))
        // "No caching": every idle torrent goes, the one being streamed stays.
        assertEquals(listOf("a", "c", "d"), evictionOrder(lru, 0L))
    }
}
