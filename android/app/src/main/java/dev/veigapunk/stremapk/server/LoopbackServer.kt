package dev.veigapunk.stremapk.server

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class LoopbackServer(private val streamKey: String) {
    @Volatile private var stopped = false
    private val ready = java.util.concurrent.CountDownLatch(1)

    fun awaitReady(timeoutMs: Long): Boolean = ready.await(timeoutMs, TimeUnit.MILLISECONDS) && !stopped
    fun requestStop() {
        stopped = true
        ready.countDown()
    }

    fun run(cache: File, appPath: File) {
        if (stopped) return
        ServerSocket().use { listener ->
            listener.reuseAddress = true
            listener.bind(InetSocketAddress("127.0.0.1", StreamingServer.PORT), 16)
            val settingsFile = File(appPath, SETTINGS_FILE)
            val state = Settings(ServerSettings.load(settingsFile), settingsFile, cache, appPath)
            TorrentEngine(cache, state.current).use { torrents ->
                val clients = ConcurrentHashMap.newKeySet<HttpReply>()
                val pool = ThreadPoolExecutor(0, MAX_WORKERS, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
                    Thread(task, "stremapk-http").apply { isDaemon = true }
                }
                try {
                    ready.countDown()
                    while (!stopped) {
                        val now = System.nanoTime()
                        // Clients first: a client that is gone has already released its torrent.
                        val busy = clients.isNotEmpty()
                        val warm = torrents.pauseIdle(now)
                        listener.soTimeout = if (busy || warm) SUPERVISE_MS else IDLE_MS
                        // Socket.soTimeout only bounds reads. Close clients that stopped consuming bytes.
                        for (client in clients) if (client.writeExpired(now)) client.socket.close()
                        val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                        val client = HttpReply(socket)
                        clients.add(client)
                        try {
                            pool.execute {
                                try { socket.use { dispatch(client, state, torrents) } }
                                finally { clients.remove(client) }
                            }
                        } catch (_: RejectedExecutionException) {
                            // No unbounded queue of sockets (or waiting magnets).
                            clients.remove(client)
                            socket.close()
                        }
                    }
                } finally {
                    clients.forEach { it.socket.close() }
                    pool.shutdownNow()
                    // Never destroy JNI session state under a worker that still holds a handle.
                    while (!pool.awaitTermination(1, TimeUnit.SECONDS)) clients.forEach { it.socket.close() }
                }
            }
        }
    }

    /** Current settings, the file they persist to, and the JSON body of `GET /settings`. */
    private class Settings(@Volatile var current: ServerSettings, val file: File, val cache: File, val appPath: File) {
        fun json() = current.toJson(cache, appPath)
    }

    private fun dispatch(reply: HttpReply, settings: Settings, torrents: TorrentEngine) {
        try {
            val request = readRequest(reply.socket)
            val head = request.head
            checkCaller(head)
            val path = head.target.rawPath
            val method = head.method
            when {
                method == "OPTIONS" -> reply.headers(204, "text/plain", 0)
                method == "POST" && path == "/settings" -> {
                    val text = String(request.body(reply.socket), Charsets.UTF_8)
                    synchronized(settings) {
                        val next = try {
                            settings.current.merge(JSONObject(text))
                        } catch (_: JSONException) {
                            throw HttpFailure(400, "Settings body must be a JSON object of numbers")
                        }
                        settings.current = next
                        torrents.apply(next)
                        try { next.save(settings.file) } catch (_: IOException) { }
                    }
                    reply.json("""{"success":true}""")
                }
                method != "GET" && method != "HEAD" -> throw HttpFailure(405, "Use GET, HEAD, POST /settings or OPTIONS")
                else -> {
                    val headOnly = method == "HEAD"
                    when (path) {
                        "/settings" -> reply.json(settings.json(), headOnly)
                        // Loopback-only: listing an interface would offer it as a remote HTTPS endpoint.
                        "/network-info" -> reply.json("""{"availableInterfaces":[]}""", headOnly)
                        "/device-info" -> reply.json("""{"availableHardwareAccelerations":[]}""", headOnly)
                        "/casting" -> reply.json("[]", headOnly)
                        "/heartbeat" -> reply.json("""{"success":true}""", headOnly)
                        else -> if (path.startsWith("/local-addon/")) {
                            val body = localAddonResponse(path) ?: throw HttpFailure(404, "Not part of the local addon")
                            reply.json(body, headOnly)
                        } else {
                            val stream = parseTorrentPath(head.target)
                            // Any app on the device can reach loopback; only our player knows this key.
                            if (!hasStreamKey(head, streamKey)) throw HttpFailure(403, "Stream key required")
                            torrents.serve(stream, head["range"], reply, headOnly)
                        }
                    }
                }
            }
        } catch (error: HttpFailure) {
            reply.fail(error)
        } catch (_: SocketTimeoutException) {
            reply.fail(HttpFailure(408, "Request timed out"))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: IOException) {
            reply.fail(HttpFailure(503, "File or connection unavailable"))
        } catch (_: RuntimeException) {
            reply.fail(HttpFailure(503, "Torrent engine unavailable"))
        }
    }

    private companion object {
        const val MAX_WORKERS = 16

        /** How long accept() waits between checks on clients and idle torrents, and with neither. */
        const val SUPERVISE_MS = 250
        const val IDLE_MS = 2_000
        const val SETTINGS_FILE = "streaming-server-settings.json"
    }
}

