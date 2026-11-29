package dev.veigapunk.stremapk.server

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class LoopbackServer {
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
            listener.bind(InetSocketAddress("127.0.0.1", 11470), 16)
            listener.soTimeout = 250
            TorrentEngine(cache).use { torrents ->
                val settings = """{"baseUrl":"${StreamingServer.BASE_URL}","values":{"serverVersion":"0.1.0","appPath":${JSONObject.quote(appPath.absolutePath)},"cacheRoot":${JSONObject.quote(cache.absolutePath)},"cacheSize":null,"btMaxConnections":${TorrentEngine.MAX_CONNECTIONS},"btHandshakeTimeout":${TorrentEngine.HANDSHAKE_SECONDS * 1000},"btRequestTimeout":${TorrentEngine.REQUEST_SECONDS * 1000},"btDownloadSpeedSoftLimit":0,"btDownloadSpeedHardLimit":0,"btMinPeersForStable":1,"remoteHttps":"","transcodeProfile":null,"proxyStreamsEnabled":false},"options":[]}"""
                val clients = ConcurrentHashMap.newKeySet<HttpReply>()
                val pool = ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
                    Thread(task, "stremapk-http").apply { isDaemon = true }
                }
                try {
                    ready.countDown()
                    while (!stopped) {
                        val now = System.nanoTime()
                        torrents.pauseIdle(now)
                        // Socket.soTimeout only bounds reads. Close clients that stopped consuming bytes.
                        for (client in clients) if (client.writeExpired(now)) client.socket.close()
                        val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                        val client = HttpReply(socket)
                        clients.add(client)
                        try {
                            pool.execute {
                                try { socket.use { dispatch(client, settings, torrents) } }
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

    private fun dispatch(reply: HttpReply, settings: String, torrents: TorrentEngine) {
        try {
            val request = readRequest(reply.socket)
            when (request.method) {
                "OPTIONS" -> reply.headers(204, "text/plain", 0)
                "GET" -> when (request.target.rawPath) {
                    "/settings" -> reply.json(settings)
                    "/network-info" -> reply.json("""{"availableInterfaces":["127.0.0.1"]}""")
                    "/device-info" -> reply.json("""{"availableHardwareAccelerations":[]}""")
                    "/casting" -> reply.json("[]")
                    "/heartbeat" -> reply.json("""{"success":true}""")
                    else -> torrents.serve(parseTorrentPath(request.target), request.range, reply)
                }
                else -> throw HttpFailure(405, "Use GET or OPTIONS")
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
}

private data class Request(val method: String, val target: URI, val range: String?)

private fun readRequest(socket: Socket): Request {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    val input = socket.getInputStream()
    val bytes = ByteArray(16 * 1024)
    var used = 0
    var end = -1
    while (end < 0) {
        if (used == bytes.size) throw HttpFailure(431, "Request headers too large")
        val timeLeft = deadline - System.nanoTime()
        if (timeLeft <= 0) throw HttpFailure(408, "Request timed out")
        socket.soTimeout = TimeUnit.NANOSECONDS.toMillis(timeLeft).coerceAtLeast(1).toInt()
        val count = input.read(bytes, used, bytes.size - used)
        if (count < 0) throw HttpFailure(400, "Incomplete request")
        val from = maxOf(0, used - 3)
        used += count
        for (i in from..used - 4) {
            if (bytes[i] == 13.toByte() && bytes[i + 1] == 10.toByte() && bytes[i + 2] == 13.toByte() && bytes[i + 3] == 10.toByte()) { end = i; break }
        }
    }
    val lines = String(bytes, 0, end, Charsets.ISO_8859_1).split("\r\n")
    val first = lines[0].split(' ')
    if (first.size != 3 || (first[2] != "HTTP/1.1" && first[2] != "HTTP/1.0")) throw HttpFailure(400, "Invalid request line")
    val target = try { URI(first[1]) } catch (_: URISyntaxException) { throw HttpFailure(400, "Invalid request target") }
    if (!first[1].startsWith('/') || target.rawAuthority != null || target.rawFragment != null) throw HttpFailure(400, "Expected local path")
    var range: String? = null
    for (i in 1 until lines.size) {
        val line = lines[i]
        val colon = line.indexOf(':')
        if (colon <= 0 || !headerName.matches(line.substring(0, colon)) || line.any { it.code < 32 && it != '\t' || it.code == 127 }) {
            throw HttpFailure(400, "Invalid request header")
        }
        if (line.regionMatches(0, "Range:", 0, 6, ignoreCase = true)) {
            if (range != null) throw HttpFailure(400, "Duplicate Range header")
            range = line.substring(colon + 1).trim()
        }
    }
    return Request(first[0], target, range)
}

private val headerName = Regex("[!#$%&'*+.^_`|~a-zA-Z0-9-]+")

internal class HttpReply(val socket: Socket) {
    var committed = false
        private set
    @Volatile private var writingSince = 0L
    fun writeExpired(now: Long): Boolean {
        val start = writingSince
        return start != 0L && now - start >= TimeUnit.SECONDS.toNanos(20)
    }
    fun write(bytes: ByteArray, count: Int) {
        writingSince = System.nanoTime()
        try { socket.getOutputStream().write(bytes, 0, count) } finally { writingSince = 0 }
    }
    fun headers(code: Int, type: String, length: Long, contentRange: String? = null) {
        val status = when (code) {
            200 -> "OK"; 204 -> "No Content"; 206 -> "Partial Content"; 400 -> "Bad Request"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 408 -> "Request Timeout"; 416 -> "Range Not Satisfiable"
            431 -> "Request Header Fields Too Large"; else -> "Service Unavailable"
        }
        val head = buildString {
            append("HTTP/1.1 $code $status\r\nConnection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Range, Content-Type\r\nAccess-Control-Allow-Private-Network: true\r\n")
            append("Access-Control-Expose-Headers: Accept-Ranges, Content-Length, Content-Range\r\nAccept-Ranges: bytes\r\n")
            if (contentRange != null) append("Content-Range: $contentRange\r\n")
            if (code == 405) append("Allow: GET, OPTIONS\r\n")
            if (code != 204) append("Content-Type: $type\r\nContent-Length: $length\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)
        committed = true
        write(head, head.size)
    }
    fun json(text: String) = body(200, "application/json", text)
    private fun body(code: Int, type: String, text: String, contentRange: String? = null) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        headers(code, type, bytes.size.toLong(), contentRange)
        write(bytes, bytes.size)
    }
    fun fail(error: HttpFailure) {
        // Once a fixed-length response has started, EOF (not a second status line) signals a retryable short read.
        if (!committed) try { body(error.code, "text/plain; charset=utf-8", error.message.orEmpty(), error.contentRange) } catch (_: IOException) { }
    }
}
