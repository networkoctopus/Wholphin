package com.github.damontecres.wholphin.services

import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.ExperimentalPreference
import com.github.damontecres.wholphin.preferences.updateAdvancedPreferences
import com.github.damontecres.wholphin.util.CoroutineContextApiClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Http3PreferenceTest {
    @Test
    fun defaultsOffAndSurvivesSerializationWithoutChangingCacheSize() {
        val pref = ExperimentalPreference.PreferHttp3
        val old = AppPreferences.getDefaultInstance().updateAdvancedPreferences { imageDiskCacheSizeBytes = 123456L }
        assertFalse(pref.getter(old))
        val stored = AppPreferences.parseFrom(pref.setter(old, true).toByteArray())
        assertFalse(pref.getter(stored))
        val enabled = ExperimentalPreference.Enable.setter(stored, true)
        assertTrue(pref.getter(enabled))
        assertEquals(123456L, enabled.advancedPreferences.imageDiskCacheSizeBytes)
        assertFalse(pref.getter(pref.setter(enabled, false)))
    }

    @Test
    fun existingClientObservesBothSwitchDirections() =
        runTest {
            val settings = MutableStateFlow(AppPreferences.getDefaultInstance())
            val dataStore = mockk<DataStore<AppPreferences>>()
            every { dataStore.data } returns settings
            val engine = MediaEngine(mockk(), dataStore)
            val api = mockk<ApiClient>()
            val normal = RawResponse(byteArrayOf(1), 200, emptyMap())
            val alternate = RawResponse(byteArrayOf(2), 200, emptyMap())
            val transport = mockk<JellyfinTransport>()
            coEvery { transport.isEnabled() } coAnswers { engine.isEnabled() }
            every { transport.prepare(any(), any(), any(), any(), any(), any()) } returns mockk(relaxed = true)
            coEvery { transport.execute(any()) } returns alternate
            coEvery { api.request(any(), any(), any(), any(), any()) } returns normal
            val wrapper = CoroutineContextApiClient(api, coroutineContext, transport)
            assertSame(normal, wrapper.request(pathTemplate = "/Items"))
            settings.value = ExperimentalPreference.PreferHttp3.setter(settings.value, true)
            assertSame(normal, wrapper.request(pathTemplate = "/Items"))
            settings.value = ExperimentalPreference.Enable.setter(settings.value, true)
            assertSame(alternate, wrapper.request(pathTemplate = "/Items"))
            settings.value = ExperimentalPreference.Enable.setter(settings.value, false)
            assertSame(normal, wrapper.request(pathTemplate = "/Items"))
            settings.value = ExperimentalPreference.Enable.setter(settings.value, true)
            settings.value = ExperimentalPreference.PreferHttp3.setter(settings.value, false)
            assertSame(normal, wrapper.request(pathTemplate = "/Items"))
            coVerify(exactly = 1) { transport.execute(any()) }
            coVerify(exactly = 4) { api.request(any(), any(), any(), any(), any()) }
        }

    @Test
    fun fallbackSharesTheOriginalRequestDeadline() =
        runTest {
            val api = mockk<ApiClient>()
            val transport = mockk<JellyfinTransport>()
            val prepared = mockk<ApiRequest>()
            every { prepared.timeoutMillis } returns 100L
            coEvery { transport.isEnabled() } returns true
            every { transport.prepare(any(), any(), any(), any(), any(), any()) } returns prepared
            coEvery { transport.execute(prepared) } coAnswers {
                delay(60)
                null
            }
            coEvery { api.request(any(), any(), any(), any(), any()) } coAnswers {
                delay(60)
                RawResponse(byteArrayOf(), 200, emptyMap())
            }
            val wrapper = CoroutineContextApiClient(api, coroutineContext, transport)
            val result = runCatching { wrapper.request(pathTemplate = "/Items") }
            assertTrue(result.exceptionOrNull() is TimeoutException)
            coVerify(exactly = 1) { api.request(any(), any(), any(), any(), any()) }
        }
}
