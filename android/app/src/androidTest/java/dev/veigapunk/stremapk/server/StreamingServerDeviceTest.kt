package dev.veigapunk.stremapk.server

import junit.framework.TestCase
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The target Application starts the actual listener and native engine before instrumentation runs. */
class StreamingServerDeviceTest : TestCase() {
    fun testSettingsOnLoopback() {
        assertTrue("Application did not start the local server", StreamingServer.awaitReady(10_000))
        val http = URL(StreamingServer.BASE_URL + "settings").openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 2_000
            http.readTimeout = 2_000
            assertEquals(200, http.responseCode)
            assertEquals("*", http.getHeaderField("Access-Control-Allow-Origin"))
            val settings = http.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            assertEquals(StreamingServer.BASE_URL, settings.getString("baseUrl"))
            assertEquals(0, settings.getJSONArray("options").length())
            val values = settings.getJSONObject("values")
            assertTrue(values.getString("serverVersion").isNotEmpty())
            assertTrue(values.getString("cacheRoot").isNotEmpty())
            assertFalse(values.getBoolean("proxyStreamsEnabled"))
            assertEquals("", values.getString("remoteHttps"))
            assertEquals(JSONObject.NULL, values.get("transcodeProfile"))
        } finally {
            http.disconnect()
        }
    }
}
