package dev.veigapunk.stremapk.web

import android.content.Context
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

/**
 * Serves the bundled web build from `assets/web/` at the origin root, so the
 * upstream webpack absolute paths (`/<commit>/scripts/...`, `/assets/...`) work
 * unchanged inside the WebView.
 */
class WebAssetPathHandler(private val context: Context) : WebViewAssetLoader.PathHandler {

    override fun handle(path: String): WebResourceResponse? {
        val clean = path.trimStart('/')
        if (clean.isEmpty()) return index()
        return runCatching {
            context.assets.open("web/$clean").use { stream ->
                WebResourceResponse(mimeOf(clean), null, 200, "OK", corsHeaders(), stream)
            }
        }.getOrElse {
            if (!clean.substringAfterLast('/').contains('.')) index() else notFound()
        }
    }

    private fun index(): WebResourceResponse? = runCatching {
        context.assets.open("web/index.html").use { stream ->
            WebResourceResponse("text/html", "utf-8", 200, "OK", corsHeaders(), stream)
        }
    }.getOrNull()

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
}
