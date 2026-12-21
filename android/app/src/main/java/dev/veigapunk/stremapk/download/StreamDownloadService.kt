package dev.veigapunk.stremapk.download

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import dev.veigapunk.stremapk.R
import dev.veigapunk.stremapk.bridge.PlayerPayload
import dev.veigapunk.stremapk.player.StreamDataSources
import dev.veigapunk.stremapk.server.StreamingServer
import dev.veigapunk.stremapk.server.isLocalServerUrl
import dev.veigapunk.stremapk.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * Saves the stream the player is showing. The transfer must run in this process:
 * torrent bytes come from the in-process streaming server and need its loopback
 * stream key, and a foreground service keeps the app from being frozen mid-transfer
 * when the player is left. There is one download at a time.
 */
@OptIn(UnstableApi::class)
class StreamDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notifications: NotificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val cancelIntent: PendingIntent by lazy {
        PendingIntent.getService(
            this,
            0,
            Intent(this, StreamDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Brings the app back as it was, player included, like its launcher icon. */
    private val openAppIntent: PendingIntent by lazy { activityIntent(REQUEST_APP, MainActivity.resumeIntent(this)) }

    private var job: Job? = null
    private var payload: PlayerPayload? = null
    private var url = ""
    @Volatile private var name: String? = null
    @Volatile private var written = 0L
    @Volatile private var total = -1L
    @Volatile private var output: Output? = null

    /** The finished file, for the notification that opens it; null on Android 8-9. */
    @Volatile private var sinkUri: Uri? = null
    private var containerMime: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastProgressAt = 0L

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_CANCEL -> cancel()
            else -> if (job?.isActive != true) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        val parsed = PlayerPayload.parse(intent.getStringExtra(EXTRA_PAYLOAD))
        val current = parsed.getOrNull()
        if (current == null) {
            // A startForegroundService caller must get a foreground notification even when
            // the request is invalid; otherwise the system kills the app after 5 s.
            ServiceCompat.startForeground(this, NOTIFICATION_ID, progressNotification("Download", 0, -1), foregroundType())
            finish(DownloadState.Failed("", parsed.exceptionOrNull()?.message ?: "Invalid download request"))
            return
        }
        val active = job?.isActive == true
        val title = if (active) name ?: payload?.title ?: current.title else current.title
        ServiceCompat.startForeground(this, NOTIFICATION_ID, progressNotification(title, written, total), foregroundType())
        if (active) return
        // A retry from the notification comes straight here, not through StreamDownload.start.
        StreamDownload.update(DownloadState.Running(current.url, current.title, 0, -1))
        notifications.cancel(FINAL_NOTIFICATION_ID)

        url = current.url
        payload = current
        name = null
        written = 0
        total = -1
        output = null
        sinkUri = null
        containerMime = intent.getStringExtra(EXTRA_CONTAINER)
        job = scope.launch {
            acquireLocks()
            // After a process restart the local server may still be starting; it would refuse
            // a request sent before it can check the stream key.
            if (isLocalServerUrl(current.url)) StreamingServer.awaitReady(SERVER_TIMEOUT_MS)
            val outcome = try {
                transfer(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DownloadState.Failed(current.url, e.message ?: e.javaClass.simpleName)
            } finally {
                releaseLocks()
                output?.let { runCatching { it.stream.close() } }
            }
            finish(outcome)
        }
    }

    private fun cancel() {
        val running = job
        // The transfer ends at its next read, which a stalled source can hold for a while.
        if (running?.isActive == true) notifications.notify(NOTIFICATION_ID, cancellingNotification())
        scope.launch {
            running?.cancelAndJoin()
            discardOutput()
            // Idle last: a new download may be requested the moment the slot is free, and
            // it must reach a fresh service, not one that is about to stop itself.
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            StreamDownload.update(DownloadState.Idle)
        }
    }

    /**
     * Android 15 stops a `dataSync` service after six hours a day; surface that as a
     * failure instead of leaving the player's state on "Downloading" forever.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val message = "Android's background time limit stopped the download"
        val running = job
        job = null
        running?.cancel()
        discardOutput()
        StreamDownload.update(DownloadState.Failed(url, message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        // No retry: Android refuses another background transfer until the app is opened.
        notifications.notify(FINAL_NOTIFICATION_ID, failedNotification(message, retry = null))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) super.onTimeout(startId, fgsType)
        stopSelf()
    }

    override fun onDestroy() {
        // Only this instance's own unfinished transfer: a newer instance may already own the slot.
        val interrupted = job?.isActive == true && StreamDownload.state.value is DownloadState.Running
        scope.cancel()
        if (interrupted) {
            discardOutput()
            StreamDownload.update(DownloadState.Idle)
        }
        super.onDestroy()
    }

    private suspend fun transfer(payload: PlayerPayload): DownloadState {
        val factory = StreamDataSources.factory(applicationContext, payload)
        val buffer = ByteArray(BUFFER_BYTES)
        var failures = 0
        while (true) {
            val source = factory.createDataSource()
            try {
                val length = source.open(DataSpec.Builder().setUri(payload.url).setPosition(written).build())
                if (output == null) {
                    // The first successful open knows the response headers, and [written] is
                    // still zero, so the length is the whole file.
                    total = if (length != C.LENGTH_UNSET.toLong()) length else -1L
                    val chosen = DownloadName.of(
                        payload.title,
                        payload.subtitle,
                        payload.url,
                        header(source.responseHeaders, "Content-Type"),
                        header(source.responseHeaders, "Content-Disposition"),
                        containerMime,
                    )
                    if (total > 0 && freeBytes() < total) {
                        return DownloadState.Failed(payload.url, "Not enough free storage")
                    }
                    val sink = storage { openOutput(chosen) }
                    output = sink
                    name = sink.name
                    publishProgress(force = true)
                }
                while (true) {
                    val read = source.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) {
                        if (total == -1L || written >= total) return complete(payload)
                        throw IOException("The stream ended early")
                    }
                    val sink = output?.stream ?: throw IOException("The download file is gone")
                    storage { sink.write(buffer, 0, read) }
                    written += read
                    failures = 0
                    currentCoroutineContext().ensureActive()
                    publishProgress()
                }
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                currentCoroutineContext().ensureActive()
                if (e.responseCode == 416 && written > 0 && (total == -1L || written >= total)) {
                    return complete(payload)
                }
                if (e.responseCode in 400..499) {
                    discardOutput()
                    return DownloadState.Failed(payload.url, "The source answered HTTP ${e.responseCode}")
                }
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                discardOutput()
                return DownloadState.Failed(payload.url, e.message ?: e.javaClass.simpleName)
            } finally {
                runCatching { source.close() }
            }

            failures += 1
            if (failures > MAX_FAILURES) {
                discardOutput()
                return DownloadState.Failed(payload.url, "The source stopped answering")
            }
            // The next open asks for the same position, so the transfer resumes where it
            // stopped; a host that ignores Range is skipped by the data source itself.
            delay(minOf(MAX_RETRY_DELAY_MS, 2_000L shl (failures - 1)))
        }
    }

    /**
     * Runs a file operation. Its failure must not look like the source's [IOException]: a
     * retry cannot free the disk, and it would append after a partly written block.
     */
    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw StorageException(e)
    }

    private fun complete(payload: PlayerPayload): DownloadState {
        val sink = output ?: return DownloadState.Failed(payload.url, "The download did not start")
        output = null
        sinkUri = sink.uri
        val saved = try {
            sink.stream.flush() // The last block may be the one that fills the disk.
            sink.stream.close()
            sink.commit()
        } catch (e: Exception) {
            runCatching { sink.discard() }
            return DownloadState.Failed(payload.url, e.message ?: "The file could not be written")
        }
        return DownloadState.Done(payload.url, saved, sink.location)
    }

    private fun finish(state: DownloadState) {
        StreamDownload.update(state)
        stopForeground(STOP_FOREGROUND_REMOVE)
        when (state) {
            is DownloadState.Done -> notifications.notify(FINAL_NOTIFICATION_ID, doneNotification(state.name, sinkUri))
            is DownloadState.Failed -> {
                discardOutput()
                notifications.notify(FINAL_NOTIFICATION_ID, failedNotification(state.message, payload))
            }
            else -> Unit
        }
        stopSelf()
    }

    private fun publishProgress(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastProgressAt < PROGRESS_INTERVAL_MS) return
        lastProgressAt = now
        val title = name ?: payload?.title ?: "Download"
        StreamDownload.update(DownloadState.Running(url, title, written, total))
        notifications.notify(NOTIFICATION_ID, progressNotification(title, written, total))
    }

