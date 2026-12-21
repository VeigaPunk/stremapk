package dev.veigapunk.stremapk.web

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import dev.veigapunk.stremapk.R
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Serves the bundled web build from `assets/web/` at the origin root, so the
 * upstream webpack absolute paths (`/<commit>/scripts/...`, `/assets/...`) work
 * unchanged inside the WebView.
 */
class WebAssetPathHandler(private val context: Context) : WebViewAssetLoader.PathHandler {

    // The WebView reads and closes the stream after handle() returns, so the
    // asset streams below must not be closed here.
    override fun handle(path: String): WebResourceResponse? {
        val clean = path.trimStart('/')
        if (clean.isEmpty()) return index()
        // The path arrives percent-decoded; AssetManager must only ever see a plain relative name.
        if (!isSafeAssetPath(clean)) return notFound()
        return runCatching {
            WebResourceResponse(
                mimeOf(clean),
                if (clean.endsWith(".txt")) "utf-8" else null,
                200,
                "OK",
                corsHeaders(),
                openAsset(clean),
            )
        }.getOrElse {
            if (!clean.substringAfterLast('/').contains('.')) index() else notFound()
        }
    }

    @SuppressLint("ResourceType") // openRawResource reads any file resource, fonts included.
    private fun openAsset(path: String): InputStream = when {
        // License texts live outside the web build, in `assets/licenses/`.
        path.startsWith(LICENSES_PREFIX) -> context.assets.open(path)
        else -> SHARED_FONTS[path]?.let { context.resources.openRawResource(it) } ?: context.assets.open("web/$path")
    }

    /** SPA entry; falls back to the bundled placeholder until the web build is packaged. */
    private fun index(): WebResourceResponse = runCatching {
        val stream = if (hasBundle(context)) {
            context.assets.open(INDEX)
        } else {
            context.assets.open(PLACEHOLDER)
        }
        WebResourceResponse("text/html", "utf-8", 200, "OK", corsHeaders(), stream)
    }.getOrElse { notFound() }

    private fun notFound(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Not Found",
            corsHeaders(),
            ByteArrayInputStream("Not found".toByteArray()),
        )

    private fun corsHeaders(): Map<String, String> = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Cache-Control" to "no-cache",
    )

    private fun mimeOf(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "html" -> "text/html"
            "json", "map" -> "application/json"
            "wasm" -> "application/wasm"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
        }
    }

    companion object {
        const val ORIGIN = "https://appassets.androidplatform.net"
        private const val INDEX = "web/index.html"
        private const val PLACEHOLDER = "placeholder.html"
        private const val LICENSES_PREFIX = "licenses/"

        /** Faces the web theme shares with the native screens; `build-web.sh` leaves them out of `assets/web/`. */
        private val SHARED_FONTS = mapOf(
            "fonts/JetBrainsMonoNLNerdFontMono-Regular.ttf" to R.font.jetbrains_mono_nl_regular,
            "fonts/JetBrainsMonoNLNerdFontMono-Bold.ttf" to R.font.jetbrains_mono_nl_bold,
        )

        /** No empty, `.` or `..` segment and no backslash, so a request cannot leave its asset root. */
        fun isSafeAssetPath(path: String): Boolean =
            !path.contains('\\') && !path.contains('\u0000') && path.split('/').none { it.isEmpty() || it == "." || it == ".." }

        @Volatile
        private var bundled: Boolean? = null

        /** True when `scripts/build-web.sh` packaged the stremio-web build into the APK. */
        fun hasBundle(context: Context): Boolean = bundled ?: runCatching {
            context.assets.open(INDEX).close()
        }.isSuccess.also { bundled = it }
    }
}
