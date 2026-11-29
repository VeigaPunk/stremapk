package dev.veigapunk.stremapk.player

import java.net.MalformedURLException
import java.net.URL

/** Scheme, host and port of an HTTP(S) URL; the default port is made explicit. */
internal data class Origin(val scheme: String, val host: String, val port: Int) {
    val isLoopback: Boolean
        get() = host == "localhost" || host.startsWith("127.") || host == "[::1]" || host == "::1"

    companion object {
        fun of(url: String): Origin? = try {
            of(URL(url))
        } catch (_: MalformedURLException) {
            null
        }

        fun of(url: URL): Origin? {
            val scheme = url.protocol.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val host = url.host.lowercase().ifEmpty { return null }
            return Origin(scheme, host, if (url.port == -1) url.defaultPort else url.port)
        }
    }
}

/**
 * Where addon request headers may go. Upstream Stremio sends `proxyHeaders.request`
 * through its streaming server proxy (`/proxy/d=<stream origin>&h=…`), which applies
 * them to that one origin. The native player does the same without a proxy: a request
 * carries the headers only while every hop of it, the URL asked for and each redirect
 * target, is on the stream's own origin (same scheme, host and port). The local
 * streaming server and subtitle files never get them.
 */
internal class OriginHeaders(
    streamUrl: String,
    private val headers: Map<String, String>,
    subtitleUrls: Collection<String> = emptyList(),
) {
    private val origin: Origin? = Origin.of(streamUrl)?.takeUnless { it.isLoopback || headers.isEmpty() }
    private val excluded: Set<String> = subtitleUrls.toHashSet()

    /** False when no request can ever receive the headers. */
    val active: Boolean get() = origin != null

    /**
     * Headers for the last hop of [chain]: `chain[0]` is the URL the player asked for, the
     * rest are the redirect targets followed so far.
     */
    fun forHop(chain: List<String>): Map<String, String> {
        val origin = origin ?: return emptyMap()
        if (chain.isEmpty() || chain[0] in excluded) return emptyMap()
        return if (chain.all { Origin.of(it) == origin }) headers else emptyMap()
    }
}
