package com.github.damontecres.wholphin.services

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jellyfin.sdk.api.client.ApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinGetClientTest {
    private var installed = false
    private val access = io.mockk.spyk(JellyfinAccess(mockk(), mockk(), mockk()))
    private val seen = mutableListOf<Request>()
    private val standard =
        OkHttpClient
            .Builder()
            .addInterceptor(access)
            .addInterceptor { chain ->
                val request = chain.request()
                seen.add(request)
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (installed) 200 else 404)
                    .message(if (installed) "OK" else "Missing")
                    .body((if (installed) """{"version":1,"serverUrl":"https://seerr.example.org"}""" else "missing").toResponseBody())
                    .build()
            }.build()
    private val client = JellyfinGetClient(standard, access, mockk())

    @Test
    fun preservesCustomHeadersAndQueryOnStandardPath() =
        runTest {
            val url = "http://media.example.org/Items?Limit=12"
            every { access.authorization(url) } returns "test"
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("X-Row", "featured")
                    .build()
            client.get(request) { status, body ->
                assertEquals(404, status)
                assertEquals("missing", body.string())
            }
            val sent = seen.single()
            assertEquals(url, sent.url.toString())
            assertEquals("featured", sent.header("X-Row"))
            assertEquals(listOf("test"), sent.headers("Authorization"))
        }

    @Test
    fun missingPluginIsOptional() =
        runTest {
            val api = mockk<ApiClient>()
            every { api.baseUrl } returns "http://media.example.org/base"
            every { access.authorization(any()) } returns null
            val plugin = ServerPluginApi(client, api)
            assertFalse(plugin.checkInstalled())
            assertNull(plugin.fetchHomePageSettings())
            assertNull(plugin.fetchSeerrSettings())
            assertEquals(listOf("public", "homesettings", "seerrsettings"), seen.map { it.url.pathSegments.last() })
            seen.forEach { assertNull(it.header("Authorization")) }
        }

    @Test
    fun installedPluginDecodesSettingsUnderServerBasePath() =
        runTest {
            installed = true
            val api = mockk<ApiClient>()
            every { api.baseUrl } returns "http://media.example.org/base/"
            every { access.authorization(any()) } returns "test"
            val plugin = ServerPluginApi(client, api)
            assertTrue(plugin.checkInstalled())
            assertEquals("https://seerr.example.org", plugin.fetchSeerrSettings()?.serverUrl)
            assertEquals("/base/wholphin/seerrsettings", seen.last().url.encodedPath)
            seen.forEach { assertEquals("test", it.header("Authorization")) }
        }
}
