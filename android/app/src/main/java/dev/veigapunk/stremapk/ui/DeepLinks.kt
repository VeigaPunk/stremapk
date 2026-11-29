package dev.veigapunk.stremapk.ui

import java.net.URLEncoder

/**
 * Maps `stremio://` deep links onto the stremio-web hash router.
 *
 * - `stremio:///detail/movie/tt0111161` -> `#/detail/movie/tt0111161`
 * - `stremio://host.tld/path/manifest.json` -> `#/addons?addon=<https url>`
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
        return "#/$rest"
    }
}
