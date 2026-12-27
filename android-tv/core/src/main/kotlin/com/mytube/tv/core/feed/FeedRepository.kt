package com.mytube.tv.core.feed

import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.services.ChannelRssClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

interface FeedStore {
    suspend fun subscribedChannels(): List<ChannelItem>
    suspend fun upsertFeedVideos(channel: ChannelItem, videos: List<VideoItem>)
    suspend fun pruneOlderThan(cutoffMs: Long)
    suspend fun pruneUnsubscribed()
}

/** Parallel subscription RSS refresh manager (bounded concurrency = 8) with optional browse fallback on RSS 404/503. */
class FeedRepository(
    private val store: FeedStore,
    private val rssClient: ChannelRssClient,
    private val channelFallback: (suspend (ChannelItem) -> List<VideoItem>)? = null,
) {
    @Volatile
    var lastRefreshMs: Long = 0L
        private set

    suspend fun refresh(
        maxConcurrency: Int = 8,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = coroutineScope {
        val subs = store.subscribedChannels()
        val gate = Semaphore(maxConcurrency.coerceAtLeast(1))
        val done = AtomicInteger(0)
        val failed = AtomicInteger(0)
        onProgress(0, subs.size)
        subs.map { sub ->
            async {
                gate.withPermit {
                    runCatching { rssClient.fetch(sub.id).second }
                        .recoverCatching { err ->
                            val fb = channelFallback ?: throw err
                            fb(sub)
                        }
                        .onSuccess { videos -> store.upsertFeedVideos(sub, videos) }
                        .onFailure { failed.incrementAndGet() }
                    onProgress(done.incrementAndGet(), subs.size)
                }
            }
        }.awaitAll()
        store.pruneUnsubscribed()
        store.pruneOlderThan(System.currentTimeMillis() - 120L * 86_400_000L)
        lastRefreshMs = System.currentTimeMillis()
        failed.get()
    }
}
