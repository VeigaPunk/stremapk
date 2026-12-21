package dev.veigapunk.stremapk.player

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.lang.ref.WeakReference

/**
 * Native full-screen player launched by `StremioNative.play`. The web player
 * route stays mounted underneath in MainActivity and receives progress.
 */
class PlayerActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()

        if (!viewModel.load(intent.getStringExtra(EXTRA_PAYLOAD))) {
            finish()
            return
        }
        current = WeakReference(this)
        setContent { PlayerScreen(viewModel, onBack = ::finish) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.load(intent.getStringExtra(EXTRA_PAYLOAD))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = playerKey(keyCode)
        if (key != null && viewModel.onKey(key, repeated = event.repeatCount > 0)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStop() {
        viewModel.onBackground()
        super.onStop()
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val EXTRA_PAYLOAD = "dev.veigapunk.stremapk.PLAY_PAYLOAD"

        /** Main-thread only; weak so a finished player is never retained. */
        private var current: WeakReference<PlayerActivity>? = null

        fun intent(context: Context, payloadJson: String): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_PAYLOAD, payloadJson)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** `StremioNative.closePlayer()`; no-op when no player is open. */
        fun closeFromWeb() {
            val activity = current?.get() ?: return
            activity.viewModel.markClosedByWeb()
            activity.finish()
        }
    }
}
