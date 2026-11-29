package dev.veigapunk.stremapk.ui

import android.os.SystemClock
import dev.veigapunk.stremapk.server.StreamingServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Waits until the local streaming server answers `GET /settings` (docs/contract.md §1).
 * stremio-core caches the first streaming-server handshake for the session, so
 * the web bundle must not load before this succeeds.
 */
object ServerProbe {

    private const val POLL_MS = 250L

    suspend fun awaitSettings(timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        // An HTTP answer alone could come from another app squatting on the port;
        // first require that this process bound it.
        if (!StreamingServer.awaitReady(timeoutMs)) return@withContext false
        var ok = settingsOk()
        while (!ok && SystemClock.elapsedRealtime() < deadline) {
            delay(POLL_MS)
            ok = settingsOk()
        }
        ok
    }

    private fun settingsOk(): Boolean {
        val connection = runCatching {
            URL("${StreamingServer.BASE_URL}settings").openConnection() as HttpURLConnection
        }.getOrNull() ?: return false
        return try {
            connection.connectTimeout = 1_000
            connection.readTimeout = 2_000
            connection.useCaches = false
            connection.responseCode == HttpURLConnection.HTTP_OK
        } catch (e: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }
}
