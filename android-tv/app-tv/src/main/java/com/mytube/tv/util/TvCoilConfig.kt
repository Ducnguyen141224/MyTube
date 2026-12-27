package com.mytube.tv.util

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient

/**
 * Strictly RAM-bounded Coil 3 image loader tuned for Android TV boxes (1–2 GB RAM AND 4K HDR TVs):
 * - Memory cache capped at <= 24 MB (12 MB on low-RAM devices)
 * - Disk cache capped at <= 64 MB
 */
object TvCoilConfig {
    const val MAX_MEMORY_CACHE_BYTES: Long = 24L * 1024L * 1024L
    const val LOW_RAM_MEMORY_CACHE_BYTES: Long = 12L * 1024L * 1024L
    const val MAX_DISK_CACHE_BYTES: Long = 64L * 1024L * 1024L

    fun createImageLoader(
        context: Context,
        okHttpClient: OkHttpClient,
        isLowRam: Boolean,
    ): ImageLoader {
        val memCap = if (isLowRam) LOW_RAM_MEMORY_CACHE_BYTES else MAX_MEMORY_CACHE_BYTES
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(memCap)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(MAX_DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(if (isLowRam) 0 else 120)
            .build()
    }
}
