package dev.veigapunk.stremapk.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import dev.veigapunk.stremapk.BuildConfig
import dev.veigapunk.stremapk.bridge.NativeBridge
import dev.veigapunk.stremapk.bridge.WebChannel
import dev.veigapunk.stremapk.player.PlayerActivity
import dev.veigapunk.stremapk.server.StreamingServer
import dev.veigapunk.stremapk.web.WebAssetPathHandler
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private lateinit var container: FrameLayout
    private var webView: WebView? = null
    private var boot by mutableStateOf(BootState.Starting)
    private var bootDetail by mutableStateOf<String?>(null)
    private var webLoaded = false
    private var webViewAccepted = false
    private var pendingHash: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
        )
        super.onCreate(savedInstanceState)

        container = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // Edge-to-edge window, content kept clear of bars, cutouts and the IME;
        // the black container fills the area behind them.
        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
        setContentView(container)
        createWebView()
        container.addView(
            ComposeView(this).apply {
                setContent {
                    if (boot != BootState.Ready) {
                        BootScreen(
                            boot,
                            bootDetail,
                            onRetry = ::retryBoot,
                            onContinue = ::continueBoot,
                            onOpenStore = ::openWebViewStore,
                        )
                    }
                }
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        pendingHash = DeepLinks.toHash(intent?.getStringExtra(EXTRA_LINK))
        startBoot()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val view = webView
                if (view != null && view.canGoBack()) view.goBack() else finish()
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLinks.toHash(intent.getStringExtra(EXTRA_LINK))?.let(::navigateHash)
    }

    /**
     * Configuration changes are handled in place (manifest) so the web app and its core
     * survive; a new WebView picks the system font scale up only at creation, so apply it.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        webView?.settings?.textZoom = (newConfig.fontScale * 100).roundToInt()
    }

    override fun onResume() {
        super.onResume()
        // Back from the app store: re-check an updated WebView without bypassing the check.
        if (boot == BootState.WebViewOutdated && !webViewAccepted) startBoot()
    }

    override fun onDestroy() {
        destroyWebView()
        super.onDestroy()
    }

    /** Called by [NativeBridge.play] on the main thread with an already validated payload. */
    fun launchPlayer(payloadJson: String) {
        try {
            startActivity(PlayerActivity.intent(this, payloadJson))
        } catch (e: RuntimeException) {
            Log.e(TAG, "PlayerActivity launch failed", e)
            WebChannel.playError("Could not open the player: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun closePlayer() {
        PlayerActivity.closeFromWeb()
    }

    fun openExternal(url: String) {
        openExternal(url.toUri())
    }

    /** stremio-core caches the first streaming-server handshake, so wait for `/settings`. */
    private fun startBoot() {
        if (!WebAssetPathHandler.hasBundle(this)) {
            loadWeb()
            return
        }
        val webViewVersion = WebViewCompat.getCurrentWebViewPackage(this)?.versionName
        if (!webViewAccepted && !WebViewSupport.isSupported(webViewVersion)) {
            bootDetail = webViewVersion
            boot = BootState.WebViewOutdated
            return
        }
        bootDetail = null
        boot = BootState.Starting
        lifecycleScope.launch {
            if (ServerProbe.awaitSettings(SERVER_TIMEOUT_MS)) {
                loadWeb()
            } else {
                bootDetail = StreamingServer.failure
                boot = BootState.Failed
            }
        }
    }

    private fun retryBoot() {
        StreamingServer.start(applicationContext)
        startBoot()
    }

    private fun continueBoot() {
        if (boot == BootState.WebViewOutdated) {
            webViewAccepted = true
            startBoot()
        } else {
            loadWeb()
        }
    }

    /** Store page of the installed WebView provider, so Play Store or another store can update it. */
    private fun openWebViewStore() {
        val packageName = WebViewCompat.getCurrentWebViewPackage(this)?.packageName
        val playUrl = packageName?.let { "https://play.google.com/store/apps/details?id=$it" }
            ?: "https://play.google.com/store/apps"
        val uris = listOfNotNull(packageName?.let { "market://details?id=$it".toUri() }, playUrl.toUri())
        for (uri in uris) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No activity for $uri")
            } catch (e: RuntimeException) {
                Log.w(TAG, "Cannot open $uri", e)
            }
        }
    }

    private fun loadWeb() {
        boot = BootState.Ready
        if (webLoaded) return
        webLoaded = true
        webView?.loadUrl("${WebAssetPathHandler.ORIGIN}/${pendingHash.orEmpty()}")
        pendingHash = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView() {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/", WebAssetPathHandler(this))
            .build()

        val view = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                userAgentString = mobileUserAgent(userAgentString)
            }
            addJavascriptInterface(NativeBridge(this@MainActivity), "StremioNative")
            webViewClient = ShellClient(assetLoader)
            webChromeClient = if (BuildConfig.DEBUG) ConsoleLogger() else WebChromeClient()
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        container.addView(
            view,
            0,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        webView = view
        WebChannel.attach(view)
    }

    private fun destroyWebView() {
        val view = webView ?: return
        webView = null
        WebChannel.detach(view)
        container.removeView(view)
        view.destroy()
    }

    private fun navigateHash(hash: String) {
        if (!WebAssetPathHandler.hasBundle(this)) return
        if (!webLoaded) {
            pendingHash = hash
            return
        }
        val script = "location.hash=${JSONObject.quote(hash.removePrefix("#"))};"
        webView?.evaluateJavascript(script, null)
    }

    /** Only web links and mail leave the app; `intent:`, `file:`, `content:` and app schemes are dropped. */
    private fun openExternal(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme !in EXTERNAL_SCHEMES || (scheme != "mailto" && uri.host.isNullOrEmpty())) {
            Log.w(TAG, "Blocked external link with scheme $scheme")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No activity for a $scheme link")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot open a $scheme link", e)
        }
    }

    private inner class ShellClient(
        private val assetLoader: WebViewAssetLoader,
    ) : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val url = request.url
            return assetLoader.shouldInterceptRequest(url) ?: if (url.host == ASSET_HOST) {
                // appassets.androidplatform.net is a real public name; never let a miss reach the network.
                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.scheme == "https" && url.host == ASSET_HOST) return false
            if (!request.isForMainFrame) {
                // No upstream screen embeds frames; keep foreign documents (which would also
                // see window.StremioNative) out of subframes.
                return true
            }
            val hash = DeepLinks.toHash(url.toString())
            if (hash != null) navigateHash(hash) else openExternal(url)
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.e(TAG, "WebView renderer gone (crash=${detail.didCrash()}); reloading shell")
            if (view === webView) {
                destroyWebView()
                createWebView()
                if (webLoaded) webView?.loadUrl("${WebAssetPathHandler.ORIGIN}/")
            }
            return true
        }
    }

    private class ConsoleLogger : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            val line = "${message.message()} (${message.sourceId()}:${message.lineNumber()})"
            when (message.messageLevel()) {
                ConsoleMessage.MessageLevel.ERROR -> Log.e(CONSOLE_TAG, line)
                ConsoleMessage.MessageLevel.WARNING -> Log.w(CONSOLE_TAG, line)
                // Upstream logs routine state (addon URLs, core actions) at info/debug level.
                else -> if (BuildConfig.DEBUG) Log.d(CONSOLE_TAG, line)
            }
            return true
        }
    }

    companion object {
        private const val TAG = "Stremapk"
        private const val CONSOLE_TAG = "StremapkWeb"
        private const val SERVER_TIMEOUT_MS = 10_000L
        private const val EXTRA_LINK = "dev.veigapunk.stremapk.LINK"
        private val ASSET_HOST: String = WebAssetPathHandler.ORIGIN.toUri().host!!
        private val EXTERNAL_SCHEMES = setOf("http", "https", "mailto")

        /**
         * Opens [link] (`stremio://…`, mapped by [DeepLinks]) in the running app. It clears a
         * player above the web app and reuses that instance; when the app is not running it
         * starts a task whose root intent matches the launcher's, so a later tap on the
         * launcher icon resumes the task instead of stacking a second MainActivity.
         */
        fun linkIntent(context: Context, link: String): Intent =
            resumeIntent(context)
                .putExtra(EXTRA_LINK, link)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Same as a tap on the launcher icon: the app's task as it was, player included. */
        fun resumeIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Standard Chrome Mobile UA (no WebView `wv`/`Version/4.0` markers, always
         * `Mobile`) so stremio-web keeps its mobile viewport and Bowser sees a phone.
         */
        private fun mobileUserAgent(webViewUa: String): String {
            var ua = webViewUa
                .replace("; wv)", ")")
                .replace(Regex("""Version/[\d.]+ """), "")
            if (!ua.contains(" Mobile")) ua = ua.replace(" Safari/", " Mobile Safari/")
            return "$ua Stremapk/${BuildConfig.VERSION_NAME}"
        }
    }
}
