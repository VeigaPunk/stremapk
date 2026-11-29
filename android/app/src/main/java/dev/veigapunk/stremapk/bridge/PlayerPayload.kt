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
) {
    companion object {
        /** Parses and validates a payload; failures carry a user-readable message. */
        fun parse(json: String?): Result<PlayerPayload> = runCatching {
            require(!json.isNullOrBlank()) { "Empty play payload" }
            val obj = try {
                JSONObject(json)
            } catch (e: Exception) {
                throw IllegalArgumentException("Play payload is not a JSON object")
            }
            val url = obj.text("url") ?: throw IllegalArgumentException("Play payload has no url")
            require(isHttpUrl(url)) { "Unsupported stream url: $url" }
            PlayerPayload(
                url = url,
                title = obj.text("title") ?: "Untitled",
                subtitle = obj.text("subtitle"),
                poster = obj.text("poster"),
                startPositionMs = obj.optLong("startPositionMs", 0L).coerceAtLeast(0L),
                isTorrent = obj.optBoolean("isTorrent", false),
                infoHash = obj.text("infoHash"),
                fileIdx = if (obj.isNull("fileIdx")) null else obj.optInt("fileIdx"),
                trackers = obj.optJSONArray("trackers").strings(),
                subtitles = obj.optJSONArray("subtitles").subtitleSources(),
                audioLanguage = obj.text("audioLanguage"),
                subtitlesLanguage = obj.text("subtitlesLanguage"),
            )
        }

        /** Lenient on purpose: stream URLs are passed to the player exactly as received. */
        fun isHttpUrl(url: String): Boolean = HTTP_URL.containsMatchIn(url)

        private val HTTP_URL = Regex("^https?://[^/?#\\s]+", RegexOption.IGNORE_CASE)

        private fun JSONObject.text(key: String): String? =
            if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }

        private fun JSONArray?.strings(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { i ->
                if (isNull(i)) null else optString(i).trim().takeIf { it.isNotEmpty() }
            }
        }

        private fun JSONArray?.subtitleSources(): List<SubtitleSource> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { i ->
                val item = optJSONObject(i) ?: return@mapNotNull null
                val url = item.text("url")?.takeIf(::isHttpUrl) ?: return@mapNotNull null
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