/** A parsed head plus the bytes already read past it; [body] reads the rest of a bounded body. */
internal class Request(val head: RequestHead, private val early: ByteArray, private val deadline: Long) {
    fun body(socket: Socket): ByteArray {
        if (head["transfer-encoding"] != null) throw HttpFailure(411, "Send a Content-Length body")
        val length = head["content-length"]?.let { value ->
            value.toIntOrNull()?.takeIf { it >= 0 } ?: throw HttpFailure(400, "Invalid Content-Length")
        } ?: throw HttpFailure(411, "Content-Length required")
        if (length > MAX_BODY) throw HttpFailure(413, "Request body too large")
        val body = early.copyOf(length)
        var used = minOf(early.size, length)
        val input = socket.getInputStream()
        while (used < length) {
            socket.soTimeout = remainingMillis(deadline)
            val count = input.read(body, used, length - used)
            if (count < 0) throw HttpFailure(400, "Incomplete request body")
            used += count
        }
        return body
    }

    companion object {
        const val MAX_BODY = 16 * 1024
    }
}

private fun remainingMillis(deadline: Long): Int {
    val timeLeft = deadline - System.nanoTime()
    if (timeLeft <= 0) throw HttpFailure(408, "Request timed out")
    return TimeUnit.NANOSECONDS.toMillis(timeLeft).coerceAtLeast(1).toInt()
}

private fun readRequest(socket: Socket): Request {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    val input: InputStream = socket.getInputStream()
    val bytes = ByteArray(16 * 1024)
    var used = 0
    var end = -1
    while (end < 0) {
        if (used == bytes.size) throw HttpFailure(431, "Request headers too large")
        socket.soTimeout = remainingMillis(deadline)
        val count = input.read(bytes, used, bytes.size - used)
        if (count < 0) throw HttpFailure(400, "Incomplete request")
        val from = maxOf(0, used - 3)
        used += count
        for (i in from..used - 4) {
            if (bytes[i] == 13.toByte() && bytes[i + 1] == 10.toByte() && bytes[i + 2] == 13.toByte() && bytes[i + 3] == 10.toByte()) { end = i; break }
        }
    }
    val head = parseRequestHead(String(bytes, 0, end, Charsets.ISO_8859_1))
    return Request(head, bytes.copyOfRange(end + 4, used), deadline)
}

internal class HttpReply(val socket: Socket) {
    var committed = false
        private set
    @Volatile private var writingSince = 0L
    private val probe = ByteArray(1)

    fun writeExpired(now: Long): Boolean {
        val start = writingSince
        return start != 0L && now - start >= TimeUnit.SECONDS.toNanos(20)
    }

    /** True once the client hung up. Only called while no response bytes are pending, before or between writes. */
    fun clientClosed(): Boolean {
        val previous = socket.soTimeout
        return try {
            socket.soTimeout = 1
            socket.getInputStream().read(probe) < 0
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        } finally {
            try { socket.soTimeout = previous } catch (_: IOException) { }
        }
    }

    fun write(bytes: ByteArray, count: Int) {
        writingSince = System.nanoTime()
        try { socket.getOutputStream().write(bytes, 0, count) } finally { writingSince = 0 }
    }

    fun headers(code: Int, type: String, length: Long, contentRange: String? = null) {
        val head = buildString {
            append("HTTP/1.1 $code ${statusText(code)}\r\nConnection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, HEAD, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Range, Content-Type\r\nAccess-Control-Allow-Private-Network: true\r\n")
            append("Access-Control-Expose-Headers: Accept-Ranges, Content-Length, Content-Range\r\nAccept-Ranges: bytes\r\n")
            append("Cache-Control: no-store\r\n")
            if (contentRange != null) append("Content-Range: $contentRange\r\n")
            if (code == 405) append("Allow: GET, HEAD, POST, OPTIONS\r\n")
            if (code != 204) append("Content-Type: $type\r\nContent-Length: $length\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)
        committed = true
        write(head, head.size)
    }

    fun json(text: String, headOnly: Boolean = false) = body(200, "application/json", text, headOnly = headOnly)

    private fun body(code: Int, type: String, text: String, contentRange: String? = null, headOnly: Boolean = false) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        headers(code, type, bytes.size.toLong(), contentRange)
        if (!headOnly) write(bytes, bytes.size)
    }

    fun fail(error: HttpFailure) {
        // Once a fixed-length response has started, EOF (not a second status line) signals a retryable short read.
        if (!committed) try { body(error.code, "text/plain; charset=utf-8", error.message.orEmpty(), error.contentRange) } catch (_: IOException) { }
    }
}

internal fun statusText(code: Int): String = when (code) {
    200 -> "OK"; 204 -> "No Content"; 206 -> "Partial Content"
    400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
    408 -> "Request Timeout"; 411 -> "Length Required"; 413 -> "Content Too Large"
    416 -> "Range Not Satisfiable"; 431 -> "Request Header Fields Too Large"
    503 -> "Service Unavailable"
    else -> "Error"
}
