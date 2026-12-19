package com.github.damontecres.wholphin.util

import com.github.damontecres.wholphin.services.JellyfinTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.TimeoutException
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.api.sockets.SocketConnection
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import kotlin.coroutines.CoroutineContext

/**
 * Wraps [ApiClient.request] with the given [CoroutineContext]
 */
class CoroutineContextApiClient(
    private val client: ApiClient,
    private val coroutineContext: CoroutineContext = WholphinDispatchers.IO,
    private val transport: JellyfinTransport? = null,
) : ApiClient() {
    override val baseUrl: String?
        get() = client.baseUrl
    override val accessToken: String?
        get() = client.accessToken
    override val clientInfo: ClientInfo
        get() = client.clientInfo
    override val deviceInfo: DeviceInfo
        get() = client.deviceInfo
    override val httpClientOptions: HttpClientOptions
        get() = client.httpClientOptions
    override val webSocket: SocketApi
        get() = client.webSocket

    private var sessionVersion = 0L

    @Synchronized
    override fun update(
        baseUrl: String?,
        accessToken: String?,
        clientInfo: ClientInfo,
        deviceInfo: DeviceInfo,
    ) {
        sessionVersion++
        client.update(baseUrl, accessToken, clientInfo, deviceInfo)
    }

    override suspend fun request(
        method: HttpMethod,
        pathTemplate: String,
        pathParameters: Map<String, Any?>,
        queryParameters: Map<String, Any?>,
        requestBody: Any?,
    ): RawResponse =
        withContext(coroutineContext) {
            suspend fun sdkRequest() = client.request(method, pathTemplate, pathParameters, queryParameters, requestBody)
            val activeTransport = transport?.takeIf { it.isEnabled() } ?: return@withContext sdkRequest()
            val version: Long
            val request =
                synchronized(this@CoroutineContextApiClient) {
                    version = sessionVersion
                    activeTransport.prepare(client, method, pathTemplate, pathParameters, queryParameters, requestBody)
                } ?: return@withContext sdkRequest()
            // A retry through the SDK must share the original deadline.
            val timeout = request.timeoutMillis.takeIf { it > 0 } ?: Long.MAX_VALUE
            withTimeoutOrNull(timeout) {
                activeTransport.execute(request)?.let { return@withTimeoutOrNull it }
                synchronized(this@CoroutineContextApiClient) {
                    if (version != sessionVersion) throw CancellationException("Jellyfin session changed")
                }
                sdkRequest()
            } ?: throw TimeoutException("Jellyfin API request timed out")
        }
}

class CoroutineContextApiClientFactory(
    private val factory: OkHttpFactory,
    private val coroutineContext: CoroutineContext = WholphinDispatchers.IO,
    private val transport: JellyfinTransport? = null,
) : ApiClientFactory,
    SocketConnectionFactory {
    override fun create(
        baseUrl: String?,
        accessToken: String?,
        clientInfo: ClientInfo,
        deviceInfo: DeviceInfo,
        httpClientOptions: HttpClientOptions,
        socketConnectionFactory: SocketConnectionFactory,
    ): ApiClient =
        CoroutineContextApiClient(
            factory.create(baseUrl, accessToken, clientInfo, deviceInfo, httpClientOptions, socketConnectionFactory),
            coroutineContext,
            transport,
        )

    override fun create(
        clientOptions: HttpClientOptions,
        scope: CoroutineScope,
    ): SocketConnection = factory.create(clientOptions, scope)
}
