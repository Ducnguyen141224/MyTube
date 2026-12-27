package com.mytube.tv.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackStackReducerTest {
    @Test
    fun `back closes dialog before player overlay`() {
        val state = NavigationState(
            backStack = listOf(TvRoute.Home, TvRoute.Search()),
            activePlayerOpen = true,
            playerOverlay = PlayerOverlay.Settings,
            dialogOpen = true,
        )
        val outcome = BackStackReducer.onBack(state, nowMs = 1_000L)
        assertTrue(outcome is BackOutcome.Updated)
        val next = (outcome as BackOutcome.Updated).state
        assertFalse(next.dialogOpen)
        assertEquals(PlayerOverlay.Settings, next.playerOverlay)
        assertTrue(next.activePlayerOpen)
    }

    @Test
    fun `back walks player panel then osd then closes player then pops route`() {
        var state = NavigationState(
            backStack = listOf(TvRoute.Home, TvRoute.Channel("https://www.youtube.com/@demo", "Demo")),
            activePlayerOpen = true,
            playerOverlay = PlayerOverlay.Comments,
        )

        // 1. Comments panel -> OSD
        state = (BackStackReducer.onBack(state, 1_000L) as BackOutcome.Updated).state
        assertEquals(PlayerOverlay.Osd, state.playerOverlay)
        assertTrue(state.activePlayerOpen)

        // 2. OSD -> hidden player
        state = (BackStackReducer.onBack(state, 1_200L) as BackOutcome.Updated).state
        assertEquals(PlayerOverlay.None, state.playerOverlay)
        assertTrue(state.activePlayerOpen)

        // 3. Hidden player -> Channel route
        state = (BackStackReducer.onBack(state, 1_400L) as BackOutcome.Updated).state
        assertFalse(state.activePlayerOpen)
        assertEquals(TvRoute.Channel("https://www.youtube.com/@demo", "Demo"), state.currentRoute)

        // 4. Channel -> Home
        state = (BackStackReducer.onBack(state, 1_600L) as BackOutcome.Updated).state
        assertEquals(TvRoute.Home, state.currentRoute)
    }

    @Test
    fun `back collapses expanded rail before exit confirmation`() {
        var state = NavigationState(backStack = listOf(TvRoute.Home), railExpanded = true)
        state = (BackStackReducer.onBack(state, 1_000L) as BackOutcome.Updated).state
        assertFalse(state.railExpanded)
        assertFalse(state.showExitToast)

        // First root back shows exit toast
        state = (BackStackReducer.onBack(state, 1_500L) as BackOutcome.Updated).state
        assertTrue(state.showExitToast)

        // Second back within 2s exits
        val exitOutcome = BackStackReducer.onBack(state, 3_000L)
        assertEquals(BackOutcome.ExitApp, exitOutcome)
    }

    @Test
    fun `back outside exit window resets confirmation timer`() {
        var state = NavigationState(backStack = listOf(TvRoute.Home))
        state = (BackStackReducer.onBack(state, 1_000L) as BackOutcome.Updated).state
        assertTrue(state.showExitToast)

        val second = BackStackReducer.onBack(state, 1_000L + BackStackReducer.EXIT_WINDOW_MS + 100L)
        assertTrue(second is BackOutcome.Updated)
        assertTrue((second as BackOutcome.Updated).state.showExitToast)
    }

    @Test
    fun `top level rail navigation resets intermediate stack`() {
        var state = NavigationState(
            backStack = listOf(TvRoute.Home, TvRoute.Channel("u1", "C1"), TvRoute.Playlist("p1", "P1")),
        )
        state = BackStackReducer.navigate(state, TvRoute.Subscriptions)
        assertEquals(listOf(TvRoute.Home, TvRoute.Subscriptions), state.backStack)

        state = BackStackReducer.navigate(state, TvRoute.Home)
        assertEquals(listOf(TvRoute.Home), state.backStack)
    }
}
