package dev.veigapunk.stremapk.ui

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Maps `stremio://` deep links onto the stremio-web hash router.
 *
 * - `stremio:///detail/movie/tt0111161` -> `#/detail/movie/tt0111161`
 * - `stremio://host.tld/path/manifest.json` -> `#/addons?addon=<https url>`
 *
 * Any app or web page can send these links, so two upstream behaviours are not reachable
 * from outside: a `player` link opens the title's detail page instead of starting playback
 * (and with it a torrent swarm or a stream URL the sender chose), and the
 * `streamingServerUrl` parameter, which silently repoints the app at another local server,
 * is dropped.
 */
object DeepLinks {

    fun toHash(link: String?): String? {
        if (link == null || !link.startsWith("stremio:", ignoreCase = true)) return null
        val rest = link.substringAfter(':').trimStart('/').removePrefix("#").trimStart('/')
        if (rest.isEmpty()) return "#/"
        val path = rest.substringBefore('?')
        val head = path.substringBefore('/')
        if (head.contains('.') && path.endsWith("manifest.json")) {
            return "#/addons?addon=" + URLEncoder.encode("https://$rest", Charsets.UTF_8.name())
        }
        val segments = path.split('/')
        if (segments.any { it == "." || it == ".." }) return "#/"
        if (head == "player") {
            // /player/:stream/:streamTransportUrl/:metaTransportUrl/:type/:id/:videoId
            val type = segments.getOrNull(4).orEmpty()
            val id = segments.getOrNull(5).orEmpty()
            val video = segments.getOrNull(6).orEmpty()
            if (type.isEmpty() || id.isEmpty()) return "#/"
            return "#/detail/$type/$id" + if (video.isEmpty()) "" else "/$video"
        }
        val query = rest.substringAfter('?', "").split('&').filter { field ->
            field.isNotEmpty() && !isServerOverride(field.substringBefore('='))
        }
        return "#/$path" + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }

    /** URLSearchParams decodes names, so `streamingServer%55rl` must be caught too. */
    private fun isServerOverride(name: String): Boolean = try {
        URLDecoder.decode(name, Charsets.UTF_8.name()).equals("streamingServerUrl", ignoreCase = true)
    } catch (_: IllegalArgumentException) {
        true
    }
}
