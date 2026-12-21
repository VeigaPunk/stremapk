package dev.veigapunk.stremapk.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException
import androidx.media3.datasource.HttpUtil
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.URL
import java.util.TreeMap

/**
 * HTTP source for streams whose addon set request headers. It follows redirects itself,
 * hop by hop, so [OriginHeaders] decides per hop whether the addon headers go along;
 * HttpURLConnection and Media3's DefaultHttpDataSource would resend them to any host a
 * redirect names. Used only when the payload carries headers; every other stream keeps
 * DefaultHttpDataSource.
 */
@OptIn(UnstableApi::class)
internal class OriginHeadersDataSource private constructor(
    private val userAgent: String,
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
    private val addonHeaders: OriginHeaders,
    private val defaultProperties: HttpDataSource.RequestProperties,
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    class Factory(
        private val userAgent: String,
        private val connectTimeoutMs: Int,
        private val readTimeoutMs: Int,
        private val addonHeaders: OriginHeaders,
    ) : HttpDataSource.BaseFactory() {
        override fun createDataSourceInternal(defaultRequestProperties: HttpDataSource.RequestProperties): HttpDataSource =
            OriginHeadersDataSource(userAgent, connectTimeoutMs, readTimeoutMs, addonHeaders, defaultRequestProperties)
    }

    private val requestProperties = HttpDataSource.RequestProperties()
    private var dataSpec: DataSpec? = null
    private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var responseCode = -1
    private var bytesToRead = 0L
    private var bytesRead = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0
        bytesToRead = 0
        transferInitializing(dataSpec)

        val conn: HttpURLConnection
        val message: String?
        try {
            conn = connect(dataSpec)
            responseCode = conn.responseCode
            message = conn.responseMessage
        } catch (e: IOException) {
            disconnect()
            throw e as? HttpDataSourceException
                ?: HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSourceException.TYPE_OPEN)
        }

        if (responseCode !in 200..299) {
            val headers = conn.headerFields
            if (responseCode == 416 &&
                dataSpec.position == HttpUtil.getDocumentSize(conn.getHeaderField("Content-Range"))
            ) {
                opened = true
                transferStarted(dataSpec)
                return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else 0
            }
            val body = errorBody(conn)
            disconnect()
            val cause = if (responseCode == 416) {
                DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(responseCode, message, cause, headers, dataSpec, body)
        }

        // A 200 to a request from a non-zero position: the server ignored the range.
        val skip = if (responseCode == 200 && dataSpec.position != 0L) dataSpec.position else 0L
        bytesToRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            val length = HttpUtil.getContentLength(conn.getHeaderField("Content-Length"), conn.getHeaderField("Content-Range"))
            if (length != C.LENGTH_UNSET.toLong()) length - skip else C.LENGTH_UNSET.toLong()
        }
        try {
            input = conn.inputStream
        } catch (e: IOException) {
            disconnect()
            throw HttpDataSourceException(e, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSourceException.TYPE_OPEN)
        }
        opened = true
        transferStarted(dataSpec)
        try {
            skipFully(skip, dataSpec)
        } catch (e: IOException) {
            disconnect()
            throw e as? HttpDataSourceException
                ?: HttpDataSourceException(e, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSourceException.TYPE_OPEN)
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var count = length
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            count = minOf(count.toLong(), remaining).toInt()
        }
        val stream = input ?: return C.RESULT_END_OF_INPUT
        val read = try {
            stream.read(buffer, offset, count)
        } catch (e: IOException) {
            throw HttpDataSourceException.createForIOException(e, checkNotNull(dataSpec), HttpDataSourceException.TYPE_READ)
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        bytesRead += read
        bytesTransferred(read)
        return read
    }

    override fun close() {
        try {
            input?.close()
        } catch (_: IOException) {
            // The connection is dropped below either way.
        } finally {
            input = null
            disconnect()
            if (opened) {
                opened = false
                transferEnded()
            }
            dataSpec = null
        }
    }

    override fun getUri(): Uri? =
        connection?.url?.let { it.toString().toUri() } ?: dataSpec?.uri

    override fun getResponseCode(): Int = if (connection == null || responseCode <= 0) -1 else responseCode

    override fun getResponseHeaders(): Map<String, List<String>> =
        connection?.headerFields?.filterKeys { it != null }.orEmpty()

    override fun setRequestProperty(name: String, value: String) = requestProperties.set(name, value)

    override fun clearRequestProperty(name: String) = requestProperties.remove(name)

    override fun clearAllRequestProperties() = requestProperties.clear()

    /** Opens [spec], following up to [MAX_REDIRECTS] redirects to HTTP(S) URLs. */
    private fun connect(spec: DataSpec): HttpURLConnection {
        val chain = arrayListOf(spec.uri.toString())
        var url = URL(chain[0])
        var method = spec.httpMethod
        var body = spec.httpBody
        repeat(MAX_REDIRECTS + 1) {
            val conn = request(url, method, body, spec, firstHop = chain.size == 1, addon = addonHeaders.forHop(chain))
            val code = conn.responseCode
            val redirect = code in REDIRECT_CODES &&
                (method != DataSpec.HTTP_METHOD_POST || code <= HttpURLConnection.HTTP_SEE_OTHER)
            if (!redirect) return conn
            val location = conn.getHeaderField("Location")
            disconnect()
            url = redirectTarget(url, location, spec)
            chain += url.toString()
            if (method == DataSpec.HTTP_METHOD_POST) {
                method = DataSpec.HTTP_METHOD_GET
                body = null
            }
        }
        throw HttpDataSourceException(
            NoRouteToHostException("Too many redirects"),
            spec,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            HttpDataSourceException.TYPE_OPEN,
        )
    }

    private fun request(
        url: URL,
        method: Int,
        body: ByteArray?,
        spec: DataSpec,
        firstHop: Boolean,
        addon: Map<String, String>,
    ): HttpURLConnection {
        val conn = url.openConnection() as HttpURLConnection
        connection = conn // Before any I/O, so a failed or timed-out hop is still disconnected.
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = false
        val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        headers["User-Agent"] = userAgent
        headers.putAll(defaultProperties.snapshot)
        headers.putAll(requestProperties.snapshot)
        // Headers Media3 attached for this request belong to the URL it asked for only.
        if (firstHop) headers.putAll(spec.httpRequestHeaders)
        headers.putAll(addon)
        HttpUtil.buildRangeRequestHeader(spec.position, spec.length)?.let { headers["Range"] = it }
        headers["Accept-Encoding"] = "identity"
        headers.forEach(conn::setRequestProperty)
        conn.requestMethod = DataSpec.getStringForHttpMethod(method)
        if (body != null) {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.connect()
            conn.outputStream.use { it.write(body) }
        } else {
            conn.connect()
        }
        return conn
    }

    private fun redirectTarget(from: URL, location: String?, spec: DataSpec): URL {
        fun fail(reason: String): Nothing = throw HttpDataSourceException(
            reason,
            spec,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            HttpDataSourceException.TYPE_OPEN,
        )
        if (location == null) fail("Redirect without a location")
        val target = try {
            URL(from, location)
        } catch (_: MalformedURLException) {
            fail("Malformed redirect location")
        }
        if (target.protocol != "http" && target.protocol != "https") fail("Unsupported redirect protocol: ${target.protocol}")
        return target
    }

    private fun skipFully(count: Long, spec: DataSpec) {
        if (count == 0L) return
        val stream = checkNotNull(input)
        val scratch = ByteArray(SKIP_BUFFER_BYTES)
        var left = count
        while (left > 0) {
            val read = stream.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
            if (read == -1) {
                throw HttpDataSourceException(
                    spec,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    HttpDataSourceException.TYPE_OPEN,
                )
            }
            left -= read
            bytesTransferred(read)
        }
    }

    private fun disconnect() {
        connection?.disconnect()
        connection = null
    }

    private companion object {
        const val MAX_REDIRECTS = 20
        const val SKIP_BUFFER_BYTES = 4096
        const val MAX_ERROR_BODY_BYTES = 4096
        val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)

        /** The start of an error answer; the error pane shows at most a few lines of it. */
        fun errorBody(conn: HttpURLConnection): ByteArray = try {
            conn.errorStream?.use { stream ->
                val buffer = ByteArray(MAX_ERROR_BODY_BYTES)
                var filled = 0
                while (filled < buffer.size) {
                    val read = stream.read(buffer, filled, buffer.size - filled)
                    if (read == -1) break
                    filled += read
                }
                buffer.copyOf(filled)
            } ?: ByteArray(0)
        } catch (_: IOException) {
            ByteArray(0)
        }
    }
}
