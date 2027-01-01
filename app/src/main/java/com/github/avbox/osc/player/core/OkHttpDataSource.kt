package com.github.avbox.osc.player.core

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.Util
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.TransferListener
import androidx.media3.extractor.ts.TsExtractor
import com.github.avbox.osc.util.RedirectHeaders
import com.google.common.base.Predicate
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

class OkHttpDataSource private constructor(
    private val callFactory: Call.Factory,
    private val userAgent: String?,
    private val cacheControl: CacheControl?,
    private val defaultRequestProperties: HttpDataSource.RequestProperties?,
    private var contentTypePredicate: Predicate<String>?,
) : BaseDataSource(true), HttpDataSource {

    class Factory(private val callFactory: Call.Factory) : HttpDataSource.BaseFactory() {

        internal var startupSamples: java.util.concurrent.atomic.AtomicInteger? = null
        private var userAgent: String? = null
        private var transferListener: TransferListener? = null
        private var cacheControl: CacheControl? = null
        private var contentTypePredicate: Predicate<String>? = null

        fun setUserAgent(userAgent: String?): Factory = apply { this.userAgent = userAgent }

        fun setCacheControl(cacheControl: CacheControl?): Factory = apply { this.cacheControl = cacheControl }

        fun setContentTypePredicate(contentTypePredicate: Predicate<String>?): Factory =
            apply { this.contentTypePredicate = contentTypePredicate }

        fun setTransferListener(transferListener: TransferListener?): Factory =
            apply { this.transferListener = transferListener }

        override fun createDataSourceInternal(
            defaultRequestProperties: HttpDataSource.RequestProperties,
        ): HttpDataSource {
            val dataSource = OkHttpDataSource(callFactory, userAgent, cacheControl, defaultRequestProperties, contentTypePredicate)
            dataSource.startupSamples = startupSamples
            transferListener?.let { dataSource.addTransferListener(it) }
            return dataSource
        }
    }

    private val requestProperties = HttpDataSource.RequestProperties()

    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var responseByteStream: InputStream? = null
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L
    private var startupSamples: java.util.concurrent.atomic.AtomicInteger? = null
    private var trace: com.github.avbox.osc.net.StartupTrace? = null
    private fun reportTrace(read: Boolean) {
        val sample = trace ?: return
        trace = null
        com.github.avbox.osc.player.PlaybackReport.network(sample, read)
    }
    private var awaitingFirstByte = -1L

    fun setContentTypePredicate(contentTypePredicate: Predicate<String>?) {
        this.contentTypePredicate = contentTypePredicate
    }

    override fun getUri(): Uri? = response?.request?.url?.let { Uri.parse(it.toString()) }

    override fun getResponseCode(): Int = response?.code ?: -1

    override fun getResponseHeaders(): Map<String, List<String>> =
        response?.headers?.toMultimap() ?: Collections.emptyMap()

    override fun setRequestProperty(name: String, value: String) {
        requestProperties.set(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0
        bytesToRead = 0
        transferInitializing(dataSpec)

        val original = makeRequest(dataSpec)
        val path = original.url.encodedPath
        val initial = dataSpec.position == 0L && !path.endsWith(".ts", true) && !path.endsWith(".m4s", true)
        val samples = startupSamples
        val sample = if (initial && samples != null && samples.get() < 2 && samples.getAndIncrement() < 2)
            com.github.avbox.osc.net.StartupTrace() else null
        trace = sample
        val request = if (sample == null) original else original.newBuilder().tag(sample.javaClass, sample).build()
        val openMs = android.os.SystemClock.elapsedRealtime()
        val response: Response
        val responseBody: okhttp3.ResponseBody
        val call = com.github.avbox.osc.util.LibrarySources.call(request) ?: callFactory.newCall(request)
        try {
            response = executeCall(call)
            this.response = response
            awaitingFirstByte = if (initial) openMs else -1L
            sample?.headers(response.code, response.receivedResponseAtMillis - response.sentRequestAtMillis, response.priorResponse != null)
            responseBody = response.body
            responseByteStream = responseBody.byteStream()
        } catch (e: IOException) {
            reportTrace(false)
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }

        val responseCode = response.code
        if (awaitingFirstByte >= 0 || responseCode !in 200..299) {
            val headersMs = response.receivedResponseAtMillis - response.sentRequestAtMillis
            com.github.avbox.osc.util.AppLog.i("echo-http: status=$responseCode headersMs=$headersMs redirected=${response.priorResponse != null}")
        }
        if (!response.isSuccessful) {
            reportTrace(false)
            if (responseCode == 416) {
                val documentSize = HttpUtil.getDocumentSize(response.headers["Content-Range"])
                if (dataSpec.position == documentSize) {
                    opened = true
                    transferStarted(dataSpec)
                    return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else 0
                }
            }

            val errorResponseBody: ByteArray = try {
                response.peekBody(65536L).bytes()
            } catch (e: IOException) {
                Util.EMPTY_BYTE_ARRAY
            }
            val headers = response.headers.toMultimap()
            closeConnectionQuietly()
            val cause: IOException? =
                if (responseCode == 416) DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) else null
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                response.message,
                cause,
                headers,
                dataSpec,
                errorResponseBody,
            )
        }

        val mediaType: MediaType? = responseBody.contentType()
        var contentType = mediaType?.toString() ?: ""
        val predicate = contentTypePredicate
        val suspicious = mediaType?.type in setOf("text", "image", "font") ||
            mediaType?.subtype in setOf("json", "javascript") || (mediaType == null && dataSpec.position == 0L)
        val invalid = try {
            if (suspicious && dataSpec.position == 0L && request.method == "GET") {
                val source = responseBody.source()
                val detected = if (mediaType?.type == "image") imageLabeledVideo(source) else null
                if (detected != null) {
                    contentType = detected
                    this.response = response.newBuilder().header("Content-Type", contentType).build()
                    false
                } else if (source.request(1L)) {
                    val prefix = source.buffer.snapshot(minOf(256L, source.buffer.size).toInt()).toByteArray()
                    com.github.avbox.osc.util.parser.MediaCandidate.evidence(responseCode, contentType, prefix) == false
                } else false
            } else false
        } catch (e: IOException) {
            closeConnectionQuietly()
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        if (invalid || predicate != null && !predicate.apply(contentType)) {
            closeConnectionQuietly()
            throw HttpDataSource.InvalidContentTypeException(contentType, dataSpec)
        }

        val bytesToSkip = if (responseCode == 200 && dataSpec.position != 0L) dataSpec.position else 0L
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            bytesToRead = dataSpec.length
        } else {
            val contentLength = responseBody.contentLength()
            bytesToRead = if (contentLength != -1L) contentLength - bytesToSkip else C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)

        try {
            skipFully(bytesToSkip, dataSpec)
        } catch (e: HttpDataSource.HttpDataSourceException) {
            closeConnectionQuietly()
            throw e
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return try {
            val read = readInternal(buffer, offset, length)
            SlowOpenSignal.note(read)
            read
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                requireNotNull(dataSpec),
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
    }

    override fun close() {
        reportTrace(false)
        if (opened) {
            opened = false
            transferEnded()
            closeConnectionQuietly()
        }
    }

    private fun makeRequest(dataSpec: DataSpec): Request {
        val position = dataSpec.position
        val length = dataSpec.length

        val url = dataSpec.uri.toString().toHttpUrlOrNull()
            ?: throw HttpDataSource.HttpDataSourceException(
                "Malformed URL",
                dataSpec,
                PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )

        val builder = Request.Builder().url(url)
            .tag(RedirectHeaders.Playback::class.java, RedirectHeaders.Playback)
        if (cacheControl != null) {
            builder.cacheControl(cacheControl)
        }

        val headers = java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        defaultRequestProperties?.snapshot?.let { headers.putAll(it) }
        headers.putAll(requestProperties.snapshot)
        headers.putAll(dataSpec.httpRequestHeaders)
        for ((key, value) in headers) {
            builder.header(key, value)
        }

        HttpUtil.buildRangeRequestHeader(position, length)?.let { builder.header("Range", it) }
        if (userAgent != null && !headers.containsKey("User-Agent")) {
            builder.header("User-Agent", userAgent)
        }
        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            builder.header("Accept-Encoding", "identity")
        }

        val httpBody: ByteArray? = dataSpec.httpBody
        val requestBody = when {
            httpBody != null -> httpBody.toRequestBody(null)
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_POST -> Util.EMPTY_BYTE_ARRAY.toRequestBody(null)
            else -> null
        }
        builder.method(dataSpec.httpMethodString, requestBody)
        return builder.build()
    }

    private fun executeCall(call: Call): Response {
        val result = CompletableFuture<Response>()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                result.completeExceptionally(e)
            }

            override fun onResponse(call: Call, response: Response) {
                result.complete(response)
            }
        })

        return try {
            result.get()
        } catch (_: InterruptedException) {
            result.thenAccept { it.close() }
            call.cancel()
            throw InterruptedIOException()
        } catch (failure: ExecutionException) {
            throw failure.cause as? IOException ?: IOException(failure)
        }
    }

    private fun skipFully(bytesToSkip: Long, dataSpec: DataSpec) {
        if (bytesToSkip == 0L) {
            return
        }
        var remaining = bytesToSkip
        val skipBuffer = ByteArray(4096)
        try {
            while (remaining > 0) {
                val readLength = minOf(remaining, skipBuffer.size.toLong()).toInt()
                val read = requireNotNull(responseByteStream).read(skipBuffer, 0, readLength)
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException()
                }
                if (read == -1) {
                    throw HttpDataSource.HttpDataSourceException(
                        dataSpec,
                        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                        HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                    )
                }
                remaining -= read
                bytesTransferred(read)
            }
        } catch (e: IOException) {
            if (e is HttpDataSource.HttpDataSourceException) {
                throw e
            }
            throw HttpDataSource.HttpDataSourceException(
                dataSpec,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
    }

    private fun readInternal(buffer: ByteArray, offset: Int, readLength: Int): Int {
        if (readLength == 0) {
            return 0
        }
        var length = readLength
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val bytesRemaining = bytesToRead - bytesRead
            if (bytesRemaining == 0L) {
                return C.RESULT_END_OF_INPUT
            }
            length = minOf(length.toLong(), bytesRemaining).toInt()
        }

        val read = requireNotNull(responseByteStream).read(buffer, offset, length)
        if (read == -1) {
            return C.RESULT_END_OF_INPUT
        }

        if (awaitingFirstByte >= 0 && read > 0) {
            val latency = android.os.SystemClock.elapsedRealtime() - awaitingFirstByte
            com.github.avbox.osc.util.AppLog.i("echo-http firstReadMs=$latency")
            reportTrace(true)
            awaitingFirstByte = -1L
        }
        bytesRead += read
        bytesTransferred(read)
        return read
    }

    // Inspect buffered bytes without consuming the extractor's input or issuing another request.
    private fun imageLabeledVideo(source: BufferedSource): String? {
        if (hasTransportPackets(source)) return MimeTypes.VIDEO_MP2T
        if (!source.request(16)) return null
        if (source.buffer[0] == '#'.code.toByte() || source.buffer[0] == 0xef.toByte()) {
            source.request(64)
            val prefix = source.buffer.snapshot(minOf(64L, source.buffer.size).toInt()).utf8()
            if (Regex("""^\uFEFF?#EXTM3U[ \t]*\r?\n(?:[ \t]*\r?\n)*#EXT(?:-X-[A-Z]|INF:)""").containsMatchIn(prefix)) {
                return MimeTypes.APPLICATION_M3U8
            }
            return null
        }
        val header = source.buffer.clone()
        val size = header.readInt()
        if (size !in 16..4096 || size % 4 != 0 || header.readUtf8(4) != "ftyp") return null
        // Exclude still-image containers such as HEIF and AVIF, which also use ftyp.
        when (header.readUtf8(4)) {
            "isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1" -> Unit
            else -> return null
        }
        if (!source.request(size + 8L)) return null
        val next = source.buffer.clone().apply { skip(size.toLong()) }
        val length = next.readInt().toLong() and 0xffffffffL
        if (length in 2L..7L) return null
        return when (next.readUtf8(4)) {
            "moov", "mdat", "free", "skip", "wide", "sidx", "moof" -> MimeTypes.VIDEO_MP4
            else -> null
        }
    }

    private fun hasTransportPackets(source: BufferedSource): Boolean {
        val packetSize = TsExtractor.TS_PACKET_SIZE.toLong()
        repeat(5) { index ->
            val offset = index * packetSize
            if (!source.request(offset + 4) || source.buffer[offset].toInt() != 0x47 ||
                source.buffer[offset + 3].toInt() and 0x30 == 0
            ) return false
        }
        return source.request(5 * packetSize)
    }

    private fun closeConnectionQuietly() {
        response?.let { it.body.close() }
        response = null
        responseByteStream = null
    }
}
