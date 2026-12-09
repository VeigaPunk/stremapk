package dev.veigapunk.stremapk.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import dev.veigapunk.stremapk.BuildConfig
import dev.veigapunk.stremapk.bridge.PlayerPayload
import dev.veigapunk.stremapk.server.StreamingServer

@OptIn(UnstableApi::class)
internal object StreamDataSources {
    /**
     * The one HTTP stack for a payload, shared by the player and the downloader, so both
     * send the same requests: addon headers only on the stream's own origin, and the
     * stream key for this process's local torrent server.
     */
    fun factory(context: Context, payload: PlayerPayload): DataSource.Factory {
        val host = payload.url.toUri().host.orEmpty()
        val loopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        val userAgent = "Stremapk/${BuildConfig.VERSION_NAME}"
        // Loopback torrents can spend ~55s on metadata + first piece before headers.
        val connectTimeoutMs = if (loopback) 15_000 else 30_000
        val readTimeoutMs = if (loopback) 90_000 else 30_000
        val addonHeaders = OriginHeaders(payload.url, payload.requestHeaders, payload.subtitles.map { it.url })
        val http: HttpDataSource.Factory = if (addonHeaders.active) {
            OriginHeadersDataSource.Factory(userAgent, connectTimeoutMs, readTimeoutMs, addonHeaders)
        } else {
            DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(connectTimeoutMs)
                .setReadTimeoutMs(readTimeoutMs)
        }
        // The torrent server answers only its own player; the key is added per request so
        // subtitles and other hosts never receive it.
        return ResolvingDataSource.Factory(DefaultDataSource.Factory(context, http)) { spec ->
            val headers = StreamingServer.requestHeadersFor(spec.uri.toString())
            if (headers.isEmpty()) spec else spec.withAdditionalHeaders(headers)
        }
    }
}
