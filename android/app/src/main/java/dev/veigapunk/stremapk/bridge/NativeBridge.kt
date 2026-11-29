package dev.veigapunk.stremapk.bridge

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import dev.veigapunk.stremapk.BuildConfig
import dev.veigapunk.stremapk.ui.MainActivity
import java.lang.ref.WeakReference

/**
 * JS bridge exposed as `window.StremioNative` (docs/contract.md §2).
 *
 * Methods run on the WebView's JavaBridge thread; anything touching Android UI
 * is posted to the main thread. The Activity is held weakly.
 */
class NativeBridge(activity: MainActivity) {

    private val activity = WeakReference(activity)
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun isNative(): Boolean = true

    @JavascriptInterface
    fun version(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun play(payloadJson: String?) {
        val payload = PlayerPayload.parse(payloadJson).getOrElse { error ->
            WebChannel.playError(error.message ?: "Invalid play payload")
            return
        }
        // Hand on the capped, normalized form: it rides an Intent and the saved state.
        val json = payload.toJson()
        main.post {
            val host = activity.get()
            if (host == null || host.isFinishing || host.isDestroyed) {
                WebChannel.playError("App is not ready to play ${payload.title}")
            } else {
                host.launchPlayer(json)
            }
        }
    }

    @JavascriptInterface
    fun closePlayer() {
        main.post { activity.get()?.closePlayer() }
    }

    @JavascriptInterface
    fun openExternal(url: String?) {
        if (url == null || !PlayerPayload.isHttpUrl(url)) return
        main.post { activity.get()?.openExternal(url) }
    }
}
