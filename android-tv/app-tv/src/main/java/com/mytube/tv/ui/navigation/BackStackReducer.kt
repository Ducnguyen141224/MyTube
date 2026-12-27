package com.mytube.tv.ui.navigation

/** Typed routes for the MyTube Android TV shell. */
sealed interface TvRoute {
    data object Home : TvRoute
    data class Search(val initialQuery: String = "") : TvRoute
    data object Subscriptions : TvRoute
    data class Shorts(val startVideoId: String? = null) : TvRoute
    data object Music : TvRoute
    data object Library : TvRoute
    data object History : TvRoute
    data class Channel(val url: String, val name: String = "") : TvRoute
    data class Playlist(val url: String, val title: String = "") : TvRoute
    data class LocalPlaylist(val playlistId: Long, val title: String = "") : TvRoute
    data object Account : TvRoute
    data object LanCast : TvRoute
    data class Settings(val initialCategory: String? = null) : TvRoute
    data object Watch : TvRoute

    val isTopLevelRailRoute: Boolean
        get() = this is Home ||
            this is Search ||
            this is Subscriptions ||
            this is Shorts ||
            this is Music ||
            this is Library ||
            this is Account ||
            this is Settings
}

enum class PlayerOverlay {
    None,
    Osd,
    Settings,
    Description,
    Comments,
    LiveChat,
    Queue,
    Captions,
    SaveToPlaylist,
    Stats,
    VideoMenu,
}

data class NavigationState(
    val backStack: List<TvRoute> = listOf(TvRoute.Home),
    val railExpanded: Boolean = false,
    val activePlayerOpen: Boolean = false,
    val playerOverlay: PlayerOverlay = PlayerOverlay.None,
    val dialogOpen: Boolean = false,
    val lastBackPressAtMs: Long = 0L,
    val showExitToast: Boolean = false,
) {
    val currentRoute: TvRoute get() = backStack.lastOrNull() ?: TvRoute.Home
}

sealed interface BackOutcome {
    data class Updated(val state: NavigationState) : BackOutcome
    data object ExitApp : BackOutcome
}

/**
 * Pure deterministic Back-stack reducer for Android TV remote Back button:
 * 1. Dismiss dialog
 * 2. Dismiss active player sub-panel (Settings/Comments/Description/LiveChat/Queue/Captions/Stats)
 * 3. Hide Watch OSD
 * 4. Close full-screen Player back to previous browsing screen
 * 5. Pop backStack toward Home
 * 6. Collapse expanded Navigation Rail if open (or expand rail if user is inside Home content)
 * 7. Double-Back confirmation within [EXIT_WINDOW_MS] to exit cleanly
 */
object BackStackReducer {
    const val EXIT_WINDOW_MS = 2_000L

    fun navigate(state: NavigationState, route: TvRoute, replaceTop: Boolean = false): NavigationState {
        if (route is TvRoute.Watch) {
            return state.copy(
                activePlayerOpen = true,
                playerOverlay = PlayerOverlay.Osd,
                railExpanded = false,
                showExitToast = false,
            )
        }
        val nextStack = when {
            route.isTopLevelRailRoute -> {
                if (route is TvRoute.Home) listOf(TvRoute.Home)
                else listOf(TvRoute.Home, route)
            }
            replaceTop && state.backStack.isNotEmpty() -> state.backStack.dropLast(1) + route
            state.backStack.lastOrNull() == route -> state.backStack
            else -> state.backStack + route
        }
        return state.copy(
            backStack = nextStack,
            activePlayerOpen = false,
            playerOverlay = PlayerOverlay.None,
            railExpanded = false,
            showExitToast = false,
        )
    }

    fun onBack(state: NavigationState, nowMs: Long): BackOutcome {
        if (state.dialogOpen) {
            return BackOutcome.Updated(state.copy(dialogOpen = false, showExitToast = false))
        }
        if (state.activePlayerOpen) {
            return when (state.playerOverlay) {
                PlayerOverlay.Settings,
                PlayerOverlay.Description,
                PlayerOverlay.Comments,
                PlayerOverlay.LiveChat,
                PlayerOverlay.Queue,
                PlayerOverlay.Captions,
                PlayerOverlay.SaveToPlaylist,
                PlayerOverlay.Stats,
                PlayerOverlay.VideoMenu,
                -> BackOutcome.Updated(state.copy(playerOverlay = PlayerOverlay.Osd, showExitToast = false))

                PlayerOverlay.Osd -> BackOutcome.Updated(state.copy(playerOverlay = PlayerOverlay.None, showExitToast = false))

                PlayerOverlay.None -> BackOutcome.Updated(
                    state.copy(activePlayerOpen = false, playerOverlay = PlayerOverlay.None, showExitToast = false),
                )
            }
        }
        if (state.playerOverlay != PlayerOverlay.None) {
            return BackOutcome.Updated(state.copy(playerOverlay = PlayerOverlay.None, showExitToast = false))
        }
        if (state.railExpanded) {
            return BackOutcome.Updated(state.copy(railExpanded = false, showExitToast = false))
        }
        if (state.backStack.size > 1) {
            return BackOutcome.Updated(state.copy(backStack = state.backStack.dropLast(1), showExitToast = false))
        }
        // At root Home screen: require double Back within window
        return if (state.lastBackPressAtMs > 0L && nowMs - state.lastBackPressAtMs <= EXIT_WINDOW_MS) {
            BackOutcome.ExitApp
        } else {
            BackOutcome.Updated(state.copy(lastBackPressAtMs = nowMs, showExitToast = true))
        }
    }
}
