package dev.veigapunk.stremapk.server

import junit.framework.TestCase
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/** The target Application starts the actual listener and native engine before instrumentation runs. */
class StreamingServerDeviceTest : TestCase() {
    override fun setUp() {
        assertTrue("Application did not start the local server", StreamingServer.awaitReady(10_000))
    }

    fun testSettingsOnLoopback() {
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

    /** stremio-core's set_settings must not get an error back, or it marks the server offline for the session. */
    fun testSettingsUpdateRoundTrip() {
        val before = getSettings().getJSONObject("values")
        try {
            val changed = JSONObject(before.toString()).put("cacheSize", 0).put("btMaxConnections", 35)
            assertEquals(200, raw("POST", "/settings", body = changed.toString()).status)
            val after = getSettings().getJSONObject("values")
            assertEquals(0, after.getLong("cacheSize"))
            assertEquals(35, after.getInt("btMaxConnections"))
            assertEquals(400, raw("POST", "/settings", body = "not json").status)
            assertEquals(411, raw("POST", "/settings", body = null).status)
        } finally {
            raw("POST", "/settings", body = before.toString())
        }
    }

    fun testHeadAnswersWithoutBody() {
        val reply = raw("HEAD", "/heartbeat")
        assertEquals(200, reply.status)
        assertTrue(reply.text, reply.text.contains("Content-Length: 16"))
        assertTrue(reply.text, reply.text.endsWith("\r\n\r\n"))
    }

    fun testForeignCallersAreRejected() {
        assertEquals(403, raw("GET", "/settings", listOf("Origin: https://evil.example")).status)
        assertEquals(403, raw("GET", "/settings", listOf("Sec-Fetch-Site: cross-site")).status)
        assertEquals(403, raw("GET", "/settings", host = "rebind.evil.example:11470").status)
        assertEquals(200, raw("GET", "/settings", listOf("Origin: https://appassets.androidplatform.net")).status)
        // Torrent routes are refused before any swarm is joined unless the player's key is present.
        assertEquals(403, raw("GET", "/${"ab".repeat(20)}/0").status)
        assertEquals(403, raw("GET", "/${"ab".repeat(20)}/0", listOf("${StreamingServer.STREAM_KEY_HEADER}: wrong")).status)
        assertEquals(404, raw("GET", "/${"ab".repeat(20)}/0/stats.json", listOf("${StreamingServer.STREAM_KEY_HEADER}: ${StreamingServer.streamKey}")).status)
    }

    private fun getSettings(): JSONObject = JSONObject(raw("GET", "/settings").body)

    private class Reply(val status: Int, val text: String) {
        val body: String get() = text.substringAfter("\r\n\r\n")
    }

    private fun raw(method: String, path: String, headers: List<String> = emptyList(), host: String = "127.0.0.1:11470", body: String? = null): Reply {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", StreamingServer.PORT), 2_000)
            socket.soTimeout = 5_000
            val bytes = body?.toByteArray()
            val head = buildString {
                append("$method $path HTTP/1.1\r\nHost: $host\r\n")
                headers.forEach { append(it).append("\r\n") }
                if (bytes != null) append("Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply { write(head.toByteArray()); bytes?.let(::write); flush() }
            val text = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            return Reply(text.substringAfter(' ').substringBefore(' ').toInt(), text)
        }
    }
}
