package dev.veigapunk.stremapk.player

import android.view.KeyEvent
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackOptionsTest {
    @Test
    fun speedsReadAsMultipliers() {
        assertEquals(
            listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"),
            PLAYBACK_SPEEDS.map(::speedLabel),
        )
    }

    @Test
    fun storedNamesOfOtherVersionsFallBack() {
        assertEquals(SubtitleSize.Large, enumOr("Large", SubtitleSize.Normal))
        assertEquals(SubtitleSize.Normal, enumOr("Gigantic", SubtitleSize.Normal))
        assertEquals(PictureSize.Fit, enumOr(null, PictureSize.Fit))
    }

    @Test
    fun audioDetailNamesLayoutAndCodec() {
        assertEquals("Surround 5.1 · Dolby Digital Plus", audioDetail(6, MimeTypes.AUDIO_E_AC3_JOC))
        assertEquals("Stereo", audioDetail(2, "audio/x-unknown"))
        assertEquals("3 channels · AAC", audioDetail(3, MimeTypes.AUDIO_AAC))
        assertEquals("DTS", audioDetail(-1, MimeTypes.AUDIO_DTS))
        assertNull(audioDetail(-1, null))
    }

    @Test
    fun keysOfKeyboardsAndHeadsets() {
        assertEquals(PlayerKey.Toggle, playerKey(KeyEvent.KEYCODE_SPACE))
        assertEquals(PlayerKey.Toggle, playerKey(KeyEvent.KEYCODE_HEADSETHOOK))
        assertEquals(PlayerKey.Back, playerKey(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PlayerKey.Forward, playerKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertNull(playerKey(KeyEvent.KEYCODE_BACK))
        assertNull(playerKey(KeyEvent.KEYCODE_VOLUME_UP))
    }

    @Test
    fun httpErrorsSayWhatToDo() {
        assertTrue(httpErrorMessage(403, "").contains("expired"))
        assertTrue(httpErrorMessage(404, "").contains("no longer there"))
        assertEquals("The stream answered HTTP 418.", httpErrorMessage(418, ""))
        // The torrent server's own reason replaces the general advice.
        assertEquals(
            "The stream answered HTTP 503.\nMetadata unavailable",
            httpErrorMessage(503, "Metadata unavailable"),
        )
    }

    @Test
    fun onlyTorrentsAreToldAboutPeers() {
        val timeout = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        assertTrue(playbackErrorMessage(timeout, isTorrent = true, fallback = null).contains("peers"))
        assertFalse(playbackErrorMessage(timeout, isTorrent = false, fallback = null).contains("peers"))
    }

    @Test
    fun protectedAndUnknownErrors() {
        val drm = PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR
        assertTrue(playbackErrorMessage(drm, isTorrent = false, fallback = "Source error").contains("copy-protected"))
        assertEquals("Odd", playbackErrorMessage(-7, isTorrent = false, fallback = "Odd"))
        assertEquals("Playback failed.", playbackErrorMessage(-7, isTorrent = false, fallback = null))
    }
}
