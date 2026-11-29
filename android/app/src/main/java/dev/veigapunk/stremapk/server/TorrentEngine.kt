package dev.veigapunk.stremapk.server

import org.libtorrent4j.*
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.settings_pack
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/** A single session, with leases so that overlapping range requests cannot evict each other. */
internal class TorrentEngine(private val root: File, settings: ServerSettings) : Closeable {
    private val session = SessionManager()
    private class Entry(val handle: TorrentHandle, val dir: File, val trackers: MutableSet<String>) {
        var users = 0
        var idleSince = 0L
        var selectedFiles = false
    }
    private val entries = LinkedHashMap<String, Entry>(4, 0.75f, true)
    @Volatile private var cacheBudget: Long? = settings.cacheSize
    private var connections = settings.btMaxConnections

    // The session opens peer sockets and joins the DHT, so it starts with the first
    // torrent request rather than with the app, and the DHT stops again once every
    // torrent is idle. Guarded by this object's lock.
    private var started = false
    private var dhtRunning = false

    init {
        // This directory belongs exclusively to this server. Reclaim abandoned sessions after process death.
        clearCache(root.toPath())
        Files.createDirectories(root.toPath())
    }

    private fun ensureNetwork() {
        if (started) {
            if (!dhtRunning) setDht(true)
            return
        }
        val pack = SettingsPack().connectionsLimit(connections).listenInterfaces("0.0.0.0:0,[::]:0")
            .setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            // A phone on someone else's network must not open router port mappings, and
            // must not multicast the info-hashes it streams to everyone on the LAN.
            .setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
            .setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
            .setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
            .setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
            .setInteger(settings_pack.int_types.handshake_timeout.swigValue(), HANDSHAKE_SECONDS)
            .setInteger(settings_pack.int_types.request_timeout.swigValue(), REQUEST_SECONDS)
            .stopTrackerTimeout(1)
        // Avoid process-wide mmap fault handlers in the VM hosting both WebView and the player.
        session.start(SessionParams(pack).apply { setPosixDiskIO() })
        started = true
        dhtRunning = true
    }

    private fun setDht(on: Boolean) {
        session.applySettings(SettingsPack().setBoolean(settings_pack.bool_types.enable_dht.swigValue(), on))
        dhtRunning = on
    }

    /** Settings > Streaming changed the profile or cache size (POST /settings). */
    @Synchronized
    fun apply(settings: ServerSettings) {
        cacheBudget = settings.cacheSize
        connections = settings.btMaxConnections
        if (!started) return
        session.applySettings(SettingsPack().connectionsLimit(connections))
        evictOverBudget()
    }

