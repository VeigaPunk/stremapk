package dev.veigapunk.stremapk.ui

import android.app.Activity
import android.os.Bundle

/**
 * Receives `stremio://` links from other apps and hands them to the running [MainActivity].
 *
 * MainActivity is not `singleTask`: a `singleTask` root destroys every activity above it
 * when the launcher icon is tapped, so returning to the app from the home screen closed a
 * backgrounded player. A link still reuses the one web app and core instead of starting a
 * second WebView on top of the player ([MainActivity.linkIntent]).
 */
class DeepLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { startActivity(MainActivity.linkIntent(this, it)) }
        finish()
    }
}
