package dev.veigapunk.stremapk.bridge

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Native -> web channel (docs/contract.md §3). Holds only a weak reference to
 * the MainActivity WebView so the player never keeps the Activity alive. All
 * calls are marshalled onto the main thread; calls made while no WebView is
 * attached are dropped.
 */
object WebChannel {

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var webView: WeakReference<WebView>? = null

    fun attach(view: WebView) {
        webView = WeakReference(view)
    }

    fun detach(view: WebView) {
        if (webView?.get() === view) webView = null
    }

    /** `Player/TimeChanged`; both values in milliseconds. */
    fun timeChanged(timeMs: Long, durationMs: Long) {
        dispatchPlayer(
            JSONObject()
                .put("action", "TimeChanged")
                .put(
                    "args",
                    JSONObject()
                        .put("time", timeMs.coerceAtLeast(0L))
                        .put("duration", durationMs.coerceAtLeast(0L))
                        .put("device", "android"),
                ),
        )
    }

    fun pausedChanged(paused: Boolean) {
        dispatchPlayer(
            JSONObject()
                .put("action", "PausedChanged")
                .put("args", JSONObject().put("paused", paused)),
        )
    }

    fun ended() {
        dispatchPlayer(JSONObject().put("action", "Ended"))
        emit("stremapk:player-ended", JSONObject())
    }

    fun playerClosed(timeMs: Long, durationMs: Long, ended: Boolean) {
        emit(
            "stremapk:player-closed",
            JSONObject()
                .put("time", timeMs.coerceAtLeast(0L))
                .put("duration", durationMs.coerceAtLeast(0L))
                .put("ended", ended),
        )
    }

    fun playError(message: String) {
        emit("stremapk:play-error", JSONObject().put("message", message))
    }

    private fun dispatchPlayer(playerAction: JSONObject) {
        val action = JSONObject().put("action", "Player").put("args", playerAction)
        evaluate(
            "(function(){var c=window.core;if(c&&typeof c.dispatch==='function'){" +
                "Promise.resolve(c.dispatch($action,'player')).catch(function(e){" +
                "console.warn('stremapk: core dispatch failed',e);});}})();",
        )
    }

    private fun emit(event: String, detail: JSONObject) {
        evaluate(
            "window.dispatchEvent(new CustomEvent(${JSONObject.quote(event)},{detail:$detail}));",
        )
    }

    private fun evaluate(script: String) {
        main.post { webView?.get()?.evaluateJavascript(script, null) }
    }
}
