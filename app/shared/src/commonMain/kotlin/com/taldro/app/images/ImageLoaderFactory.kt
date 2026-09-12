package com.taldro.app.images

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.taldro.app.net.TaldroClient
import kotlinx.coroutines.flow.StateFlow
import okio.Path

/**
 * One loader for the whole app (6.5). It fetches through the authenticated [TaldroClient.http], so
 * the bearer header and the timeouts are the app's, and honours `Cache-Control` plus `ETag`, so an
 * expired entry is revalidated with `If-None-Match` and a 304 refreshes it.
 *
 * `diskCacheDir` is a parameter because `commonMain` cannot ask a `PlatformContext` for a cache
 * directory; `TaldroApplication` passes `cacheDir/taldro_images`.
 *
 * `KtorNetworkFetcherFactory`'s `cacheStrategy` and `CacheControlCacheStrategy` are `@ExperimentalCoilApi` in
 * 3.3.0; they are the whole point of 6.5's revalidation, so the opt-in is here rather than a second cache.
 */
@OptIn(ExperimentalCoilApi::class)
fun imageLoader(
    context: PlatformContext,
    client: TaldroClient,
    baseUrl: StateFlow<String>,
    diskCacheDir: Path,
): ImageLoader =
    ImageLoader
        .Builder(context)
        .components {
            add(ImageRefMapper(baseUrl))
            add(
                KtorNetworkFetcherFactory(
                    httpClient = { client.http },
                    cacheStrategy = { CacheControlCacheStrategy() },
                ),
            )
        }.memoryCache { MemoryCache.Builder().maxSizePercent(context, MEMORY_FRACTION).build() }
        .diskCache {
            DiskCache
                .Builder()
                .directory(diskCacheDir)
                .maxSizeBytes(DISK_CACHE_BYTES)
                .build()
        }.build()

private const val MEMORY_FRACTION = 0.25
private const val DISK_CACHE_BYTES = 128L * 1024 * 1024
