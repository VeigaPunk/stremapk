package dev.veigapunk.stremapk.server

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

internal class HttpFailure(val code: Int, reason: String, val contentRange: String? = null) : IOException(reason)

internal data class TorrentPath(val hash: String, val index: Int, val trackers: List<String>, val includes: List<String>)

/** Request line plus header fields; names are lowercase, repeated fields are joined with ", ". */
internal data class RequestHead(val method: String, val target: URI, val headers: Map<String, String>) {
    operator fun get(name: String): String? = headers[name]
}

/** The WebView origin that hosts the bundled stremio-web (WebAssetPathHandler.ORIGIN). */
internal const val APP_ORIGIN = "https://appassets.androidplatform.net"

// Fields whose repetition would make the request ambiguous (smuggling, origin or range confusion).
private val singletonHeaders = setOf("host", "origin", "range", "content-length", "sec-fetch-site", StreamingServer.STREAM_KEY_HEADER.lowercase())
private val headerName = Regex("[!#$%&'*+.^_`|~a-zA-Z0-9-]+")

/** Parses the bytes before the blank line that ends an HTTP/1.x request head. */
internal fun parseRequestHead(head: String): RequestHead {
    val lines = head.split("\r\n")
    val first = lines[0].split(' ')
    if (first.size != 3 || (first[2] != "HTTP/1.1" && first[2] != "HTTP/1.0")) throw HttpFailure(400, "Invalid request line")
    val target = try { URI(first[1]) } catch (_: java.net.URISyntaxException) { throw HttpFailure(400, "Invalid request target") }
    if (!first[1].startsWith('/') || target.rawAuthority != null || target.rawFragment != null) throw HttpFailure(400, "Expected local path")
    val headers = HashMap<String, String>()
    for (i in 1 until lines.size) {
        val line = lines[i]
        val colon = line.indexOf(':')
        if (colon <= 0 || !headerName.matches(line.substring(0, colon)) || line.any { it.code < 32 && it != '\t' || it.code == 127 }) {
            throw HttpFailure(400, "Invalid request header")
        }
        val name = line.substring(0, colon).lowercase()
        val value = line.substring(colon + 1).trim()
        val previous = headers[name]
        if (previous != null && name in singletonHeaders) throw HttpFailure(400, "Duplicate $name header")
        headers[name] = if (previous == null) value else "$previous, $value"
    }
    return RequestHead(first[0], target, headers)
}

/**
 * Rejects requests a browser makes on behalf of a page other than the app's own WebView
 * origin, and DNS-rebound names. Native clients (ExoPlayer, the boot probe) send neither
 * `Origin` nor `Sec-Fetch-Site`. This cannot stop another app on the device, which is why
 * torrent routes also require [StreamingServer.STREAM_KEY_HEADER].
 */
internal fun checkCaller(head: RequestHead) {
    val host = head["host"] ?: throw HttpFailure(400, "Missing Host header")
    if (!isLoopbackHost(host)) throw HttpFailure(403, "Host is not a loopback address")
    val origin = head["origin"]
    if (origin != null) {
        if (origin != APP_ORIGIN) throw HttpFailure(403, "Origin not allowed")
        return
    }
    val site = head["sec-fetch-site"]?.lowercase()
    if (site != null && site != "none" && site != "same-origin") throw HttpFailure(403, "Cross-site request not allowed")
}

/** `Host` names a loopback literal or `localhost`, with any port. A DNS-rebound name never does. */
internal fun isLoopbackHost(host: String): Boolean {
    val name = if (host.startsWith('[')) {
        val end = host.indexOf(']')
        if (end < 0) return false
        val rest = host.substring(end + 1)
        if (rest.isNotEmpty() && !(rest.startsWith(':') && rest.length > 1 && rest.drop(1).all(Char::isDigit))) return false
        host.substring(1, end)
    } else {
        val colon = host.indexOf(':')
        if (colon >= 0 && !(colon < host.length - 1 && host.substring(colon + 1).all(Char::isDigit))) return false
        if (colon >= 0) host.substring(0, colon) else host
    }
    return name == "127.0.0.1" || name.equals("localhost", ignoreCase = true) || name == "::1"
}

/** Constant-time comparison of the per-process stream key. */
internal fun hasStreamKey(head: RequestHead, key: String): Boolean {
    val sent = head[StreamingServer.STREAM_KEY_HEADER.lowercase()] ?: return false
    return MessageDigest.isEqual(sent.toByteArray(Charsets.US_ASCII), key.toByteArray(Charsets.US_ASCII))
}

private val torrentPath = Regex("/([0-9a-fA-F]{40}|[a-zA-Z2-7]{32})/(-1|[0-9]+)(?:/([^/]*))?")

internal fun parseTorrentPath(target: URI): TorrentPath {
    val match = torrentPath.matchEntire(target.rawPath) ?: throw HttpFailure(404, "Unknown stream path")
    // stremio-core asks `/{hash}/{idx}/stats.json` for statistics; never stream video bytes to it.
    if (match.groupValues[3] == "stats.json") throw HttpFailure(404, "Statistics are not available")
    val index = match.groupValues[2].toIntOrNull() ?: throw HttpFailure(400, "Invalid file index")
    val trackers = linkedSetOf<String>()
    val includes = mutableListOf<String>()
    target.rawQuery?.splitToSequence('&')?.forEach { field ->
        val key = field.substringBefore('=')
        if (key != "f" && key != "tr") return@forEach
        // java.net.URI already rejected malformed %-escapes (400 in parseRequestHead).
        val value = URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
        if (value.isBlank()) return@forEach
        if (key == "f") includes.add(value) else {
            // Core sources can be prefixed with tracker: or dht:. DHT is already enabled.
            val url = value.removePrefix("tracker:")
            val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { null }
            if (uri?.host != null && uri.scheme?.lowercase() in trackerSchemes) trackers.add(url)
        }
    }
    return TorrentPath(hexInfoHash(match.groupValues[1]), index, trackers.toList(), includes)
}

