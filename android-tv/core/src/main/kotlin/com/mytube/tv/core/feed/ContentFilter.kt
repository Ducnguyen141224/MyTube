package com.mytube.tv.core.feed

import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.VideoItem

data class ContentFilterConfig(
    val hideShorts: Boolean = false,
    val hideLive: Boolean = false,
    val hideUpcoming: Boolean = false,
    val hideWatched: Boolean = false,
    val blockedKeywords: Set<String> = emptySet(),
    val notInterested: Set<String> = emptySet(),
    val blockedChannels: Set<String> = emptySet(),
    val watchedIds: Set<String> = emptySet(),
)

/** Filters channels, keywords, Shorts, live streams, upcoming premieres, and watched videos. */
class ContentFilter(private val config: ContentFilterConfig) {
    private val keywords = config.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun allows(item: ContentItem, allowShorts: Boolean = false): Boolean = when (item) {
        is VideoItem -> allowsVideo(item, allowShorts)
        is ChannelItem -> item.url !in config.blockedChannels && item.id !in config.blockedChannels
        is PlaylistItem -> keywords.none { item.name.lowercase().contains(it) }
    }

    fun allowsVideo(v: VideoItem, allowShorts: Boolean = false): Boolean {
        if (v.channelUrl.isNotEmpty() && v.channelUrl in config.blockedChannels) return false
        if (!v.channelId.isNullOrEmpty() && v.channelId in config.blockedChannels) return false
        if (v.id in config.notInterested) return false
        if (!allowShorts && config.hideShorts && v.isShort) return false
        if (config.hideLive && v.isLive) return false
        if (config.hideUpcoming && v.isUpcoming) return false
        if (config.hideWatched && v.id in config.watchedIds) return false
        if (keywords.isNotEmpty()) {
            val title = v.displayTitle.lowercase()
            val channel = v.channelName.lowercase()
            if (keywords.any { title.contains(it) || channel.contains(it) }) return false
        }
        return true
    }

    fun <T : ContentItem> apply(items: List<T>, allowShorts: Boolean = false): List<T> =
        items.filter { allows(it, allowShorts) }
}
