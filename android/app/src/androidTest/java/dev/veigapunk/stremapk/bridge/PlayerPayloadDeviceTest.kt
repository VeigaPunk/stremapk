package dev.veigapunk.stremapk.bridge

import junit.framework.TestCase
import org.json.JSONArray
import org.json.JSONObject

/** org.json is an Android framework class, so payload parsing is tested on the device. */
class PlayerPayloadDeviceTest : TestCase() {
    private fun payload(subtitles: Int = 1, trackers: Int = 1): JSONObject = JSONObject()
        .put("url", "http://127.0.0.1:11470/${"ab".repeat(20)}/0?tr=udp%3A%2F%2Ft.example%3A1")
        .put("title", "Sintel")
        .put("startPositionMs", 12_000)
        .put("isTorrent", true)
        .put("fileIdx", 0)
        .put("trackers", JSONArray((0 until trackers).map { "udp://t$it.example:1/announce" }))
        .put("subtitles", JSONArray((0 until subtitles).map { JSONObject().put("url", "https://subs.example/$it.srt").put("lang", "eng") }))
        .put("audioLanguage", "eng")

    fun testNormalizedFormRoundTrips() {
        val parsed = PlayerPayload.parse(payload().toString()).getOrThrow()
        assertEquals(parsed, PlayerPayload.parse(parsed.toJson()).getOrThrow())
        assertEquals(12_000L, parsed.startPositionMs)
        assertEquals(0, parsed.fileIdx)
    }

    fun testListsAreCappedSoTheIntentStaysSmall() {
        val parsed = PlayerPayload.parse(payload(subtitles = 5_000, trackers = 500).toString()).getOrThrow()
        assertEquals(PlayerPayload.MAX_SUBTITLES, parsed.subtitles.size)
        assertEquals(PlayerPayload.MAX_TRACKERS, parsed.trackers.size)
        assertTrue(parsed.toJson().length < 64 * 1024)
    }

    fun testOversizedOrHostileInputIsRejected() {
        val subs = JSONArray((0 until 200).map {
            JSONObject().put("url", "https://subs.example/" + "a".repeat(4000) + "/$it.srt").put("lang", "eng")
        })
        val trackers = JSONArray((0 until 64).map { "udp://tracker$it.example/" + "t".repeat(4000) })
        val huge = payload().put("title", "x".repeat(10_000)).put("subtitles", subs).put("trackers", trackers)
        val fitted = PlayerPayload.parse(huge.toString()).getOrThrow()
        assertTrue(fitted.toJson().length <= PlayerPayload.MAX_JSON_CHARS)
        assertEquals(payload().getString("url"), fitted.url)
        assertTrue(fitted.subtitles.isNotEmpty())

        // The one in the profile's language survives the trimming, however far down the list it was.
        subs.put(199, JSONObject().put("url", "https://subs.example/pt.srt").put("lang", "por"))
        val portuguese = PlayerPayload.parse(huge.put("subtitlesLanguage", "por").toString()).getOrThrow()
        assertTrue(portuguese.subtitles.size < 200)
        assertEquals("https://subs.example/pt.srt", portuguese.subtitles.first().url)

        val tooMuchInput = "x".repeat(4 * 1024 * 1024 + 1)
        assertEquals("Play payload is too large", PlayerPayload.parse(tooMuchInput).exceptionOrNull()?.message)
        assertTrue(PlayerPayload.parse(payload().put("url", "file:///sdcard/x.mkv").toString()).isFailure)
        assertTrue(PlayerPayload.parse(payload().put("url", "javascript:alert(1)").toString()).isFailure)
        assertNull(PlayerPayload.parse(payload().put("poster", "content://x/y").toString()).getOrThrow().poster)
        assertEquals("Untitled", PlayerPayload.parse(payload().put("title", "t".repeat(10_000)).toString()).getOrThrow().title)
    }

    fun testRequestHeadersAreFilteredAndRoundTrip() {
        val headers = JSONObject()
            .put("Referer", "https://site.example/")
            .put("Host", "evil.example")
            .put("X-Stremapk-Key", "guess")
            .put("X-Bad", "a\r\nInjected: 1")
            .put("X-Number", 7)
        val json = payload()
            .put("url", "https://cdn.example/play/1")
            .put("isTorrent", false)
            .put("requestHeaders", headers)
            .put("contentType", "application/vnd.apple.mpegurl")
        val parsed = PlayerPayload.parse(json.toString()).getOrThrow()
        assertEquals(mapOf("Referer" to "https://site.example/"), parsed.requestHeaders)
        assertEquals("application/vnd.apple.mpegurl", parsed.contentType)
        assertEquals(parsed, PlayerPayload.parse(parsed.toJson()).getOrThrow())
        assertTrue(PlayerPayload.parse(payload().put("requestHeaders", JSONArray().put("x")).toString()).getOrThrow().requestHeaders.isEmpty())
    }
}
