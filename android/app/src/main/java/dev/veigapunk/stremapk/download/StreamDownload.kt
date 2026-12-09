package dev.veigapunk.stremapk.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.veigapunk.stremapk.bridge.PlayerPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface DownloadState {
    data object Idle : DownloadState

    /** [total] is -1 while or when the size is unknown. */
    data class Running(val url: String, val name: String, val bytes: Long, val total: Long) : DownloadState

    /** [location] is user-readable, e.g. `Download/Stremapk`. */
    data class Done(val url: String, val name: String, val location: String) : DownloadState

    data class Failed(val url: String, val message: String) : DownloadState
}

/** Process-wide state of the single download slot; the service writes it, the player reads it. */
object StreamDownload {
    private val mutable = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = mutable.asStateFlow()

    internal fun update(state: DownloadState) {
        mutable.value = state
    }

    /** False when a download is already running. [containerMime] is what the player detected, a file-name hint. */
    fun start(context: Context, payload: PlayerPayload, containerMime: String?): Boolean {
        while (true) {
            val previous = mutable.value
            if (previous is DownloadState.Running) return false
            val running = DownloadState.Running(payload.url, payload.title, 0, -1)
            if (mutable.compareAndSet(previous, running)) break
        }
        val app = context.applicationContext
        ContextCompat.startForegroundService(
            app,
            Intent(app, StreamDownloadService::class.java)
                .setAction(StreamDownloadService.ACTION_START)
                .putExtra(StreamDownloadService.EXTRA_PAYLOAD, payload.toJson())
                .putExtra(StreamDownloadService.EXTRA_CONTAINER, containerMime),
        )
        return true
    }

    fun cancel(context: Context) {
        if (mutable.value !is DownloadState.Running) return
        val app = context.applicationContext
        app.startService(Intent(app, StreamDownloadService::class.java).setAction(StreamDownloadService.ACTION_CANCEL))
    }
}
