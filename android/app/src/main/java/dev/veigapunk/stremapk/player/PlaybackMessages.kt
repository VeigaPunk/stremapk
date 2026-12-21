package dev.veigapunk.stremapk.player

import androidx.media3.common.PlaybackException

/** What the error pane says for an HTTP answer; [body] is the server's own plain-text reason. */
internal fun httpErrorMessage(code: Int, body: String): String {
    if (body.isNotEmpty()) return "The stream answered HTTP $code.\n$body"
    val hint = when (code) {
        401, 403 -> "The link may have expired. Go back and pick the stream again."
        404, 410 -> "The file is no longer there. Go back and pick another stream."
        429 -> "The source gets too many requests. Wait a moment, then retry."
        in 500..599 -> "The source has a problem. Retry, or pick another stream."
        else -> ""
    }
    return "The stream answered HTTP $code." + if (hint.isEmpty()) "" else "\n$hint"
}

/** What the error pane says for a Media3 error code; [fallback] is Media3's own message. */
internal fun playbackErrorMessage(code: Int, isTorrent: Boolean, fallback: String?): String = when (code) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
        if (isTorrent) "Cannot reach the torrent engine." else "Cannot reach the stream. Check your connection."
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "The stream timed out." + if (isTorrent) " The torrent may have no peers yet." else ""
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
        "The stream was not found."
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
        "The stream could not be read."
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
        "This file format cannot be played."
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
        "This device cannot decode this video."
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ->
        "Audio output failed."
    PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ->
        "Fell behind the live stream."
    in 6000..6999 ->
        "This stream is copy-protected and cannot be played here."
    else -> fallback ?: "Playback failed."
}
