package dev.veigapunk.stremapk.player

import android.content.Context
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/** How the picture meets the screen: whole frame with bars, or cropped to leave none. */
enum class PictureSize(val label: String) { Fit("Fit"), Fill("Fill") }

/** Subtitle text size, on top of the size chosen in Android's caption settings. */
enum class SubtitleSize(val label: String, val scale: Float) {
    Small("Small", 0.75f),
    Normal("Normal", 1f),
    Large("Large", 1.35f),
    Huge("Huge", 1.75f),
}

val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** `1f` -> `1×`, `1.25f` -> `1.25×`. */
internal fun speedLabel(speed: Float): String = speed.toString().removeSuffix(".0") + "×"

/** Player choices that outlive one video. Unknown stored names fall back to the default. */
internal class PlayerPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)

    var picture: PictureSize
        get() = enumOr(prefs.getString(KEY_PICTURE, null), PictureSize.Fit)
        set(value) = prefs.edit { putString(KEY_PICTURE, value.name) }

    var subtitleSize: SubtitleSize
        get() = enumOr(prefs.getString(KEY_SUBTITLE_SIZE, null), SubtitleSize.Normal)
        set(value) = prefs.edit { putString(KEY_SUBTITLE_SIZE, value.name) }

    private companion object {
        const val KEY_PICTURE = "picture"
        const val KEY_SUBTITLE_SIZE = "subtitleSize"
    }
}

internal inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default

/** `Surround 5.1 · Dolby Digital`, from what the container declares; null when it says nothing. */
@OptIn(UnstableApi::class)
internal fun audioDetail(channels: Int, mimeType: String?): String? {
    val layout = when {
        channels <= 0 -> null
        channels == 1 -> "Mono"
        channels == 2 -> "Stereo"
        channels == 6 -> "Surround 5.1"
        channels == 8 -> "Surround 7.1"
        else -> "$channels channels"
    }
    val codec = when (mimeType) {
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
        MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
        MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
        MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_X -> "DTS-HD"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        else -> null
    }
    return listOfNotNull(layout, codec).joinToString(" · ").ifEmpty { null }
}

internal enum class PlayerKey { Toggle, Play, Pause, Back, Forward }

/** Keyboard, remote and headset keys that nothing on screen has taken. */
internal fun playerKey(keyCode: Int): PlayerKey? = when (keyCode) {
    KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
    -> PlayerKey.Toggle
    KeyEvent.KEYCODE_MEDIA_PLAY -> PlayerKey.Play
    KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> PlayerKey.Pause
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_MEDIA_REWIND -> PlayerKey.Back
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> PlayerKey.Forward
    else -> null
}
