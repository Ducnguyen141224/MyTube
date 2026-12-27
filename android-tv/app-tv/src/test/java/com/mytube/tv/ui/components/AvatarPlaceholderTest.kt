package com.mytube.tv.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AvatarPlaceholderTest {

    @Test
    fun `channelInitials handles empty single multi-word and unicode names`() {
        assertEquals("?", channelInitials(""))
        assertEquals("?", channelInitials("   "))
        assertEquals("VT", channelInitials("VTV"))
        assertEquals("V2", channelInitials("VTV 24"))
        assertEquals("VN", channelInitials("VTV News"))
        assertEquals("A", channelInitials("a"))
        assertEquals("ĐN", channelInitials("Đức Nguyễn"))
    }

    @Test
    fun `avatarColorFor is deterministic and avoids blank grey for real names`() {
        val blankColor = avatarColorFor("")
        assertEquals(Color(0xFF3A3A3A), blankColor)
        val c1 = avatarColorFor("VTV24")
        val c2 = avatarColorFor("VTV24")
        assertEquals(c1, c2)
        assertNotEquals(blankColor, c1)
    }
}
