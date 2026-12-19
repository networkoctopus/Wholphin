package com.github.damontecres.wholphin.ui

import androidx.compose.runtime.Composable
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.CacheStrategy
import coil3.network.ConnectivityChecker
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.request.Options
import coil3.request.crossfade
import coil3.util.DebugLogger
import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.ArtworkClient
import timber.log.Timber
import kotlin.time.ExperimentalTime

@Composable
fun CoilConfig(
    prefs: AppPreferences,
    artworkClient: ArtworkClient,
    debugLogging: Boolean,
    enableCache: Boolean = true,
) = CoilConfig(
    diskCacheSizeBytes =
        prefs.advancedPreferences.imageDiskCacheSizeBytes.let {
            if (it < AppPreference.ImageDiskCacheSize.min * AppPreference.MEGA_BIT) {
                AppPreference.ImageDiskCacheSize.defaultValue * AppPreference.MEGA_BIT
            } else {
                it
            }
        },
    artworkClient = artworkClient,
    debugLogging = debugLogging,
    enableCache = enableCache,
)

/**
 * Configure Coil image loading
 */
@OptIn(ExperimentalTime::class, ExperimentalCoilApi::class)
@Composable
fun CoilConfig(
    diskCacheSizeBytes: Long,
    artworkClient: ArtworkClient,
    debugLogging: Boolean,
    enableCache: Boolean = true,
) {
    setSingletonImageLoaderFactory { ctx ->
        Timber.i("Image diskCacheSizeBytes=$diskCacheSizeBytes")
        ImageLoader
            .Builder(ctx)
            .apply {
                if (enableCache) {
                    memoryCache(MemoryCache.Builder().maxSizePercent(ctx).build())
                    diskCache(
                        DiskCache
                            .Builder()
                            .directory(ctx.cacheDir.resolve("coil3_image_cache"))
                            .maxSizeBytes(diskCacheSizeBytes)
                            .build(),
                    )
                } else {
                    memoryCache(null)
                    diskCache(null)
                }
            }.crossfade(false)
            .logger(if (debugLogging) DebugLogger() else null)
            .components {
                add(
                    NetworkFetcher.Factory(
                        cacheStrategy = { WholphinCacheStrategy(CacheControlCacheStrategy()) },
                        networkClient = { if (debugLogging) TimedArtworkClient(artworkClient) else artworkClient },
                        // Disable connectivity checker which may be unreliable for VPNs and/or some versions of Android
                        connectivityChecker = { ConnectivityChecker { true } },
                    ),
                )
            }.build()
    }
}

// Time both transports without logging URLs that may contain credentials.
@OptIn(ExperimentalCoilApi::class)
private class TimedArtworkClient(
    private val delegate: NetworkClient,
) : NetworkClient {
    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (NetworkResponse) -> T,
    ): T {
        val start = android.os.SystemClock.elapsedRealtime()
        return delegate.executeRequest(request) { response ->
            Timber.v("Artwork status=%d elapsed=%dms", response.code, android.os.SystemClock.elapsedRealtime() - start)
            block(response)
        }
    }
}

/**
 * This [CacheStrategy] always prefers the cached response for Trickplay images,
 * otherwise the decision is delegated to the provided [CacheStrategy]
 *
 * The expectation is that Trickplay images will be prefetched so the cache will always be warm
 */
@OptIn(ExperimentalCoilApi::class)
private class WholphinCacheStrategy(
    private val delegate: CacheStrategy,
) : CacheStrategy {
    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult =
        if (networkRequest.url.contains("/Trickplay/")) {
            CacheStrategy.ReadResult(cacheResponse)
        } else {
            delegate.read(cacheResponse, networkRequest, options)
        }

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult = delegate.write(cacheResponse, networkRequest, networkResponse, options)
}
