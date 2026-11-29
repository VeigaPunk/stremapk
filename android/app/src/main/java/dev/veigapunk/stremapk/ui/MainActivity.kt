package dev.veigapunk.stremapk.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import dev.veigapunk.stremapk.BuildConfig
import dev.veigapunk.stremapk.bridge.NativeBridge
import dev.veigapunk.stremapk.web.WebAssetPathHandler

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var assetLoader: WebViewAssetLoader

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/", WebAssetPathHandler(this))
            .build()

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(false)
                userAgentString = "$userAgentString Stremapk/${BuildConfig.VERSION_NAME}"
            }
            addJavascriptInterface(NativeBridge(this@MainActivity), "StremioNative")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val url = request.url
                    if (url.host == "appassets.androidplatform.net") return false
                    runCatching {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url))
                    }
                    return true
                }
            }
            webChromeClient = WebChromeClient()
            if (BuildConfig.DEBUG) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
            val hasWeb = runCatching { assets.open("web/index.html").close() }.isSuccess
            loadUrl(
                if (hasWeb) "https://appassets.androidplatform.net/index.html"
                else "file:///android_asset/placeholder.html",
            )
        }
        setContentView(webView)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }

    fun onPlayRequested(payloadJson: String) {
        // Shell owner launches PlayerActivity with this payload.
        webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('stremapk:play-error',{detail:'player not built'}))",
            null,
        )
    }

    fun onPlayerClosed() {
        webView.evaluateJavascript(
            "window.dispatchEvent(new Event('stremapk:player-closed'))",
            null,
        )
    }

    fun evaluate(script: String) {
        webView.evaluateJavascript(script, null)
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
