package com.github.damontecres.wholphin.services

import android.os.Build
import android.os.ext.SdkExtensions
import coil3.annotation.ExperimentalCoilApi
import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.network.okhttp.asNetworkClient
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(ExperimentalCoilApi::class)
class ArtworkClient
    @Inject
    constructor(
        @param:AuthOkHttpClient client: OkHttpClient,
        private val access: JellyfinAccess,
        private val mediaEngine: MediaEngine,
    ) : NetworkClient {
        private val fallback = client.asNetworkClient()
        private val slots = Semaphore(8)

        override suspend fun <T> executeRequest(
            request: NetworkRequest,
            block: suspend (NetworkResponse) -> T,
        ): T {
            if (request.method == "GET" && request.body == null &&
                request.url.startsWith("https://", ignoreCase = true) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 7 && mediaEngine.isEnabled()
            ) {
                val auth = access.authorization(request.url) ?: return fallback.executeRequest(request, block)
                val headers =
                    request.headers
                        .newBuilder()
                        .set("Authorization", auth)
                        .build()
                slots.withPermit {
                    val response =
                        mediaEngine.get(request.url)?.let { engine ->
                            withTimeoutOrNull(10_000) {
                                engine.fetch(
                                    url = request.url,
                                    headers = headers.asMap(),
                                    label = "Artwork",
                                    maxBytes = 2L * 1024 * 1024,
                                )
                            }
                        }
                    if (response != null) {
                        val headers = NetworkHeaders.Builder()
                        response.headers.forEach { (name, values) -> headers.set(name, values) }
                        return block(
                            NetworkResponse(
                                code = response.status,
                                requestMillis = response.start,
                                responseMillis = response.received,
                                headers = headers.build(),
                                body = NetworkResponseBody(response.body),
                            ),
                        )
                    }
                }
                if (BuildConfig.DEBUG) Timber.d("Artwork transport fallback to OkHttp")
            }
            return fallback.executeRequest(request, block)
        }
    }
