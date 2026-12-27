package com.mytube.tv.ui.navigation

import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure monotonic request tracker preventing stale A->B async responses from overwriting
 * the latest chip, search query, or channel tab result.
 */
class RequestTracker {
    private val generation = AtomicInteger(0)

    fun nextToken(): Int = generation.incrementAndGet()

    fun isCurrent(token: Int): Boolean = generation.get() == token

    fun invalidate() {
        generation.incrementAndGet()
    }
}

/**
 * Pure key-routing guard for WatchScreen hidden-OSD OK/Enter presses (A01):
 * only intercept OK for play/pause or 2x hold boost when NO interactive overlay action
 * (EndScreen card, Skip/Unskip toast, Up Next countdown, error Retry, or screensaver) is visible.
 */
object PlayerKeyRouter {
    fun shouldInterceptHiddenOk(
        osdHidden: Boolean,
        screensaverVisible: Boolean,
        endScreenVisible: Boolean,
        skipToastVisible: Boolean,
        skipPromptVisible: Boolean,
        upNextVisible: Boolean,
        errorVisible: Boolean,
    ): Boolean {
        if (!osdHidden) return false
        return !(screensaverVisible || endScreenVisible || skipToastVisible || skipPromptVisible || upNextVisible || errorVisible)
    }
}
