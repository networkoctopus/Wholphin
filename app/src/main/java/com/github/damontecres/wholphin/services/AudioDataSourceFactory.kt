@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.services

import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpEngineDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioDataSourceFactory
    @Inject
    constructor(
        @param:AuthOkHttpClient client: OkHttpClient,
        private val access: JellyfinAccess,
        private val engine: MediaEngine,
    ) : DataSource.Factory {
        private val standard = OkHttpDataSource.Factory(client)

        private fun source(url: String): DataSource? {
            // Media3 opens streams synchronously on its loader thread, never the UI thread.
            if (url.startsWith("https://", ignoreCase = true) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 7 &&
                runBlocking { engine.isEnabled() }
            ) {
                engine.get(url)?.let { http ->
                    try {
                        return HttpEngineDataSource.Factory(http) { it.run() }.createDataSource()
                    } catch (_: RuntimeException) {
                        // Unsupported platform implementation. Use the standard audio client.
                    }
                }
            }
            return null
        }

        override fun createDataSource(): DataSource = AudioSource(access, standard, ::source)
    }

internal class AudioSource(
    private val access: JellyfinAccess,
    private val standard: DataSource.Factory,
    private val select: (String) -> DataSource?,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
        active?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val auth = access.authorization(url)
        val preferred = if (auth != null) select(url) else null
        val source = preferred ?: standard.createDataSource()
        active = source
        listeners.forEach(source::addTransferListener)
        return source.open(
            if (auth == null ||
                preferred == null
            ) {
                dataSpec
            } else {
                dataSpec.withAdditionalHeaders(mapOf("Authorization" to auth))
            },
        )
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = checkNotNull(active).read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        val source = active
        active = null
        source?.close()
    }
}
