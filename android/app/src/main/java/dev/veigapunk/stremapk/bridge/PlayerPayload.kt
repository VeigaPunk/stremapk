package dev.veigapunk.stremapk.bridge

import org.json.JSONArray
import org.json.JSONObject

/**
 * External subtitle file supplied by the web layer (docs/contract.md §2).
 * `label` is usually the addon origin; `mimeType` is optional.
 */
data class SubtitleSource(
    val url: String,
    val lang: String?,
    val label: String?,
    val mimeType: String?,
)

/**
 * `StremioNative.play` payload (docs/contract.md §2). Times are milliseconds,
 * matching stremio-core's library `timeOffset`.
 */
data class PlayerPayload(
    val url: String,
    val title: String,
    val subtitle: String?,
    val poster: String?,
    val startPositionMs: Long,
    val isTorrent: Boolean,
    val infoHash: String?,
    val fileIdx: Int?,
    val trackers: List<String>,
    val subtitles: List<SubtitleSource>,
    /** Preferred track languages from the Stremio profile (ISO 639-2, e.g. `eng`); null = no preference. */
    val audioLanguage: String? = null,
    val subtitlesLanguage: String? = null,
    /**
     * Addon `behaviorHints.proxyHeaders.request`, already filtered by [parse]. The player
     * sends them only to the stream's own origin (player/OriginHeaders.kt).
     */
    val requestHeaders: Map<String, String> = emptyMap(),
    /** Addon `behaviorHints.proxyHeaders.response["content-type"]`: a stream type hint. */
    val contentType: String? = null,
) {
    /**
     * Only what saving the stream needs: a notification keeps this copy in the system
     * process, and 200 subtitle links have no use there.
     */
    fun forDownload(): PlayerPayload = copy(poster = null, trackers = emptyList(), subtitles = emptyList())

    /** Compact form for the Activity Intent and saved state; lists are already capped by [parse]. */
    fun toJson(): String = JSONObject()
        .put("url", url)
        .put("title", title)
        .putOpt("subtitle", subtitle)
        .putOpt("poster", poster)
        .put("startPositionMs", startPositionMs)
        .put("isTorrent", isTorrent)
        .putOpt("infoHash", infoHash)
        .putOpt("fileIdx", fileIdx)
        .put("trackers", JSONArray(trackers))
        .put(
            "subtitles",
            JSONArray(
                subtitles.map { sub ->
                    JSONObject().put("url", sub.url).putOpt("lang", sub.lang).putOpt("label", sub.label).putOpt("mimeType", sub.mimeType)
                },
            ),
        )
        .putOpt("audioLanguage", audioLanguage)
        .putOpt("subtitlesLanguage", subtitlesLanguage)
        .apply { if (requestHeaders.isNotEmpty()) put("requestHeaders", JSONObject(requestHeaders as Map<*, *>)) }
        .putOpt("contentType", contentType)
        .toString()

    companion object {
        /**
         * Parcel writes String as UTF-16 (2 bytes per char) and Binder fails around 1 MB,
         * so the normalized JSON handed to the Intent is kept well under 256 KiB. Only
         * extras are trimmed to fit; the stream URL and headers always survive.
         */
        const val MAX_JSON_CHARS = 128 * 1024
        private const val MAX_INPUT_CHARS = 4 * 1024 * 1024
        const val MAX_SUBTITLES = 200
        const val MAX_TRACKERS = 64
        const val MAX_TEXT_CHARS = 512
        const val MAX_URL_CHARS = 8 * 1024

        /** Parses and validates a payload; failures carry a user-readable message. */
        fun parse(json: String?): Result<PlayerPayload> = runCatching {
            require(!json.isNullOrBlank()) { "Empty play payload" }
            require(json.length <= MAX_INPUT_CHARS) { "Play payload is too large" }
            val obj = try {
                JSONObject(json)
            } catch (e: Exception) {
                throw IllegalArgumentException("Play payload is not a JSON object")
            }
            val url = obj.text("url", MAX_URL_CHARS) ?: throw IllegalArgumentException("Play payload has no url")
            require(isHttpUrl(url)) { "Unsupported stream url" }
            val parsed = PlayerPayload(
                url = url,
                title = obj.text("title") ?: "Untitled",
                subtitle = obj.text("subtitle"),
                poster = obj.text("poster", MAX_URL_CHARS)?.takeIf(::isHttpUrl),
                startPositionMs = obj.optLong("startPositionMs", 0L).coerceAtLeast(0L),
                isTorrent = obj.optBoolean("isTorrent", false),
                infoHash = obj.text("infoHash"),
                fileIdx = if (obj.isNull("fileIdx")) null else obj.optInt("fileIdx"),
                trackers = obj.optJSONArray("trackers").strings().take(MAX_TRACKERS),
                subtitles = obj.optJSONArray("subtitles").subtitleSources().take(MAX_SUBTITLES),
                audioLanguage = obj.text("audioLanguage"),
                subtitlesLanguage = obj.text("subtitlesLanguage"),
                requestHeaders = RequestHeaders.sanitize(obj.optJSONObject("requestHeaders").stringMembers()),
                contentType = obj.text("contentType"),
            )
            var fitted = parsed
            if (fitted.toJson().length > MAX_JSON_CHARS) {
                // Trackers already ride in the stream URL and the poster is cosmetic.
                fitted = fitted.copy(trackers = emptyList(), poster = null)
            }
            if (fitted.toJson().length > MAX_JSON_CHARS) {
                // The first ones stay: put those in the profile's language there, as one of them starts with the video.
                fitted = fitted.copy(
                    subtitles = fitted.subtitles.sortedByDescending { it.lang.equals(fitted.subtitlesLanguage, ignoreCase = true) },
                )
                var low = 0
                var high = fitted.subtitles.size
                var best = fitted.copy(subtitles = emptyList())
                while (low <= high) {
                    val mid = (low + high) / 2
                    val candidate = fitted.copy(subtitles = fitted.subtitles.subList(0, mid))
                    if (candidate.toJson().length <= MAX_JSON_CHARS) {
                        best = candidate
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                fitted = best
            }
            fitted
        }

        /** Lenient on purpose: stream URLs are passed to the player exactly as received. */
        fun isHttpUrl(url: String): Boolean = HTTP_URL.containsMatchIn(url)

        private val HTTP_URL = Regex("^https?://[^/?#\\s]+", RegexOption.IGNORE_CASE)

        /** Trimmed, non-empty and at most [limit] characters (longer values are dropped, not cut). */
        private fun JSONObject.text(key: String, limit: Int = MAX_TEXT_CHARS): String? =
            if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it.length <= limit }

        private fun JSONArray?.strings(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { i ->
                if (isNull(i)) null else optString(i).trim().takeIf { it.isNotEmpty() && it.length <= MAX_URL_CHARS }
            }
        }

        /** String members of a JSON object; other value types are dropped. */
        private fun JSONObject?.stringMembers(): List<Pair<String, String>> {
            if (this == null) return emptyList()
            return keys().asSequence().take(RequestHeaders.MAX_INPUT_FIELDS).mapNotNull { name ->
                (opt(name) as? String)?.let { name to it }
            }.toList()
        }

        private fun JSONArray?.subtitleSources(): List<SubtitleSource> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { i ->
                val item = optJSONObject(i) ?: return@mapNotNull null
                val url = item.text("url", MAX_URL_CHARS)?.takeIf(::isHttpUrl) ?: return@mapNotNull null
                SubtitleSource(
                    url = url,
                    lang = item.text("lang"),
                    label = item.text("label") ?: item.text("origin"),
                    mimeType = item.text("mimeType"),
                )
            }
        }
    }
}
