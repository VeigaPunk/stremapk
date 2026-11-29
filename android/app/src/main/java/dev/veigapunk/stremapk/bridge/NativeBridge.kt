package dev.veigapunk.stremapk.bridge

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import dev.veigapunk.stremapk.ui.MainActivity

/**
 * JS bridge exposed as `window.StremioNative`.
 *
 * Contract: docs/contract.md. The shell owner completes playback launch and
 * progress reporting; method names are consumed by the web overlay.
 */
class NativeBridge(private val activity: MainActivity) {

    @JavascriptInterface
    fun isNative(): Boolean = true

    @JavascriptInterface
    fun play(payloadJson: String) {
        activity.onPlayRequested(payloadJson)
    }

    @JavascriptInterface
    fun closePlayer() {
        activity.onPlayerClosed()
    }

    @JavascriptInterface
    fun openExternal(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    @JavascriptInterface
    fun version(): String = "0.1.0"

    @Suppress("unused")
    private fun context(): Context = activity
}