    private fun discardOutput() {
        val sink = output ?: return
        output = null
        runCatching { sink.stream.close() }
        runCatching { sink.discard() }
    }

    private fun openOutput(name: String): Output =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) downloadsOutput(name) else legacyOutput(name)

    /** Android 10+: MediaStore owns the file, no storage permission; `IS_PENDING` hides it until complete. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun downloadsOutput(name: String): Output {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = contentResolver.insert(collection, values) ?: throw IOException("Cannot create the download file")
        val stream = try {
            contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open the download file")
        } catch (e: Exception) {
            runCatching { contentResolver.delete(uri, null, null) }
            throw e
        }
        return Output(
            name = name,
            stream = stream.buffered(BUFFER_BYTES),
            location = RELATIVE_PATH,
            uri = uri,
            commit = {
                contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                )
                // MediaStore renames a duplicate ("Film (1).mkv") when it publishes the file.
                runCatching {
                    contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                }.getOrNull() ?: name
            },
            discard = { contentResolver.delete(uri, null, null) },
        )
    }

    /** Android 8-9: the app's own external Download folder, also without a storage permission. */
    private fun legacyOutput(name: String): Output {
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IOException("External storage is not available")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create the download folder")
        val file = uniqueFile(dir, name)
        return Output(
            name = file.name,
            stream = file.outputStream().buffered(BUFFER_BYTES),
            location = dir.absolutePath,
            commit = { file.name },
            discard = { file.delete() },
        )
    }

    private fun uniqueFile(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        for (n in 2..MAX_DUPLICATES) {
            val candidate = File(dir, "$base ($n)$ext")
            if (!candidate.exists()) return candidate
        }
        throw IOException("Too many files named $name")
    }

    private fun mimeType(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    @Suppress("DEPRECATION") // The primary external volume is where MediaStore writes on every API level.
    private fun freeBytes(): Long = try {
        StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes
    } catch (_: Exception) {
        Long.MAX_VALUE
    }

    @Suppress("DEPRECATION") // WIFI_MODE_FULL_HIGH_PERF is the only high-performance mode on API 26.
    private fun acquireLocks() {
        getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, LOCK_TAG)?.let { lock ->
            lock.setReferenceCounted(false)
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
        }
        applicationContext.getSystemService(WifiManager::class.java)?.let { wifi ->
            wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, LOCK_TAG)?.let { lock ->
                lock.setReferenceCounted(false)
                lock.acquire()
                wifiLock = lock
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

    private fun progressNotification(title: String, bytes: Long, total: Long): Notification {
        val percent = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else 0
        val text = if (total > 0) {
            "$percent% · ${formatBytes(bytes)} of ${formatBytes(total)}"
        } else {
            formatBytes(bytes)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_player_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, percent, total <= 0)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun cancellingNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_player_download)
            .setContentTitle(name ?: payload?.title ?: "Download")
            .setContentText("Cancelling")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    /** A tap plays the file in an app of the user's choice; the action opens the folder list. */
    private fun doneNotification(name: String, file: Uri?): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_player_download)
            .setContentTitle("Download complete")
            .setContentText(name)
            .setAutoCancel(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val list = activityIntent(REQUEST_LIST, Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
            if (file == null) {
                builder.setContentIntent(list)
            } else {
                // The chooser says so when no installed app can open the file.
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(file, mimeType(name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                builder.setContentIntent(activityIntent(REQUEST_OPEN, Intent.createChooser(view, name)))
                builder.addAction(0, "Show downloads", list)
            }
        }
        return builder.build()
    }

    private fun activityIntent(request: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(this, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** [retry] is the request that failed; null shows no Retry button. */
    private fun failedNotification(message: String, retry: PlayerPayload?): Notification {
        val title = retry?.let { "Download failed: ${it.title}" } ?: "Download failed"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_player_download)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openAppIntent)
            .setAutoCancel(true)
        if (retry != null) {
            val again = Intent(this, StreamDownloadService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PAYLOAD, retry.forDownload().toJson())
                .putExtra(EXTRA_CONTAINER, containerMime)
            builder.addAction(
                0,
                "Retry",
                PendingIntent.getForegroundService(
                    this,
                    REQUEST_RETRY,
                    again,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        return builder.build()
    }

    private fun header(headers: Map<String, List<String>>, name: String): String? =
        headers.entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < UNITS.lastIndex) {
            value /= 1024
            unit += 1
        }
        return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, UNITS[unit])
    }

    private class StorageException(cause: IOException) :
        Exception(cause.message ?: "The file could not be written", cause)

    /** [commit] publishes the file and returns the name it was saved under. */
    private class Output(
        val name: String,
        val stream: OutputStream,
        val location: String,
        val uri: Uri? = null,
        val commit: () -> String,
        val discard: () -> Unit,
    )

    internal companion object {
        const val ACTION_START = "dev.veigapunk.stremapk.download.START"
        const val ACTION_CANCEL = "dev.veigapunk.stremapk.download.CANCEL"
        const val EXTRA_PAYLOAD = "payload"
        const val EXTRA_CONTAINER = "containerMime"

        private const val REQUEST_APP = 1
        private const val REQUEST_LIST = 2
        private const val REQUEST_OPEN = 3
        private const val REQUEST_RETRY = 4
        private const val SERVER_TIMEOUT_MS = 10_000L
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 1
        private const val FINAL_NOTIFICATION_ID = 2
        private const val RELATIVE_PATH = "Download/Stremapk"
        private const val LOCK_TAG = "stremapk:download"
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 1_000L
        private const val MAX_FAILURES = 10
        private const val MAX_RETRY_DELAY_MS = 30_000L
        private const val MAX_DUPLICATES = 9999
        private val UNITS = arrayOf("B", "KB", "MB", "GB", "TB")
    }
}
