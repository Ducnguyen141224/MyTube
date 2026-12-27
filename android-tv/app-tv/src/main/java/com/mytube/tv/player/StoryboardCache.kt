package com.mytube.tv.player

import androidx.compose.ui.graphics.ImageBitmap
import java.util.LinkedHashMap

/**
 * Pure JVM LRU byte-capped cache for storyboard sprite sheets.
 * Defaults to a strict 16 MB cap to prevent OOM on 1–2 GB Android TV boxes.
 */
class ByteBoundedLruCache<V : Any>(
    val maxBytes: Int,
    private val sizeOf: (V) -> Int,
) {
    init {
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    private val lock = Any()
    private val map = LinkedHashMap<String, V>(16, 0.75f, true)
    private var currentBytes: Int = 0

    fun get(key: String): V? = synchronized(lock) { map[key] }

    fun put(key: String, value: V) = synchronized(lock) {
        val entryBytes = sizeOf(value).coerceAtLeast(1)
        if (entryBytes > maxBytes) {
            // Single entry exceeds the entire cap; refuse to store rather than blow RAM budget.
            map.remove(key)?.let { currentBytes -= sizeOf(it).coerceAtLeast(1) }
            return@synchronized
        }
        map.put(key, value)?.let { old ->
            currentBytes -= sizeOf(old).coerceAtLeast(1)
        }
        currentBytes += entryBytes
        trimLocked()
    }

    fun remove(key: String): V? = synchronized(lock) {
        val removed = map.remove(key)
        if (removed != null) currentBytes -= sizeOf(removed).coerceAtLeast(1)
        removed
    }

    fun clear() = synchronized(lock) {
        map.clear()
        currentBytes = 0
    }

    fun sizeBytes(): Int = synchronized(lock) { currentBytes }

    fun entryCount(): Int = synchronized(lock) { map.size }

    private fun trimLocked() {
        val iter = map.entries.iterator()
        while (currentBytes > maxBytes && iter.hasNext()) {
            val eldest = iter.next()
            currentBytes -= sizeOf(eldest.value).coerceAtLeast(1)
            iter.remove()
        }
    }
}

/** Shared storyboard sprite sheet cache capped at exactly 16 MB. */
object StoryboardCache {
    const val MAX_BYTES: Int = 16 * 1024 * 1024

    val sheets = ByteBoundedLruCache<ImageBitmap>(
        maxBytes = MAX_BYTES,
        sizeOf = { bmp -> (bmp.width * bmp.height * 4).coerceAtLeast(1) },
    )
}
