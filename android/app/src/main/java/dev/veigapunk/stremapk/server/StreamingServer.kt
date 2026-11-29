package dev.veigapunk.stremapk.server

import android.content.Context

/** Lifecycle entry points for Application. Socket and JNI work stay off the UI thread. */
object StreamingServer {
    const val BASE_URL = "http://127.0.0.1:11470/"

    private val lifecycle = java.util.concurrent.Executors.newSingleThreadExecutor {
        Thread(it, "stremapk-server").apply { isDaemon = true }
    }
    @Volatile private var current: LoopbackServer? = null

    @Synchronized
    fun start(context: Context) {
        if (current != null) return
        val app = context.applicationContext
        val server = LoopbackServer()
        current = server
        lifecycle.execute {
            try {
                server.run(java.io.File(app.cacheDir, "streaming-server"), app.filesDir)
            } catch (e: Exception) {
                android.util.Log.e("StreamingServer", "Local server stopped", e)
            } catch (e: LinkageError) {
                android.util.Log.e("StreamingServer", "Cannot load torrent engine", e)
            } finally {
                server.requestStop()
                synchronized(this) { if (current === server) current = null }
            }
        }
    }

    /** Blocking; call on an IO thread before the WebView's one-shot core handshake. */
    fun awaitReady(timeoutMs: Long): Boolean = current?.awaitReady(timeoutMs) ?: false

    @Synchronized
    fun stop() {
        current?.requestStop()
        current = null
    }
}
