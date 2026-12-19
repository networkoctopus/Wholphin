package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.ServerRepository
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import javax.inject.Inject

class JellyfinAccess
    @Inject
    constructor(
        private val servers: ServerRepository,
        private val client: ClientInfo,
        private val device: DeviceInfo,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(authenticate(chain.request()))

        internal fun authenticate(request: Request): Request {
            val header = authorization(request.url.toString()) ?: return request
            return request.newBuilder().addHeader("Authorization", header).build()
        }

        // Snapshot the account at request time, including on seeks and playlist changes.
        fun authorization(url: String): String? {
            val account = servers.current.value ?: return null
            if (!isServerUrl(url, account.server.url)) return null
            val token = account.user.accessToken ?: return null
            return AuthorizationHeaderBuilder.buildHeader(
                clientName = client.name,
                clientVersion = client.version,
                deviceId = device.id,
                deviceName = device.name,
                accessToken = token,
            )
        }
    }
