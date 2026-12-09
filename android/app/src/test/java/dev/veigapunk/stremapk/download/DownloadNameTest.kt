package dev.veigapunk.stremapk.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNameTest {
    @Test
    fun titleAndSubtitleBecomeTheBaseName() {
        assertEquals(
            "Breaking Bad S01E01 · Pilot.mkv",
            DownloadName.of("Breaking Bad", "S01E01 · Pilot", "http://127.0.0.1:11470/abc/0", "video/x-matroska", null, null),
        )
    }

    @Test
    fun illegalCharactersAndWhitespaceAreCollapsed() {
        assertEquals("A B C D.mkv", DownloadName.of("A/B: C?  \"D\"", null, "http://127.0.0.1:11470/abc/0.mkv", null, null, null))
    }

    @Test
    fun urlExtensionWinsOverContentTypeAndIgnoresTheQuery() {
        assertEquals(
            "Film.mp4",
            DownloadName.of("Film", null, "https://h/x/movie.MP4?token=a.b", "video/webm", null, null),
        )
    }

    @Test
    fun contentDispositionWinsOverTheUrl() {
        assertEquals(
            "Film.webm",
            DownloadName.of("Film", null, "https://h/x/movie.mp4", null, "attachment; filename=\"film.final.webm\"", null),
        )
    }

    @Test
    fun unknownSourcesFallBackToBinAndContainerMimeIsAHint() {
        assertEquals("Film.bin", DownloadName.of("Film", null, "https://h/x", "application/octet-stream", null, null))
        assertEquals("Film.mp4", DownloadName.of("Film", null, "https://h/x", null, null, "video/mp4"))
    }

    @Test
    fun blankTitleUsesTheFallbackAndLongTitlesAreCapped() {
        assertEquals("Stremapk download.mkv", DownloadName.of("  ", null, "http://h/a.mkv", null, null, null))
        val base = DownloadName.of("x".repeat(300), null, "http://h/x", null, null, null).substringBeforeLast('.')
        assertTrue(base.length <= 120)
    }
}
