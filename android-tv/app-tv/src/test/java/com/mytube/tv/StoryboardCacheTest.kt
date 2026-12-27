package com.mytube.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryboardCacheTest {
    @Test
    fun `lru cache evicts oldest unused sheet when byte cap exceeded`() {
        val cache = ByteBoundedLruCache<ByteArray>(maxBytes = 100, sizeOf = { it.size })
        cache.put("a", ByteArray(40))
        cache.put("b", ByteArray(40))
        // Touch "a" so "b" becomes least recently used
        assertNotNull(cache.get("a"))
        cache.put("c", ByteArray(40))

        assertTrue(cache.sizeBytes() <= 100)
        assertNotNull(cache.get("a"))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("c"))
        assertEquals(80, cache.sizeBytes())
    }

    @Test
    fun `oversized single sheet is rejected without exceeding cap`() {
        val cache = ByteBoundedLruCache<ByteArray>(maxBytes = 100, sizeOf = { it.size })
        cache.put("small", ByteArray(50))
        cache.put("huge", ByteArray(150))

        assertEquals(50, cache.sizeBytes())
        assertNotNull(cache.get("small"))
        assertNull(cache.get("huge"))
    }

    @Test
    fun `global storyboard cap is strictly 16 mb`() {
        assertEquals(16 * 1024 * 1024, StoryboardCache.MAX_BYTES)
    }
}
