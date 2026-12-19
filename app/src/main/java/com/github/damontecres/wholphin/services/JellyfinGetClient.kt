package com.github.damontecres.wholphin.services

import android.os.Build
import android.os.ext.SdkExtensions
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import javax.inject.Inject

/** Jellyfin GETs outside the SDK. Keep status handling and JSON parsing with the caller. */
class JellyfinGetClient
    @Inject
    constructor(
        @param:AuthOkHttpClient private val client: OkHttpClient,
        private val access: JellyfinAccess,
        private val engine: MediaEngine,
    ) {
        suspend fun <T> get(
            request: Request,
            consume: (Int, ResponseBody) -> T,
        ): T {
            require(request.method == "GET")
            val url = request.url.toString()
            if (request.url.isHttps && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 7 && engine.isEnabled()
            ) {
                val signed = access.authenticate(request)
                val result =
                    engine.get(url)?.let { http ->
                        withTimeoutOrNull(10_000) {
                            http.fetch(url, signed.headers.toMultimap(), "Jellyfin custom GET", 16L * 1024 * 1024)
                        }
                    }
                if (result != null) {
                    return result.body.asResponseBody().use { consume(result.status, it) }
                }
            }
            return client.newCall(request).execute().use { consume(it.code, it.body) }
        }
    }
