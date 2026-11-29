package dev.veigapunk.stremapk.bridge

import dev.veigapunk.stremapk.server.StreamingServer

/**
 * Filters addon request headers (`behaviorHints.proxyHeaders.request`, docs/contract.md §2)
 * before they reach the player. Kept free of Android classes so it is unit tested on the JVM.
 */
object RequestHeaders {
    /** Members looked at in the payload object; anything after them is ignored. */
    const val MAX_INPUT_FIELDS = 64
    const val MAX_HEADERS = 16
    const val MAX_NAME_CHARS = 64
    const val MAX_VALUE_CHARS = 2048
    const val MAX_TOTAL_CHARS = 8192

    /** RFC 9110 §5.6.2 token. */
    private val TOKEN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

    /**
     * Fields an addon must not set: hop-by-hop and framing fields (RFC 9110 §7.6.1), the
     * target host, the byte range and encoding the player negotiates itself, and this
     * app's own stream key. `Proxy-*` names are dropped by prefix.
     */
    private val BLOCKED = setOf(
        "host",
        "content-length",
        "content-encoding",
        "transfer-encoding",
        "connection",
        "keep-alive",
        "te",
        "trailer",
        "upgrade",
        "expect",
        "range",
        "if-range",
        "accept-encoding",
        StreamingServer.STREAM_KEY_HEADER.lowercase(),
    )

    /**
     * Valid fields in input order, at most [MAX_HEADERS]. Invalid names, values with CR, LF
     * or other control or non-ASCII characters, blocked names, repeated names (any case)
     * and fields beyond the size caps are dropped one by one; values are trimmed.
     */
    fun sanitize(fields: List<Pair<String, String>>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val seen = HashSet<String>()
        var total = 0
        for ((name, rawValue) in fields) {
            if (out.size == MAX_HEADERS) break
            if (name.length > MAX_NAME_CHARS || !TOKEN.matches(name)) continue
            val key = name.lowercase()
            if (key in BLOCKED || key.startsWith("proxy-") || !seen.add(key)) continue
            val value = rawValue.trim()
            if (value.length > MAX_VALUE_CHARS || !value.all(::isFieldChar)) continue
            if (total + name.length + value.length > MAX_TOTAL_CHARS) continue
            total += name.length + value.length
            out[name] = value
        }
        return out
    }

    /** Visible ASCII, space and tab; HttpURLConnection rejects anything else. */
    private fun isFieldChar(c: Char) = c == '\t' || c in ' '..'~'
}
