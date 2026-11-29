package dev.veigapunk.stremapk.ui

import dev.veigapunk.stremapk.web.WebAssetPathHandler
import org.junit.Assert.*
import org.junit.Test

class ShellPolicyTest {
    @Test fun ordinaryDeepLinksMapOntoTheHashRouter() {
        assertEquals("#/detail/movie/tt0111161", DeepLinks.toHash("stremio:///detail/movie/tt0111161"))
        assertEquals("#/", DeepLinks.toHash("stremio://"))
        assertEquals("#/detail/series/tt1?season=2", DeepLinks.toHash("stremio:///detail/series/tt1?season=2"))
        assertEquals(
            "#/addons?addon=https%3A%2F%2Faddon.example%2Fmanifest.json",
            DeepLinks.toHash("stremio://addon.example/manifest.json"),
        )
        assertNull(DeepLinks.toHash("https://example.org"))
        assertNull(DeepLinks.toHash(null))
    }

    @Test fun externalPlayerLinksOpenTheTitleInsteadOfPlaying() {
        val stream = "eAEBAAD%2F%2F"
        assertEquals(
            "#/detail/series/tt0944947/tt0944947%3A1%3A1",
            DeepLinks.toHash("stremio:///player/$stream/https%3A%2F%2Fa.example%2Fmanifest.json/https%3A%2F%2Fm.example%2Fmanifest.json/series/tt0944947/tt0944947%3A1%3A1"),
        )
        assertEquals("#/detail/movie/tt1", DeepLinks.toHash("stremio:///player/$stream/t/m/movie/tt1"))
        assertEquals("#/", DeepLinks.toHash("stremio:///player/$stream"))
        assertEquals("#/", DeepLinks.toHash("stremio:///#/player/$stream"))
    }

    @Test fun deepLinksCannotRepointTheStreamingServer() {
        assertEquals("#/board", DeepLinks.toHash("stremio:///board?streamingServerUrl=http%3A%2F%2F127.0.0.1%3A9999%2F"))
        assertEquals("#/board?a=1", DeepLinks.toHash("stremio:///board?a=1&StreamingServerURL=x"))
        assertEquals("#/board", DeepLinks.toHash("stremio:///board?streamingServer%55rl=x"))
        assertEquals("#/board", DeepLinks.toHash("stremio:///board?%zz=x"))
    }

    @Test fun dotSegmentsDoNotReachARoute() {
        assertEquals("#/", DeepLinks.toHash("stremio:///x/../player/abc"))
    }

    @Test fun webViewFloor() {
        assertEquals(133, WebViewSupport.major("133.0.6943.137"))
        assertNull(WebViewSupport.major(null))
        assertNull(WebViewSupport.major("unknown"))
        assertTrue(WebViewSupport.isSupported("96.0.4664.104"))
        assertFalse(WebViewSupport.isSupported("95.0.4638.74"))
        assertFalse(WebViewSupport.isSupported("58.0.3029.125"))
        assertTrue(WebViewSupport.isSupported(null))
    }

    @Test fun assetPathsStayInsideTheirRoot() {
        assertTrue(WebAssetPathHandler.isSafeAssetPath("licenses/index.json"))
        assertTrue(WebAssetPathHandler.isSafeAssetPath("9f0c/scripts/main.js"))
        for (bad in listOf("../AndroidManifest.xml", "licenses/../web/index.html", "a//b", "./x", "a\\..\\b", "x\u0000.js")) {
            assertFalse(bad, WebAssetPathHandler.isSafeAssetPath(bad))
        }
    }
}
