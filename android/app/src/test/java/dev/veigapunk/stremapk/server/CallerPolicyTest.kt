package dev.veigapunk.stremapk.server

import org.junit.Assert.*
import org.junit.Test

class CallerPolicyTest {
    private fun head(vararg lines: String) = parseRequestHead((listOf("GET /settings HTTP/1.1") + lines).joinToString("\r\n"))
    private fun denial(vararg lines: String): Int? = try {
        checkCaller(head(*lines)); null
    } catch (failure: HttpFailure) {
        failure.code
    }

    @Test fun nativeClientsAndTheAppOriginAreAllowed() {
        // ExoPlayer / HttpURLConnection: Host only.
        assertNull(denial("Host: 127.0.0.1:11470", "User-Agent: Stremapk/0.2.0"))
        // The core worker in the WebView: CORS fetch from the asset origin.
        assertNull(denial("Host: 127.0.0.1:11470", "Origin: https://appassets.androidplatform.net", "Sec-Fetch-Site: cross-site"))
        assertNull(denial("Host: localhost:11470"))
        // adb forward during development keeps a loopback literal with another port.
        assertNull(denial("Host: 127.0.0.1:11471"))
    }

    @Test fun browserPagesFromOtherOriginsAreRejected() {
        assertEquals(403, denial("Host: 127.0.0.1:11470", "Origin: https://evil.example"))
        assertEquals(403, denial("Host: 127.0.0.1:11470", "Origin: null"))
        assertEquals(403, denial("Host: 127.0.0.1:11470", "Origin: http://appassets.androidplatform.net"))
        // <video src> / <img src> from a page: no Origin, but Fetch Metadata says cross-site.
        assertEquals(403, denial("Host: 127.0.0.1:11470", "Sec-Fetch-Site: cross-site", "Sec-Fetch-Mode: no-cors"))
        assertEquals(403, denial("Host: 127.0.0.1:11470", "Sec-Fetch-Site: same-site"))
    }

    @Test fun dnsRebindingIsRejectedByHost() {
        assertEquals(403, denial("Host: rebind.evil.example:11470", "Sec-Fetch-Site: same-origin"))
        assertEquals(403, denial("Host: 127.0.0.1.evil.example"))
        assertEquals(403, denial("Host: 127.0.0.1:"))
        assertEquals(400, denial())
    }

    @Test fun loopbackHostForms() {
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("LOCALHOST:80"))
        assertTrue(isLoopbackHost("[::1]:11470"))
        assertTrue(isLoopbackHost("[::1]"))
        assertFalse(isLoopbackHost("[::1]x"))
        assertFalse(isLoopbackHost("[::1"))
        assertFalse(isLoopbackHost("127.0.0.2:11470"))
        assertFalse(isLoopbackHost("localhost:11470:1"))
    }

    @Test fun repeatedSecurityHeadersAreAmbiguous() {
        for (name in listOf("Host", "Origin", "Range", "Content-Length", StreamingServer.STREAM_KEY_HEADER)) {
            val failure = assertThrows(HttpFailure::class.java) { head("$name: a", "$name: b") }
            assertEquals(400, failure.code)
        }
        // Ordinary list headers may repeat.
        assertEquals("a, b", head("Accept: a", "Accept: b")["accept"])
    }

    @Test fun requestLineAndHeaderSyntax() {
        assertEquals("HEAD", parseRequestHead("HEAD /heartbeat HTTP/1.0").method)
        for (bad in listOf("GET /settings", "GET /settings HTTP/2", "GET http://x/settings HTTP/1.1", "GET /a#b HTTP/1.1", "GET /settings HTTP/1.1\r\n folded: x", "GET /settings HTTP/1.1\r\nBad Header: x")) {
            assertEquals(bad, 400, assertThrows(HttpFailure::class.java) { parseRequestHead(bad) }.code)
        }
    }

    @Test fun streamKeyMustMatchExactly() {
        assertTrue(hasStreamKey(head("${StreamingServer.STREAM_KEY_HEADER}: k1"), "k1"))
        assertTrue(hasStreamKey(head("x-stremapk-key: k1"), "k1"))
        assertFalse(hasStreamKey(head("${StreamingServer.STREAM_KEY_HEADER}: k2"), "k1"))
        assertFalse(hasStreamKey(head(), "k1"))
    }

    @Test fun streamKeyIsOnlyForThisServer() {
        assertTrue(isLocalServerUrl("http://127.0.0.1:11470/abc/0?tr=x"))
        // Only 127.0.0.1 is bound; another app could listen on [::1] and receive `localhost`.
        assertFalse(isLocalServerUrl("http://localhost:11470/abc/0"))
        assertFalse(isLocalServerUrl("http://[::1]:11470/abc/0"))
        assertFalse(isLocalServerUrl("http://127.0.0.1:8080/abc/0"))
        assertFalse(isLocalServerUrl("https://127.0.0.1:11470/abc/0"))
        assertFalse(isLocalServerUrl("http://127.0.0.1.evil.example:11470/"))
        assertFalse(isLocalServerUrl("http://user@127.0.0.1:11470/"))
        assertFalse(isLocalServerUrl("https://subs.example/file.srt"))
        assertEquals(
            mapOf(StreamingServer.STREAM_KEY_HEADER to StreamingServer.streamKey),
            StreamingServer.streamKeyHeaders("http://127.0.0.1:11470/x/0", listening = true),
        )
        assertEquals(emptyMap<String, String>(), StreamingServer.streamKeyHeaders("https://subs.example/file.srt", listening = true))
        // No listener owned by this process (bind failed, squatter on the port): no key.
        assertEquals(emptyMap<String, String>(), StreamingServer.streamKeyHeaders("http://127.0.0.1:11470/x/0", listening = false))
        assertEquals(emptyMap<String, String>(), StreamingServer.requestHeadersFor("http://127.0.0.1:11470/x/0"))
        assertEquals(32, StreamingServer.streamKey.length)
    }
}
