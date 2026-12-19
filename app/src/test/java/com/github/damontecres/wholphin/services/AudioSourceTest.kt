package com.github.damontecres.wholphin.services

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSourceTest {
    private val url = "https://media.example.org/jellyfin/Audio/1/stream"

    @Test
    fun scopesCredentialsToActiveServerAndAccount() {
        val servers = mockk<ServerRepository>()
        val user = mockk<CurrentUser>()
        val current = MutableStateFlow<CurrentUser?>(user)
        every { servers.current } returns current
        every { user.server.url } returns "https://media.example.org/jellyfin"
        every { user.user.accessToken } returns "test-token"
        val access = JellyfinAccess(servers, ClientInfo("Test", "1.0"), DeviceInfo("test-id", "TV"))
        assertTrue(access.authorization(url)!!.contains("test-token"))
        assertNull(access.authorization("https://external.example.org/jellyfin/Audio"))
        assertNull(access.authorization("https://media.example.org/other"))
        current.value = null
        assertNull(access.authorization(url))
    }

    @Test
    fun rechecksAccessOnReopenAndForwardsListeners() {
        val access = mockk<JellyfinAccess>()
        val uri = mockk<Uri>()
        every { uri.toString() } returns url
        val spec =
            DataSpec
                .Builder()
                .setUri(uri)
                .setPosition(5L)
                .build()
        every { access.authorization(url) } returns "test" andThen null
        val preferred = mockk<DataSource>(relaxed = true)
        val standard = mockk<DataSource>(relaxed = true)
        every { preferred.open(match { it.httpRequestHeaders["Authorization"] == "test" && it.position == 5L }) } returns 100L
        every { standard.open(spec) } returns 50L
        val listener = mockk<TransferListener>()
        val source = AudioSource(access, DataSource.Factory { standard }) { preferred }
        source.addTransferListener(listener)
        assertEquals(100L, source.open(spec))
        source.close()
        assertEquals(50L, source.open(spec))
        source.close()
        verify {
            preferred.addTransferListener(listener)
            preferred.close()
            standard.addTransferListener(listener)
            standard.close()
        }
    }
}
