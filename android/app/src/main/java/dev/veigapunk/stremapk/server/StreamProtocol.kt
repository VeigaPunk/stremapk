package dev.veigapunk.stremapk.server

import java.io.IOException
import java.net.URI
import java.net.URLDecoder

internal class HttpFailure(val code: Int, reason: String, val contentRange: String? = null) : IOException(reason)

internal data class TorrentPath(val hash: String, val index: Int, val trackers: List<String>, val includes: List<String>)

private val torrentPath = Regex("/([0-9a-fA-F]{40})/(-1|[0-9]+)(?:/[^/]*)?")

internal fun parseTorrentPath(target: URI): TorrentPath {
    val match = torrentPath.matchEntire(target.rawPath) ?: throw HttpFailure(404, "Unknown stream path")
    val index = match.groupValues[2].toIntOrNull() ?: throw HttpFailure(400, "Invalid file index")
    val trackers = linkedSetOf<String>()
    val includes = mutableListOf<String>()
    target.rawQuery?.splitToSequence('&')?.forEach { field ->
        val key = field.substringBefore('=')
        if (key != "f" && key != "tr") return@forEach
        val value = URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
        if (value.isBlank()) return@forEach
        if (key == "f") includes.add(value) else {
            // Core sources can be prefixed with tracker: or dht:. DHT is already enabled.
            val url = value.removePrefix("tracker:")
            val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { null }
            if (uri?.host != null && uri.scheme?.lowercase() in trackerSchemes) trackers.add(url)
        }
    }
    return TorrentPath(match.groupValues[1].lowercase(), index, trackers.toList(), includes)
}

private val trackerSchemes = setOf("udp", "http", "https")
private val singleRange = Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE)

/** Inclusive byte offsets. A full response for an empty file is the empty range 0..-1. */
internal fun byteRange(header: String?, size: Long): LongRange {
    if (header == null) return 0L until size
    fun invalid(): Nothing = throw HttpFailure(416, "Unsatisfiable byte range", "bytes */$size")
    val match = singleRange.matchEntire(header.trim()) ?: invalid()
    val (first, last) = match.destructured
    if (size == 0L) invalid()
    if (first.isEmpty()) {
        val count = last.toLongOrNull() ?: invalid()
        if (count == 0L) invalid()
        return (size - minOf(count, size)) until size
    }
    val start = first.toLongOrNull() ?: invalid()
    val end = if (last.isEmpty()) size - 1 else minOf(last.toLongOrNull() ?: invalid(), size - 1)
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
