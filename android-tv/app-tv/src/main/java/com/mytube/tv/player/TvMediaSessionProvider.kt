package com.mytube.tv.player

import androidx.media3.common.Player

/** Thin bridge exposed by Application to PlaybackService so remote media buttons control the shared player. */
interface TvMediaSessionProvider {
    fun getSharedPlayer(): Player
    fun hasNext(): Boolean
    fun hasPrevious(): Boolean
    fun skipNext()
    fun skipPrevious()
}
