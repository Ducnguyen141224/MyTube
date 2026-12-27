package com.mytube.tv.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusMemoryTest {
    @Test
    fun `remembers focused index per shelf independently and evicts eldest`() {
        val memory = FocusMemory(maxShelves = 2)
        memory.remember("home_trending", 4)
        memory.remember("home_music", 2)
        assertEquals(4, memory.get("home_trending"))
        assertEquals(2, memory.get("home_music"))
        assertEquals(0, memory.get("unknown"))

        // Adding a third evicts least recently accessed ("home_music" was touched last? Wait: home_music was just read!)
        memory.remember("home_shorts", 1)
        assertEquals(2, memory.get("home_music"))
        assertEquals(0, memory.get("home_trending"))
        assertEquals(1, memory.get("home_shorts"))
    }
}
