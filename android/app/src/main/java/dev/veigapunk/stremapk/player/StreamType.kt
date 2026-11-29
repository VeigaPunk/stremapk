package dev.veigapunk.stremapk.player

import androidx.media3.common.MimeTypes
import java.net.URI
import java.net.URISyntaxException

/**
 * Picks the media source for a stream URL. Media3 guesses HLS and DASH only from a
 * `.m3u8` or `.mpd` ending, so addon streams such as `/play/123` or `/manifest?token=…`
 * would go to the progressive source and fail. Order: the addon's content type hint,
 * then the URL, then (after a progressive attempt fails to recognise the bytes) the
 * response's Content-Type. The common progressive case costs no extra request.
 */
internal object StreamType {
    const val HLS: String = MimeTypes.APPLICATION_M3U8
    const val DASH: String = MimeTypes.APPLICATION_MPD

    /** HLS or DASH for a matching Content-Type value, otherwise null. */
    fun fromContentType(value: String?): String? = when (essence(value)) {
        "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl" -> HLS
        "application/dash+xml" -> DASH
        else -> null
    }

    /** HLS or DASH when the URL names it, otherwise null (left to Media3: progressive). */
    fun fromUrl(url: String): String? {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return fromPath(url.substringBefore('#').substringBefore('?').lowercase())
        }
        fromPath(uri.rawPath.orEmpty().lowercase())?.let { return it }
        // `?format=m3u8`, `?type=hls`, `?ext=mpd` and the like.
        uri.rawQuery?.splitToSequence('&')?.forEach { field ->
            val key = field.substringBefore('=').lowercase()
            val value = field.substringAfter('=', "").lowercase()
            if (key in TYPE_KEYS) {
                when (value) {
                    "m3u8", "hls", "m3u" -> return HLS
                    "mpd", "dash" -> return DASH
                }
            }
        }
        return null
    }

    /**
     * The adaptive source to try once after the progressive source found no known container
     * in the bytes. Playlists and manifests are text: an HLS or DASH Content-Type decides,
     * XML means DASH, and a generic text or binary type (hosts often serve playlists as
     * `text/plain` or `application/octet-stream`) means HLS. Video or audio types get no
     * second attempt.
     */
    fun afterUnrecognized(contentType: String?): String? {
        fromContentType(contentType)?.let { return it }
        val type = essence(contentType)
        return when {
            type == null -> HLS
            type.endsWith("xml") -> DASH
            type.startsWith("text/") || type in GENERIC_TYPES -> HLS
            else -> null
        }
    }

    private fun fromPath(path: String): String? = when {
        path.endsWith(".m3u8") || path.endsWith(".m3u") -> HLS
        path.endsWith(".mpd") -> DASH
        // Smooth Streaming style `/Manifest(format=m3u8-aapl)` and `(format=mpd-time-csf)`.
        path.contains("format=m3u8") -> HLS
        path.contains("format=mpd") -> DASH
        else -> null
    }

    /** `Text/Plain; charset=utf-8` -> `text/plain`; blank -> null. */
    private fun essence(value: String?): String? =
        value?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private val TYPE_KEYS = setOf("format", "type", "ext", "extension", "output", "container")
    private val GENERIC_TYPES = setOf("application/octet-stream", "binary/octet-stream", "application/unknown")
}
