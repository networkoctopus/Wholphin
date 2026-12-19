package com.github.damontecres.wholphin.services

import kotlinx.serialization.Serializable
import okio.Buffer
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinTransportTest {
    private val transport = JellyfinTransport(io.mockk.mockk())
    private val factory = OkHttpFactory()

    private fun prepare(
        method: HttpMethod,
        body: Any? = null,
        server: String = "https://media.example.org/jellyfin",
        options: HttpClientOptions = HttpClientOptions(),
    ): ApiRequest? {
        val client =
            factory.create(
                server,
                "test-token",
                ClientInfo("Test", "1.0"),
                DeviceInfo("test-id", "TV"),
                options,
                factory,
            )
        return transport.prepare(client, method, "/Items/{id}", mapOf("id" to "abc"), mapOf("Limit" to 3), body)
    }

    @Test
    fun preservesSdkUrlAndAuthentication() {
        val request = requireNotNull(prepare(HttpMethod.GET))
        assertEquals("https://media.example.org/jellyfin/Items/abc?Limit=3", request.url)
        assertTrue(
            request.headers
                .getValue("Authorization")
                .single()
                .contains("test-token"),
        )
        assertNull(request.upload)
        assertNull(prepare(HttpMethod.GET, server = "http://media.example.org"))
    }

    @Test
    fun delegatesCustomRedirectPolicyToSdk() {
        assertNull(prepare(HttpMethod.GET, options = HttpClientOptions(followRedirects = false)))
    }

    @Test
    fun handlesTextBinaryAndEmptyPosts() {
        assertArrayEquals("test".encodeToByteArray(), prepare(HttpMethod.POST, "test")?.upload)
        assertArrayEquals(byteArrayOf(1, 2), prepare(HttpMethod.POST, byteArrayOf(1, 2))?.upload)
        assertNull(prepare(HttpMethod.POST)?.upload)
    }

    @Serializable
    private data class Payload(
        val position: Int,
    )

    @Test
    fun serializesJsonWithSdk() {
        val request = requireNotNull(prepare(HttpMethod.POST, Payload(12)))
        assertEquals("""{"position":12}""", request.upload?.decodeToString())
        assertTrue(
            request.headers
                .getValue("Content-Type")
                .single()
                .startsWith("application/json"),
        )
    }

    @Test
    fun onlyRetriesReads() {
        assertNull(transport.decode(requireNotNull(prepare(HttpMethod.GET)), null))
        for (method in listOf(HttpMethod.POST, HttpMethod.DELETE)) {
            assertThrows(ApiClientException::class.java) {
                transport.decode(requireNotNull(prepare(method)), null)
            }
        }
    }

    @Test
    fun preservesStatusAndDoesNotRetryHttpErrors() {
        val request = requireNotNull(prepare(HttpMethod.GET))
        val response = EngineResponse(200, emptyMap(), Buffer().writeUtf8("ok"), 0, 0)
        assertEquals("ok", transport.decode(request, response)?.body?.decodeToString())
        assertThrows(InvalidStatusException::class.java) {
            transport.decode(request, EngineResponse(401, emptyMap(), Buffer(), 0, 0))
        }
    }
}
