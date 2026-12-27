package com.mytube.tv.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerKeyRouterAndTrackerTest {
    @Test
    fun `hidden OK only toggles play-pause when no interactive overlay is shown`() {
        assertTrue(
            PlayerKeyRouter.shouldInterceptHiddenOk(
                osdHidden = true,
                screensaverVisible = false,
                endScreenVisible = false,
                skipToastVisible = false,
                skipPromptVisible = false,
                upNextVisible = false,
                errorVisible = false,
            ),
        )
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(true, false, endScreenVisible = true, false, false, false, false))
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(true, false, false, skipToastVisible = true, false, false, false))
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(true, false, false, false, skipPromptVisible = true, false, false))
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(true, false, false, false, false, upNextVisible = true, false))
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(true, false, false, false, false, false, errorVisible = true))
        assertFalse(PlayerKeyRouter.shouldInterceptHiddenOk(osdHidden = false, false, false, false, false, false, false))
    }

    @Test
    fun `request tracker invalidates stale tokens on switch or clear`() {
        val tracker = RequestTracker()
        val first = tracker.nextToken()
        assertTrue(tracker.isCurrent(first))

        val second = tracker.nextToken()
        assertFalse(tracker.isCurrent(first))
        assertTrue(tracker.isCurrent(second))

        tracker.invalidate()
        assertFalse(tracker.isCurrent(second))
    }

    @Test
    fun `focus memory tracks lastShelfId across shelf switches`() {
        val fm = FocusMemory()
        fm.remember("home_0_Top", 3)
        fm.remember("home_1_Shorts", 2)
        assertEquals("home_1_Shorts", fm.lastShelfId)
        assertEquals(3, fm.get("home_0_Top"))
        assertEquals(2, fm.get("home_1_Shorts"))
        fm.clear()
        assertEquals(null, fm.lastShelfId)
    }
}
