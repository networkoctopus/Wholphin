package com.github.damontecres.wholphin.services

import android.os.Build
import android.os.ext.SdkExtensions
import com.github.damontecres.wholphin.BuildConfig
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.model.FileInfo
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

// Avoid a generated toString containing credentials, URLs or request bodies.
internal class ApiRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, List<String>>,
    val upload: ByteArray?,
    val timeoutMillis: Long,
)

@Singleton
class JellyfinTransport
    @Inject
    constructor(
        private val mediaEngine: MediaEngine,
    ) {
        private val defaults = HttpClientOptions()

        internal suspend fun isEnabled(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 7 && mediaEngine.isEnabled()

        internal fun prepare(
            client: ApiClient,
            method: HttpMethod,
            pathTemplate: String,
            pathParameters: Map<String, Any?>,
            queryParameters: Map<String, Any?>,
            body: Any?,
        ): ApiRequest? {
            val server = client.baseUrl ?: return null
            if (!server.startsWith("https://", ignoreCase = true)) return null
            // Keep SDK-specific redirect and socket policies on the SDK client.
            val options = client.httpClientOptions
            if (!options.followRedirects || options.connectTimeout != defaults.connectTimeout ||
                options.socketTimeout != defaults.socketTimeout
            ) {
                return null
            }
            val url = client.createUrl(pathTemplate, pathParameters, queryParameters)
            if (!isServerUrl(url, server)) throw ApiClientException("Invalid Jellyfin API destination")
            val app = client.clientInfo
            val device = client.deviceInfo
            val auth =
                AuthorizationHeaderBuilder.buildHeader(
                    clientName = app.name,
                    clientVersion = app.version,
                    deviceId = device.id,
                    deviceName = device.name,
                    accessToken = client.accessToken,
                )
            val headers =
                mutableMapOf(
                    "Accept" to listOf(ApiClient.HEADER_ACCEPT),
                    "Authorization" to listOf(auth),
                    "User-Agent" to listOf("${app.name}/${app.version} via jellyfin-sdk-kotlin (HttpEngine)"),
                )
            if (device.languages.isNotEmpty()) headers["Accept-Language"] = listOf(device.languages.joinToString(","))
            val upload =
                if (method == HttpMethod.POST && body != null) {
                    val (type, bytes) =
                        when (body) {
                            is String -> "text/plain; charset=utf-8" to body.encodeToByteArray()
                            is FileInfo -> body.mediaType to body.content
                            is ByteArray -> "application/octet-stream" to body
                            else -> "application/json; charset=utf-8" to ApiSerializer.encodeRequestBody(body)?.encodeToByteArray()
                        }
                    headers["Content-Type"] = listOf(type)
                    bytes
                } else {
                    null
                }
            return ApiRequest(
                method,
                url,
                headers,
                upload,
                options.requestTimeout.inWholeMilliseconds,
            )
        }

        internal suspend fun execute(request: ApiRequest): RawResponse? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) < 7
            ) {
                return null
            }
            val engine = mediaEngine.get(request.url) ?: return null
            val result =
                engine.fetch(
                    url = request.url,
                    headers = request.headers,
                    method = request.method.name,
                    upload = request.upload,
                    label = "Jellyfin API ${request.method}",
                    maxBytes = 16L * 1024 * 1024,
                )
            return decode(request, result)
        }

        internal fun decode(
            request: ApiRequest,
            result: EngineResponse?,
        ): RawResponse? {
            if (result == null) {
                // The SDK handles redirects and oversized downloads. Never replay a write.
                if (request.method != HttpMethod.GET) {
                    throw ApiClientException("Jellyfin API ${request.method} failed")
                }
                if (BuildConfig.DEBUG) Timber.d("Jellyfin API transport fallback to OkHttp")
                return null
            }
            if (result.status !in 200..299) throw InvalidStatusException(result.status)
            return RawResponse(result.body.readByteArray(), result.status, result.headers)
        }
    }
