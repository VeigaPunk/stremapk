package dev.veigapunk.stremapk.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamTypeTest {
    @Test
    fun contentTypeHints() {
        assertEquals(StreamType.HLS, StreamType.fromContentType("application/vnd.apple.mpegurl"))
        assertEquals(StreamType.HLS, StreamType.fromContentType("Application/X-MpegURL; charset=UTF-8"))
        assertEquals(StreamType.HLS, StreamType.fromContentType("audio/mpegurl"))
        assertEquals(StreamType.DASH, StreamType.fromContentType("application/dash+xml"))
        assertNull(StreamType.fromContentType("video/mp4"))
        assertNull(StreamType.fromContentType(""))
        assertNull(StreamType.fromContentType(null))
    }

    @Test
    fun urlInference() {
        assertEquals(StreamType.HLS, StreamType.fromUrl("https://a.example/live/master.m3u8?token=x"))
        assertEquals(StreamType.HLS, StreamType.fromUrl("https://a.example/LIVE/INDEX.M3U8"))
        assertEquals(StreamType.DASH, StreamType.fromUrl("https://a.example/vod/manifest.mpd#t=10"))
        assertEquals(StreamType.HLS, StreamType.fromUrl("https://a.example/play?id=1&format=m3u8"))
        assertEquals(StreamType.DASH, StreamType.fromUrl("https://a.example/play?type=dash"))
        assertEquals(StreamType.HLS, StreamType.fromUrl("https://a.example/v.ism/Manifest(format=m3u8-aapl)"))
        assertEquals(StreamType.HLS, StreamType.fromUrl("https://a.example/a b/list.m3u8"))
    }

    @Test
    fun progressiveAndAmbiguousUrlsAreLeftToMedia3() {
        assertNull(StreamType.fromUrl("https://a.example/movie.mkv"))
        assertNull(StreamType.fromUrl("https://a.example/play/123"))
        assertNull(StreamType.fromUrl("https://a.example/file.mp4?name=list.m3u8"))
        assertNull(StreamType.fromUrl("http://127.0.0.1:11470/${"ab".repeat(20)}/0"))
    }

    @Test
    fun retryAfterUnrecognizedBytes() {
        assertEquals(StreamType.HLS, StreamType.afterUnrecognized("application/vnd.apple.mpegurl"))
        assertEquals(StreamType.DASH, StreamType.afterUnrecognized("application/dash+xml"))
        assertEquals(StreamType.DASH, StreamType.afterUnrecognized("text/xml"))
        assertEquals(StreamType.DASH, StreamType.afterUnrecognized("application/xml; charset=utf-8"))
        assertEquals(StreamType.HLS, StreamType.afterUnrecognized("text/plain"))
        assertEquals(StreamType.HLS, StreamType.afterUnrecognized("application/octet-stream"))
        assertEquals(StreamType.HLS, StreamType.afterUnrecognized(null))
        assertNull(StreamType.afterUnrecognized("video/mp4"))
        // Some hosts label playlists text/html; a real HTML page then fails as a playlist.
        assertEquals(StreamType.HLS, StreamType.afterUnrecognized("text/html"))
    }
}
