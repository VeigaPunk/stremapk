package dev.veigapunk.stremapk.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestHeadersTest {
    private fun sanitize(vararg fields: Pair<String, String>) = RequestHeaders.sanitize(fields.toList())

    @Test
    fun keepsOrdinaryAddonHeadersInOrder() {
        val out = sanitize("Referer" to "https://site.example/", "User-Agent" to " Mozilla/5.0 ", "Cookie" to "a=1; b=2")
        assertEquals(listOf("Referer", "User-Agent", "Cookie"), out.keys.toList())
        assertEquals("Mozilla/5.0", out["User-Agent"])
    }

    @Test
    fun dropsInvalidNamesAndInjectedLineBreaks() {
        val out = sanitize(
            "Bad Name" to "x",
            "" to "x",
            "X:Y" to "x",
            "Referer" to "https://a.example/\r\nHost: evil.example",
            "X-Lf" to "a\nb",
            "X-Nul" to "a\u0000b",
            "X-Utf" to "caf\u00e9",
            "X-Ok" to "a\tb",
        )
        assertEquals(mapOf("X-Ok" to "a\tb"), out)
    }

    @Test
    fun dropsHopByHopFramingAndAppHeadersInAnyCase() {
        val blocked = listOf(
            "Host", "content-length", "Transfer-Encoding", "Connection", "Keep-Alive", "TE", "Trailer",
            "Upgrade", "Expect", "Range", "If-Range", "Accept-Encoding", "Content-Encoding",
            "Proxy-Authorization", "Proxy-Connection", "x-stremapk-key", "X-STREMAPK-KEY",
        )
        val out = RequestHeaders.sanitize(blocked.map { it to "v" } + ("Origin" to "https://a.example"))
        assertEquals(mapOf("Origin" to "https://a.example"), out)
    }

    @Test
    fun firstOfRepeatedNamesWins() {
        assertEquals(mapOf("Referer" to "one"), sanitize("Referer" to "one", "referer" to "two"))
    }

    @Test
    fun countAndSizeAreCapped() {
        val many = RequestHeaders.sanitize((0 until 40).map { "X-H$it" to "v" })
        assertEquals(RequestHeaders.MAX_HEADERS, many.size)
        assertEquals("X-H0", many.keys.first())

        val long = "v".repeat(RequestHeaders.MAX_VALUE_CHARS + 1)
        assertTrue(sanitize("X-Long" to long).isEmpty())
        assertTrue(sanitize("X-${"n".repeat(RequestHeaders.MAX_NAME_CHARS)}" to "v").isEmpty())

        val big = "v".repeat(RequestHeaders.MAX_VALUE_CHARS - 10)
        val total = RequestHeaders.sanitize((0 until 8).map { "X-B$it" to big })
        assertTrue(total.entries.sumOf { it.key.length + it.value.length } <= RequestHeaders.MAX_TOTAL_CHARS)
        assertEquals(4, total.size)
    }
}
