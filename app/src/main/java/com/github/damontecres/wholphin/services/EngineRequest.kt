package com.github.damontecres.wholphin.services

import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import androidx.annotation.RequiresExtension
import com.github.damontecres.wholphin.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.Buffer
import timber.log.Timber
import java.nio.ByteBuffer
import kotlin.coroutines.resume

internal class EngineResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val body: Buffer,
    val start: Long,
    val received: Long,
)

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
private class ByteUpload(
    private val bytes: ByteArray,
) : UploadDataProvider() {
    private var offset = 0

    override fun getLength(): Long = bytes.size.toLong()

    override fun read(
        sink: UploadDataSink,
        buffer: ByteBuffer,
    ) {
        val count = minOf(buffer.remaining(), bytes.size - offset)
        buffer.put(bytes, offset, count)
        offset += count
        sink.onReadSucceeded(false)
    }

    override fun rewind(sink: UploadDataSink) {
        offset = 0
        sink.onRewindSucceeded()
    }
}

/** No automatic redirects or retries here. The caller decides whether a request can be replayed. */
@RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
internal suspend fun HttpEngine.fetch(
    url: String,
    headers: Map<String, List<String>>,
    label: String,
    maxBytes: Long,
    method: String = "GET",
    upload: ByteArray? = null,
): EngineResponse? =
    suspendCancellableCoroutine { continuation ->
        val start = System.currentTimeMillis()
        val body = Buffer()
        val callback =
            object : UrlRequest.Callback {
                private var received = start

                override fun onRedirectReceived(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                    location: String,
                ) {
                    // Never forward the authorization header to a redirect target.
                    request.cancel()
                }

                override fun onResponseStarted(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                ) {
                    received = System.currentTimeMillis()
                    val length =
                        info.headers.asMap["content-length"]
                            ?.firstOrNull()
                            ?.toLongOrNull()
                    if (length != null && length > maxBytes) {
                        request.cancel()
                        return
                    }
                    request.read(ByteBuffer.allocateDirect(32 * 1024))
                }

                override fun onReadCompleted(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                    buffer: ByteBuffer,
                ) {
                    buffer.flip()
                    if (body.size + buffer.remaining() > maxBytes) {
                        request.cancel()
                        return
                    }
                    body.write(buffer)
                    buffer.clear()
                    request.read(buffer)
                }

                override fun onSucceeded(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                ) {
                    if (BuildConfig.DEBUG) {
                        Timber.d(
                            "%s protocol=%s status=%d bytes=%d elapsed=%dms",
                            label,
                            info.negotiatedProtocol,
                            info.httpStatusCode,
                            body.size,
                            System.currentTimeMillis() - start,
                        )
                    }
                    continuation.resume(EngineResponse(info.httpStatusCode, info.headers.asMap, body, start, received))
                }

                override fun onFailed(
                    request: UrlRequest,
                    info: UrlResponseInfo?,
                    error: HttpException,
                ) {
                    continuation.resume(null)
                }

                override fun onCanceled(
                    request: UrlRequest,
                    info: UrlResponseInfo?,
                ) {
                    continuation.resume(null)
                }
            }
        try {
            val executor = Dispatchers.IO.asExecutor()
            val builder = newUrlRequestBuilder(url, executor, callback).setHttpMethod(method).setCacheDisabled(true)
            for ((name, values) in headers) {
                for (value in values) builder.addHeader(name, value)
            }
            if (upload != null && upload.isNotEmpty()) builder.setUploadDataProvider(ByteUpload(upload), executor)
            val call = builder.build()
            call.start()
            continuation.invokeOnCancellation { call.cancel() }
        } catch (e: IllegalArgumentException) {
            continuation.resume(null)
        }
    }