/** BEP 9 allows a 32-character base32 btih; libtorrent and the cache use the 40-character hex form. */
internal fun hexInfoHash(hash: String): String {
    if (hash.length == 40) return hash.lowercase()
    val out = StringBuilder(40)
    var buffer = 0
    var bits = 0
    for (c in hash.uppercase()) {
        buffer = (buffer shl 5) or (if (c in 'A'..'Z') c - 'A' else c - '2' + 26)
        bits += 5
        while (bits >= 4) {
            bits -= 4
            out.append("0123456789abcdef"[(buffer shr bits) and 0xF])
        }
    }
    return out.toString()
}

private val trackerSchemes = setOf("udp", "http", "https")
private val singleRange = Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE)

/**
 * Inclusive byte offsets, or null when the header must be ignored and the whole file
 * sent with 200 (no header, an unknown range unit, or several ranges: RFC 9110 §14.2).
 * A full response for an empty file is the empty range 0..-1.
 */
internal fun byteRange(header: String?, size: Long): LongRange? {
    if (header == null) return null
    val spec = header.trim()
    if (!spec.regionMatches(0, "bytes=", 0, 6, ignoreCase = true) || spec.contains(',')) return null
    fun invalid(): Nothing = throw HttpFailure(416, "Unsatisfiable byte range", "bytes */$size")
    val match = singleRange.matchEntire(spec) ?: invalid()
    val (first, last) = match.destructured
    if (size == 0L) invalid()
    if (first.isEmpty()) {
        val count = last.toLongOrNull() ?: invalid()
        if (count == 0L) invalid()
        return (size - minOf(count, size)) until size
    }
    val start = first.toLongOrNull() ?: invalid()
    val end = if (last.isEmpty()) size - 1 else minOf(last.toLongOrNull() ?: Long.MAX_VALUE, size - 1)
    if (start > end) invalid()
    return start..end
}

/** Negative candidate sizes denote pad files, symlinks, or a nonmatching filename. */
internal inline fun chooseFile(count: Int, index: Int, candidateSize: (Int) -> Long): Int {
    if (index != -1) {
        if (index in 0 until count && candidateSize(index) >= 0) return index
        throw HttpFailure(404, "File index does not match a streamable file")
    }
    var best = -1
    var largest = -1L
    for (i in 0 until count) {
        val size = candidateSize(i)
        if (size > largest) { best = i; largest = size }
    }
    if (best < 0) throw HttpFailure(404, "No matching file in torrent")
    return best
}

internal fun matchesFilename(path: String, includes: List<String>) = includes.all { path.contains(it, ignoreCase = true) }

internal fun mediaType(filename: String): String = when (filename.substringAfterLast('.', "").lowercase()) {
    "mkv", "mk3d" -> "video/x-matroska"
    "mp4", "m4v" -> "video/mp4"
    "webm" -> "video/webm"
    "mov" -> "video/quicktime"
    "avi" -> "video/x-msvideo"
    "ts", "mts", "m2ts" -> "video/mp2t"
    "mpg", "mpeg", "vob" -> "video/mpeg"
    "ogv" -> "video/ogg"
    "wmv" -> "video/x-ms-wmv"
    "3gp" -> "video/3gpp"
    "flv" -> "video/x-flv"
    "mka" -> "audio/x-matroska"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "flac" -> "audio/flac"
    "aac" -> "audio/aac"
    "ogg", "opus" -> "audio/ogg"
    "wav" -> "audio/wav"
    "srt" -> "application/x-subrip"
    "vtt" -> "text/vtt"
    else -> "application/octet-stream"
}

/**
 * stremio-core ships a default "Local Files" addon at `/local-addon/manifest.json` on this
 * port. This client does not scan device files, so it answers as a valid addon with no
 * results instead of failing every stream request with 404. Body for [rawPath], or null
 * when the path is not part of that addon (404).
 */
internal fun localAddonResponse(rawPath: String): String? = when {
    rawPath == "/local-addon/manifest.json" -> LOCAL_ADDON_MANIFEST
    localAddonStream.matches(rawPath) -> """{"streams":[]}"""
    else -> null
}

private val localAddonStream = Regex("/local-addon/stream/[^/]+/[^/]+\\.json")

/** Same id, version and resources as the descriptor bundled in stremio-core. */
private const val LOCAL_ADDON_MANIFEST = """{"id":"org.stremio.local","version":"1.10.0","name":"Local Files (without catalog support)","description":"This Android client does not search device files, so this addon never lists streams.","types":["movie","series","other"],"resources":[{"name":"meta","types":["other"],"idPrefixes":["local:","bt:"]},{"name":"stream","types":["movie","series"],"idPrefixes":["tt"]}],"catalogs":[],"behaviorHints":{"adult":false,"p2p":false,"configurable":false,"configurationRequired":false}}"""

/** Idle torrents to delete, least recently used first, so that cached bytes fit [budget] (null = unbounded). */
internal fun <K> evictionOrder(lruFirst: List<Triple<K, Boolean, Long>>, budget: Long?): List<K> {
    if (budget == null) return emptyList()
    var total = lruFirst.sumOf { it.third }
    val evict = ArrayList<K>()
    for ((key, idle, bytes) in lruFirst) {
        if (budget > 0 && total <= budget) break
        if (!idle) continue
        evict += key
        total -= bytes
    }
    return evict
}
