package dev.veigapunk.stremapk.download

/**
 * File name for a saved stream: the title the user sees, plus the container extension
 * the response, URL or MIME type points at. Pure Kotlin so it is unit tested on the JVM.
 */
internal object DownloadName {
    private const val FALLBACK = "Stremapk download"
    private const val MAX_BASE = 120
    private const val DEFAULT_EXTENSION = "bin"
    private const val ILLEGAL = "\\/:*?\"<>|"

    private val allowed = setOf(
        "mkv", "mp4", "m4v", "mov", "avi", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv",
        "3gp", "ogv", "ogm", "mka", "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav",
    )

    private val mimeExtensions = mapOf(
        "video/mp4" to "mp4",
        "video/x-matroska" to "mkv",
        "video/matroska" to "mkv",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "video/x-msvideo" to "avi",
        "video/avi" to "avi",
        "video/mp2t" to "ts",
        "video/mpeg" to "mpg",
        "video/x-flv" to "flv",
        "video/3gpp" to "3gp",
        "video/ogg" to "ogv",
        "video/x-ms-wmv" to "wmv",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/flac" to "flac",
        "audio/ogg" to "ogg",
        "audio/x-matroska" to "mka",
        "audio/webm" to "webm",
    )

    private val whitespace = Regex("\\s+")

    /** File name with extension for a download. */
    fun of(
        title: String,
        subtitle: String?,
        url: String,
        contentType: String?,
        contentDisposition: String?,
        containerMime: String?,
    ): String = "${base(title, subtitle)}.${extension(url, contentType, contentDisposition, containerMime)}"

    private fun base(title: String, subtitle: String?): String {
        val raw = if (subtitle.isNullOrBlank()) title else "$title $subtitle"
        val replaced = StringBuilder(raw.length).apply {
            for (ch in raw) append(if (ch in ILLEGAL || ch.code < 0x20 || ch.code == 0x7F) ' ' else ch)
        }
        val collapsed = replaced.toString().replace(whitespace, " ").trim { it == ' ' || it == '.' }
        val capped = collapsed.take(MAX_BASE).trim { it == ' ' || it == '.' }
        return capped.ifEmpty { FALLBACK }
    }

    private fun extension(
        url: String,
        contentType: String?,
        contentDisposition: String?,
        containerMime: String?,
    ): String {
        extensionOf(dispositionFileName(contentDisposition))?.let { return it }
        extensionOf(url)?.let { return it }
        mimeExtension(contentType)?.let { return it }
        mimeExtension(containerMime)?.let { return it }
        return DEFAULT_EXTENSION
    }

    /** The allowed extension of the last path segment of [nameOrUrl], if it has one. */
    private fun extensionOf(nameOrUrl: String?): String? {
        if (nameOrUrl.isNullOrBlank()) return null
        val path = nameOrUrl.substringBefore('?').substringBefore('#')
        val segment = path.substringAfterLast('/').substringAfterLast('\\')
        val dot = segment.lastIndexOf('.')
        if (dot < 0 || dot == segment.lastIndex) return null
        return segment.substring(dot + 1).lowercase().takeIf { it in allowed }
    }

    /** The file name of a `Content-Disposition` header; `filename*` wins over `filename`. */
    private fun dispositionFileName(disposition: String?): String? {
        if (disposition == null) return null
        val lower = disposition.lowercase()
        for (key in listOf("filename*=", "filename=")) {
            val at = lower.indexOf(key)
            if (at < 0) continue
            var value = disposition.substring(at + key.length).trimStart()
            value = if (value.startsWith('"')) {
                value.substring(1).substringBefore('"')
            } else {
                value.substringBefore(';').trim()
            }
            val decoded = value.substringAfter("''", value)
            if (decoded.isNotBlank()) return decoded
        }
        return null
    }

    private fun mimeExtension(value: String?): String? {
        val mime = value?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return mimeExtensions[mime]
    }
}
