package dev.veigapunk.stremapk

import android.app.Application
import dev.veigapunk.stremapk.server.StreamingServer

class StremapkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StreamingServer.start(this)
    }

    override fun onTerminate() {
        StreamingServer.stop()
        super.onTerminate()
    }
}
