package dev.veigapunk.stremapk.server

import dev.veigapunk.stremapk.BuildConfig
import org.json.JSONObject
import java.io.File

/**
 * Values that stremio-web's Settings > Streaming screen reads with `GET /settings` and
 * writes back whole with `POST /settings` (stremio-core `set_settings`).
 *
 * Applied: [cacheSize] (bytes of finished-with torrent data kept on disk; null = no size
 * limit, 0 = delete once idle) and [btMaxConnections] (libtorrent `connections_limit`).
 * The other torrent-profile numbers are stored and echoed so the profile picker stays
 * consistent, but libtorrent's own timeouts and rate control are used. Remote HTTPS,
 * transcoding, stream proxying and a custom cache root are not offered.
 */
internal data class ServerSettings(
    val cacheSize: Long? = DEFAULT_CACHE_BYTES,
    val btMaxConnections: Int = 55,
    val btHandshakeTimeout: Long = 20_000,
    val btRequestTimeout: Long = 4_000,
    val btDownloadSpeedSoftLimit: Double = 2_621_440.0,
    val btDownloadSpeedHardLimit: Double = 3_670_016.0,
    val btMinPeersForStable: Long = 5,
) {
    fun toJson(cacheRoot: File, appPath: File): String = JSONObject()
        .put("baseUrl", StreamingServer.BASE_URL)
        .put(
            "values",
            JSONObject()
                .put("serverVersion", BuildConfig.VERSION_NAME)
                .put("appPath", appPath.absolutePath)
                .put("cacheRoot", cacheRoot.absolutePath)
                .put("cacheSize", cacheSize ?: JSONObject.NULL)
                .put("btMaxConnections", btMaxConnections)
                .put("btHandshakeTimeout", btHandshakeTimeout)
                .put("btRequestTimeout", btRequestTimeout)
                .put("btDownloadSpeedSoftLimit", btDownloadSpeedSoftLimit)
                .put("btDownloadSpeedHardLimit", btDownloadSpeedHardLimit)
                .put("btMinPeersForStable", btMinPeersForStable)
                .put("remoteHttps", "")
                .put("transcodeProfile", JSONObject.NULL)
                .put("proxyStreamsEnabled", false),
        )
        .put("options", org.json.JSONArray())
        .toString()

    private fun toStorage(): String = JSONObject()
        .put("cacheSize", cacheSize ?: JSONObject.NULL)
        .put("btMaxConnections", btMaxConnections)
        .put("btHandshakeTimeout", btHandshakeTimeout)
        .put("btRequestTimeout", btRequestTimeout)
        .put("btDownloadSpeedSoftLimit", btDownloadSpeedSoftLimit)
        .put("btDownloadSpeedHardLimit", btDownloadSpeedHardLimit)
        .put("btMinPeersForStable", btMinPeersForStable)
        .toString()

    /** Applies the fields present in a POSTed body; missing fields keep their value. */
    fun merge(body: JSONObject): ServerSettings = copy(
        cacheSize = if (!body.has("cacheSize")) cacheSize else if (body.isNull("cacheSize")) null else
            clampCacheSize(body.getDouble("cacheSize")),
        btMaxConnections = if (body.has("btMaxConnections")) clampConnections(body.getDouble("btMaxConnections")) else btMaxConnections,
        btHandshakeTimeout = body.optLong("btHandshakeTimeout", btHandshakeTimeout).coerceIn(0, 600_000),
        btRequestTimeout = body.optLong("btRequestTimeout", btRequestTimeout).coerceIn(0, 600_000),
        btDownloadSpeedSoftLimit = body.optDouble("btDownloadSpeedSoftLimit", btDownloadSpeedSoftLimit).finiteOr(btDownloadSpeedSoftLimit),
        btDownloadSpeedHardLimit = body.optDouble("btDownloadSpeedHardLimit", btDownloadSpeedHardLimit).finiteOr(btDownloadSpeedHardLimit),
        btMinPeersForStable = body.optLong("btMinPeersForStable", btMinPeersForStable).coerceIn(0, 1_000),
    )

    fun save(file: File) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(toStorage())
        if (!temp.renameTo(file)) temp.delete()
    }

    companion object {
        const val DEFAULT_CACHE_BYTES = 2L * 1024 * 1024 * 1024

        /** Settings saved by an earlier run, or the defaults when absent or unreadable. */
        fun load(file: File): ServerSettings = try {
            ServerSettings().merge(JSONObject(file.readText()))
        } catch (_: Exception) {
            ServerSettings()
        }

        fun clampCacheSize(bytes: Double): Long? = when {
            bytes.isNaN() || bytes < 0 -> DEFAULT_CACHE_BYTES
            bytes >= Long.MAX_VALUE.toDouble() -> null
            else -> bytes.toLong()
        }

        /** Stremio's own torrent profiles range 35..400 connections; the default profile uses 55. */
        fun clampConnections(value: Double): Int =
            if (value.isNaN()) 55 else value.coerceIn(10.0, 400.0).toInt()

        private fun Double.finiteOr(fallback: Double) = if (isFinite() && this >= 0) this else fallback
    }
}
