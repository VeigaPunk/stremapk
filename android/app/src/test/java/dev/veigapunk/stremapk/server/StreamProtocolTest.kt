package dev.veigapunk.stremapk.server

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class StreamProtocolTest {
    @Test fun byteRanges() {
        assertEquals(0L..9, byteRange(null, 10))
        assertTrue(byteRange(null, 0).isEmpty())
        assertEquals(0L..0, byteRange("bytes=0-0", 10))
        assertEquals(6L..9, byteRange("bytes=6-", 10))
        assertEquals(6L..9, byteRange("bytes=6-999", 10))
        assertEquals(8L..9, byteRange("bytes=-2", 10))
        assertEquals(0L..9, byteRange("Bytes=-200", 10))
        assertEquals(4_500_000_000L..4_999_999_999L, byteRange("bytes=4500000000-", 5_000_000_000))
    }
    @Test fun rejectsUnsatisfiableOrMultipleRanges() {
        for (header in listOf("bytes=2-1", "bytes=10-", "bytes=-0", "bytes=-", "bytes=0-1,4-5", "items=0-1", "bytes=+1-", "bytes=9223372036854775808-")) {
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
    @Test fun rejectsBadStreamPaths() {
        for (path in listOf("/wrong/0", "/$hash/-2", "/$hash/0/name/extra", "/$hash/2147483648", "/$hash/%2e%2e", "/$hash/")) {
            assertThrows(HttpFailure::class.java) { parseTorrentPath(URI(path)) }
        }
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
}
