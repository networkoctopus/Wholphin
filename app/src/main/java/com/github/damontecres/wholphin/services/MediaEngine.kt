package com.github.damontecres.wholphin.services

import android.content.Context
import android.net.http.HttpEngine
import android.os.Build
import androidx.annotation.RequiresExtension
import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.ExperimentalPreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

internal fun isServerUrl(
    url: String,
    serverUrl: String,
): Boolean {
    val target = url.toHttpUrlOrNull() ?: return false
    val server = serverUrl.toHttpUrlOrNull() ?: return false
    return target.scheme == server.scheme &&
        target.host == server.host &&
        target.port == server.port &&
        target.encodedPath.startsWith(server.encodedPath.trimEnd('/') + "/")
}

/** One connection pool for Jellyfin, Coil and ExoPlayer. Never store user credentials on the engine. */
@Singleton
class MediaEngine
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val preferences: DataStore<AppPreferences>,
    ) {
        suspend fun isEnabled(): Boolean = ExperimentalPreference.PreferHttp3.getter(preferences.data.first())

        private var initialized = false
        private var engine: HttpEngine? = null

        @RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
        @Synchronized
        fun get(url: String?): HttpEngine? {
            if (!initialized) {
                engine = createEngine(url)
                initialized = true
            }
            return engine
        }

        @RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
        private fun createEngine(url: String?): HttpEngine? =
            try {
                val builder = HttpEngine.Builder(context).setEnableQuic(true)
                url?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.let {
                    builder.addQuicHint(it.host, it.port, it.port)
                }
                builder.build()
            } catch (e: RuntimeException) {
                Timber.w("HttpEngine unavailable (%s)", e.javaClass.simpleName)
                null
            }
    }
