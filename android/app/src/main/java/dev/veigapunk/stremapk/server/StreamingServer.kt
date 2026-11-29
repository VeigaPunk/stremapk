package dev.veigapunk.stremapk.server

import android.content.Context
import java.net.BindException
import java.net.URI
import java.security.SecureRandom

/** Lifecycle entry points for Application. Socket and JNI work stay off the UI thread. */
object StreamingServer {
    const val PORT = 11470
    const val BASE_URL = "http://127.0.0.1:$PORT/"

    /**
     * Torrent routes answer only requests carrying this header with [streamKey]. Every app
     * on the device can connect to loopback, so without it any of them could make this app
     * join swarms and read the streamed bytes. The key never leaves the process: the native
     * player adds it ([requestHeadersFor]); the web layer never fetches torrent bytes.
     */
    const val STREAM_KEY_HEADER = "X-Stremapk-Key"

    internal val streamKey: String = ByteArray(16).also(SecureRandom()::nextBytes)
        .joinToString("") { "%02x".format(it) }

    private val lifecycle = java.util.concurrent.Executors.newSingleThreadExecutor {
        Thread(it, "stremapk-server").apply { isDaemon = true }
    }
    @Volatile private var current: LoopbackServer? = null

    /** Why the last start attempt failed, for the boot screen; null while running or never failed. */
    @Volatile var failure: String? = null
        private set

    @Synchronized
    fun start(context: Context) {
        if (current != null) return
        val app = context.applicationContext
        val server = LoopbackServer(streamKey)
        current = server
        failure = null
        lifecycle.execute {
            try {
                server.run(java.io.File(app.cacheDir, "streaming-server"), app.filesDir)
            } catch (e: BindException) {
                failure = "Port $PORT is already in use by another app."
                android.util.Log.e("StreamingServer", "Cannot bind 127.0.0.1:$PORT", e)
            } catch (e: Exception) {
                failure = "The local server stopped: ${e.javaClass.simpleName}."
                android.util.Log.e("StreamingServer", "Local server stopped", e)
            } catch (e: LinkageError) {
                failure = "The torrent engine could not be loaded on this device."
                android.util.Log.e("StreamingServer", "Cannot load torrent engine", e)
            } finally {
                server.requestStop()
                synchronized(this) { if (current === server) current = null }
            }
        }
    }

    /**
     * Blocking; call on an IO thread before the WebView's one-shot core handshake. True only
     * once *this process* holds the listening socket, so a squatter on the port never counts.
     */
    fun awaitReady(timeoutMs: Long): Boolean = current?.awaitReady(timeoutMs) ?: false

    /**
     * Extra request headers for [url]: the stream key for this server, nothing for any other
     * host, and nothing while this process does not hold the listener (another app on the
     * port must never be handed the key).
     */
    fun requestHeadersFor(url: String): Map<String, String> = streamKeyHeaders(url, listening = awaitReady(0))

    internal fun streamKeyHeaders(url: String, listening: Boolean): Map<String, String> =
        if (listening && isLocalServerUrl(url)) mapOf(STREAM_KEY_HEADER to streamKey) else emptyMap()

    @Synchronized
    fun stop() {
        current?.requestStop()
        current = null
    }
}

/** Exactly `http://127.0.0.1:11470/...`: the one address this server binds, so the key never reaches another listener. */
internal fun isLocalServerUrl(url: String): Boolean {
    val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return false }
    if (!"http".equals(uri.scheme, ignoreCase = true) || uri.port != StreamingServer.PORT || uri.rawUserInfo != null) return false
    return uri.host == "127.0.0.1"
}
