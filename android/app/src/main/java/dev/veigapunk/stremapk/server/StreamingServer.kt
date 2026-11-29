package dev.veigapunk.stremapk.server

import android.content.Context

/**
 * Local Stremio-compatible streaming server.
 *
 * Contract: docs/contract.md. Backend owner replaces this scaffold with the
 * libtorrent4j-backed HTTP server; the object name and [BASE_URL] are stable.
 */
object StreamingServer {
    const val BASE_URL = "http://127.0.0.1:11470/"

    @Volatile
    private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        // Scaffold: real server implementation is added by the backend slice.
    }

    fun stop() {
        started = false
    }
}
