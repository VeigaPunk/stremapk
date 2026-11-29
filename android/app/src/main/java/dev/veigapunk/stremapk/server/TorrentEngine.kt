package dev.veigapunk.stremapk.server

import org.libtorrent4j.*
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.settings_pack
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/** A single session, with leases so that overlapping range requests cannot evict each other. */
internal class TorrentEngine(private val root: File) : Closeable {
    private val session = SessionManager()
    private class Entry(val handle: TorrentHandle, val dir: File, val trackers: MutableSet<String>) {
        var users = 0
        var idleSince = 0L
        var selectedFiles = false
    }
    private val entries = LinkedHashMap<String, Entry>(4, 0.75f, true)

    init {
        // This directory belongs exclusively to this server. Reclaim abandoned sessions after process death.
        clearCache(root.toPath())
        Files.createDirectories(root.toPath())
        val settings = SettingsPack().connectionsLimit(MAX_CONNECTIONS).listenInterfaces("0.0.0.0:0,[::]:0")
            .setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            .setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
            .setInteger(settings_pack.int_types.handshake_timeout.swigValue(), HANDSHAKE_SECONDS)
            .setInteger(settings_pack.int_types.request_timeout.swigValue(), REQUEST_SECONDS)
            .stopTrackerTimeout(1)
        // Avoid process-wide mmap fault handlers in the VM hosting both WebView and the player.
        session.start(SessionParams(settings).apply { setPosixDiskIO() })
    }

    @Synchronized
    private fun acquire(path: TorrentPath): Entry {
        val entry = entries[path.hash] ?: run {
            if (entries.size >= 4) {
                val idle = entries.entries.firstOrNull { it.value.users == 0 }
                    ?: throw HttpFailure(503, "Too many active torrents")
                session.remove(idle.value.handle, SessionHandle.DELETE_FILES)
                entries.remove(idle.key)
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

    @Synchronized
    fun pauseIdle(now: Long) {
        for (entry in entries.values) {
            if (entry.idleSince != 0L && now - entry.idleSince >= TimeUnit.SECONDS.toNanos(15)) {
                entry.handle.pause()
                entry.idleSince = 0L
            }
        }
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

    fun serve(path: TorrentPath, rangeHeader: String?, reply: HttpReply) {
        val entry = acquire(path)
        try {
            val handle = entry.handle
            val metadataDeadline = timeout(METADATA_SECONDS)
            var info = handle.torrentFile()
            while (info == null || !info.isValid) {
                waitForData(metadataDeadline, "Metadata unavailable", handle)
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
            val bytes = byteRange(rangeHeader, size)
            val mime = mediaType(file.name)
            val contentRange = if (rangeHeader == null) null else "bytes ${bytes.first}-${bytes.last}/$size"
            val length = bytes.last - bytes.first + 1
            fun headers() = reply.headers(if (rangeHeader == null) 200 else 206, mime, length, contentRange)
            if (length == 0L) { headers(); return }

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
                        waitForData(deadline, "Timed out waiting for torrent data", handle)
                    }
                    var diskReadyThrough = current
                    while (diskReadyThrough < through && handle.havePiece(diskReadyThrough + 1)) ++diskReadyThrough
                    val endExclusive = minOf(bytes.last + 1, (diskReadyThrough + 1L) * pieceSize - offset)
                    while (input == null) {
                        try {
                            input = RandomAccessFile(file, "r")
                            input.seek(position)
                        } catch (_: FileNotFoundException) {
                            waitForData(deadline, "File is not readable", handle)
                        }
                    }
                    val disk = input
                    while (disk.length() < endExclusive) waitForData(deadline, "File is not readable", handle)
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

    override fun close() {
        session.stop()
        clearCache(root.toPath())
    }

    companion object {
        const val MAX_CONNECTIONS = 80
        const val HANDSHAKE_SECONDS = 10
        const val REQUEST_SECONDS = 10
        const val METADATA_SECONDS = 35
        const val READ_SECONDS = 20

        private val DEFAULT_TRACKERS = listOf("udp://tracker.opentrackr.org:1337/announce", "udp://open.demonii.com:1337/announce")

        private fun timeout(seconds: Int) = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
        private fun waitForData(deadline: Long, reason: String, handle: TorrentHandle) {
            if (!handle.isValid) throw HttpFailure(503, "Torrent no longer available")
            // The Java wrapper caches and mutates its last status; concurrent range probes share this handle.
            val status = synchronized(handle) { handle.status() }
            if (status.errorCode().isError) throw HttpFailure(503, "Torrent storage or transport error")
            if (System.nanoTime() - deadline >= 0) {
                throw HttpFailure(503, if (status.numPeers() == 0) "$reason (no connected peers)" else reason)
            }
            Thread.sleep(100)
        }

        private fun clearCache(dir: Path) {
            if (!Files.exists(dir)) return
            // walkFileTree does not follow symlinks (torrent metadata is untrusted).
            Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(path: Path, exc: java.io.IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(path)
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
