package com.mytube.tv.ui.navigation

/** Tracks last-focused item index per shelf/grid and last active shelf so Home restores focus on Back. */
class FocusMemory(private val maxShelves: Int = 64) {
    private val shelfPositions = LinkedHashMap<String, Int>(16, 0.75f, true)
    var lastShelfId: String? = null
        private set

    fun remember(shelfId: String, index: Int) {
        if (index < 0) return
        lastShelfId = shelfId
        shelfPositions[shelfId] = index
        if (shelfPositions.size > maxShelves) {
            val iter = shelfPositions.entries.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
    }

    fun get(shelfId: String, fallback: Int = 0): Int = shelfPositions[shelfId] ?: fallback

    fun clear() {
        lastShelfId = null
        shelfPositions.clear()
    }
}
