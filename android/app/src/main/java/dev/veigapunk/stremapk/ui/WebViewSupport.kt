package dev.veigapunk.stremapk.ui

/**
 * Oldest Chromium WebView that can run the packaged stremio-web.
 *
 * The bundled `stremio_core_web_bg.wasm` declares the `reference-types` feature and
 * imports `__wbindgen_init_externref_table` (externref tables: Chrome 96); `main.js`
 * needs ES2020 syntax (Chrome 80). An older WebView fails while loading the core and
 * leaves a black page, so the shell says so natively instead.
 */
object WebViewSupport {
    const val MIN_MAJOR = 96

    /** Major version from a WebView package `versionName` such as `133.0.6943.137`; null if unknown. */
    fun major(versionName: String?): Int? =
        versionName?.trim()?.substringBefore('.')?.toIntOrNull()?.takeIf { it > 0 }

    /** False only when the version is known and too old; an unknown provider is given the benefit of the doubt. */
    fun isSupported(versionName: String?): Boolean = major(versionName)?.let { it >= MIN_MAJOR } ?: true
}