    @Synchronized
    private fun acquire(path: TorrentPath): Entry {
        ensureNetwork()
        entries[path.hash]?.let { stale ->
            // A torrent that hit a storage or transport error stays broken; start it afresh.
            if (stale.users == 0 && (!stale.handle.isValid || statusOf(stale.handle).errorCode().isError)) remove(path.hash, stale)
        }
        val entry = entries[path.hash] ?: run {
            if (entries.size >= MAX_TORRENTS) {
                val idle = entries.entries.firstOrNull { it.value.users == 0 }
                    ?: throw HttpFailure(503, "Too many active torrents")
                remove(idle.key, idle.value)
            }
            val params = AddTorrentParams.parseMagnetUri("magnet:?xt=urn:btih:${path.hash}")
            val dir = Files.createTempDirectory(root.toPath(), path.hash).toFile()
            params.savePath = dir.absolutePath
            val trackers = path.trackers.ifEmpty { DEFAULT_TRACKERS }
            params.trackers = trackers
            params.flags = params.flags.and_(TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.PAUSED).inv())
                .or_(TorrentFlags.SEQUENTIAL_DOWNLOAD).or_(TorrentFlags.UPLOAD_MODE)
            val error = error_code()
            val handle = TorrentHandle(session.swig().add_torrent(params.swig(), error))
            if (error.value() != 0 || !handle.isValid) throw HttpFailure(503, "Could not add torrent")
            Entry(handle, dir, trackers.toMutableSet()).also { entries[path.hash] = it }
        }
        for (url in path.trackers) {
            if (entry.trackers.size < 128 && entry.trackers.add(url)) entry.handle.addTracker(AnnounceEntry(url))
        }
        if (entry.users++ == 0) {
            entry.idleSince = 0L
            entry.handle.resume()
        }
        return entry
    }

    @Synchronized
    private fun release(entry: Entry) {
        if (--entry.users == 0) {
            entry.handle.clearPieceDeadlines()
            // A player's next byte-range probe often follows immediately. Keep its swarm warm.
            entry.idleSince = System.nanoTime()
        }
    }

    /** Called from the accept loop: stop idle swarms (no seeding in the background) and trim the cache. */
    @Synchronized
    fun pauseIdle(now: Long) {
        var paused = false
        for (entry in entries.values) {
            if (entry.idleSince != 0L && now - entry.idleSince >= TimeUnit.SECONDS.toNanos(IDLE_SECONDS)) {
                entry.handle.pause()
                entry.idleSince = 0L
                paused = true
            }
        }
        if (paused) evictOverBudget()
        if (dhtRunning && entries.values.none { it.users > 0 || it.idleSince != 0L }) setDht(false)
    }

    private fun evictOverBudget() {
        val budget = cacheBudget ?: return
        // Paused-but-kept entries have idleSince == 0 and users == 0; warm ones are not evicted yet.
        val plan = entries.map { (hash, entry) ->
            Triple(hash, entry.users == 0 && entry.idleSince == 0L, if (entry.handle.isValid) statusOf(entry.handle).totalDone() else 0L)
        }
        for (hash in evictionOrder(plan, budget)) entries[hash]?.let { remove(hash, it) }
    }

    private fun remove(hash: String, entry: Entry) {
        entries.remove(hash)
        if (entry.handle.isValid) session.remove(entry.handle, SessionHandle.DELETE_FILES)
    }

    @Synchronized
    private fun select(entry: Entry, index: Int, count: Int) {
        if (entry.selectedFiles) {
            entry.handle.filePriority(index, Priority.DEFAULT)
        } else {
            // Filtering out *all* files at magnet-add time marks the torrent finished and
            // can disconnect the only metadata peer before the requested file is known.
            val priorities = Array(count) { if (it == index) Priority.DEFAULT else Priority.IGNORE }
            entry.handle.prioritizeFiles(priorities)
            entry.handle.unsetFlags(TorrentFlags.UPLOAD_MODE)
            entry.selectedFiles = true
        }
    }

    /** Streams the requested range; with [headOnly] answers once the size is known, without data. */
    fun serve(path: TorrentPath, rangeHeader: String?, reply: HttpReply, headOnly: Boolean = false) {
        val entry = acquire(path)
        try {
            val handle = entry.handle
            val metadataDeadline = timeout(METADATA_SECONDS)
            // A torrent added right after the session starts announces before the listen
            // sockets and the DHT are up, and would otherwise wait a whole tracker interval.
            // Trackers' own minimum interval still applies to these repeats.
            var nudge = timeout(ANNOUNCE_NUDGE_SECONDS)
            var info = handle.torrentFile()
            while (info == null || !info.isValid) {
                waitForData(metadataDeadline, "Metadata unavailable", handle, reply)
                if (System.nanoTime() - nudge >= 0) {
                    handle.forceReannounce()
                    handle.forceDHTAnnounce()
                    nudge = timeout(ANNOUNCE_NUDGE_SECONDS)
                }
                info = handle.torrentFile()
            }
            val files = info.files()
            val index = chooseFile(files.numFiles(), path.index) { i ->
                if (files.padFileAt(i) || files.fileFlags(i).and_(FileStorage.FLAG_SYMLINK).non_zero() ||
                    (path.includes.isNotEmpty() && !matchesFilename(files.filePath(i), path.includes))) -1L
                else files.fileSize(i)
            }
            // Android exposes cacheDir through /data/user/0, which canonicalizes to
            // /data/data; compare against the canonical save directory, not the raw path.
            val saveDir = entry.dir.canonicalFile
            val file = File(saveDir, files.filePath(index)).canonicalFile
            if (!file.toPath().startsWith(saveDir.toPath()) || file == saveDir) throw HttpFailure(404, "Unsafe file path")
            val size = files.fileSize(index)
            val range = byteRange(rangeHeader, size)
            val bytes = range ?: (0L until size)
            val mime = mediaType(file.name)
            val contentRange = if (range == null) null else "bytes ${bytes.first}-${bytes.last}/$size"
            val length = bytes.last - bytes.first + 1
            fun headers() = reply.headers(if (range == null) 200 else 206, mime, length, contentRange)
            if (length == 0L || headOnly) { headers(); return }

            val offset = files.fileOffset(index)
            val pieceSize = info.pieceLength()
            fun piece(position: Long) = ((offset + position) / pieceSize).toInt()
            val last = piece(bytes.last)
            select(entry, index, files.numFiles())
            handle.setSequentialRange(piece(bytes.first), last)
            var input: RandomAccessFile? = null
            try {
                val buffer = ByteArray(minOf(length, 64L * 1024).toInt())
                var position = bytes.first
                var scheduledThrough = -1
                while (position <= bytes.last) {
                    val current = piece(position)
                    val through = current + minOf(last - current, 7)
                    for (p in maxOf(current, scheduledThrough + 1)..through) {
                        if (!handle.havePiece(p)) handle.setPieceDeadline(p, (p - current) * 100)
                    }
                    scheduledThrough = through
                    val deadline = timeout(READ_SECONDS)
                    // The POSIX backend writes synchronously and hashes by rereading storage.
                    // File length alone is never evidence that a sparse piece is readable.
                    while (handle.filePriority(index) == Priority.IGNORE || !handle.havePiece(current)) {
                        waitForData(deadline, "Timed out waiting for torrent data", handle, reply)
                    }
                    var diskReadyThrough = current
                    while (diskReadyThrough < through && handle.havePiece(diskReadyThrough + 1)) ++diskReadyThrough
                    val endExclusive = minOf(bytes.last + 1, (diskReadyThrough + 1L) * pieceSize - offset)
                    while (input == null) {
                        try {
                            input = RandomAccessFile(file, "r")
                            input.seek(position)
                        } catch (_: FileNotFoundException) {
                            waitForData(deadline, "File is not readable", handle, reply)
                        }
                    }
                    val disk = input
                    while (disk.length() < endExclusive) waitForData(deadline, "File is not readable", handle, reply)
                    while (position < endExclusive) {
                        val count = minOf(endExclusive - position, buffer.size.toLong()).toInt()
                        disk.readFully(buffer, 0, count)
                        if (!reply.committed) headers()
                        reply.write(buffer, count)
                        position += count
                    }
                }
            } finally {
                input?.close()
            }
        } finally {
            release(entry)
        }
    }

    @Synchronized
    override fun close() {
        if (started) session.stop()
        clearCache(root.toPath())
    }

    companion object {
        const val HANDSHAKE_SECONDS = 10
        const val REQUEST_SECONDS = 10
        const val METADATA_SECONDS = 35
        const val ANNOUNCE_NUDGE_SECONDS = 3
        const val READ_SECONDS = 20
        const val IDLE_SECONDS = 15L
        const val MAX_TORRENTS = 4

        /** Announced to only when a stream carries no trackers of its own (see docs/fdroid.md). */
        private val DEFAULT_TRACKERS = listOf("udp://tracker.opentrackr.org:1337/announce", "udp://open.demonii.com:1337/announce")

        private fun timeout(seconds: Int) = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())

        // The Java wrapper caches and mutates its last status; concurrent range probes share this handle.
        private fun statusOf(handle: TorrentHandle): TorrentStatus = synchronized(handle) { handle.status() }

        private fun waitForData(deadline: Long, reason: String, handle: TorrentHandle, reply: HttpReply) {
            // A player that seeks closes its connection; stop holding the lease and a worker for it.
            if (reply.clientClosed()) throw IOException("Client closed the connection")
            if (!handle.isValid) throw HttpFailure(503, "Torrent no longer available")
            val status = statusOf(handle)
            if (status.errorCode().isError) throw HttpFailure(503, "Torrent storage or transport error")
            if (System.nanoTime() - deadline >= 0) {
                throw HttpFailure(503, if (status.numPeers() == 0) "$reason (no connected peers)" else reason)
            }
            Thread.sleep(100)
        }

        /** Best effort: one undeletable file must not keep the server from starting. */
        private fun clearCache(dir: Path) {
            if (!Files.exists(dir)) return
            // walkFileTree does not follow symlinks (torrent metadata is untrusted).
            Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    try { Files.delete(file) } catch (_: IOException) { }
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                override fun postVisitDirectory(path: Path, exc: IOException?): FileVisitResult {
                    try { Files.delete(path) } catch (_: IOException) { }
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
