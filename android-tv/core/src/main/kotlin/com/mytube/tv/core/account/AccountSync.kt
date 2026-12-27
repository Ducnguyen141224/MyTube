package com.mytube.tv.core.account

import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.VideoItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Storage sink injected into [AccountSync] so `:core` stays 100% pure JVM. */
interface AccountLibrarySink {
    suspend fun upsertSubscription(channel: ChannelItem)
    suspend fun importHistory(videos: List<VideoItem>): Int
    suspend fun importSearches(queries: List<String>): Int
    /** Stores fetched account subscription videos into local feed cache so UI populates immediately. */
    suspend fun importFeedVideos(videos: List<VideoItem>): Int = 0
}

data class SyncResult(
    val subscriptions: Int,
    val history: Int,
    val searches: Int,
    val errors: List<String> = emptyList(),
)

/** Mutex-guarded account synchronization pulling subscriptions, history, and searches. */
class AccountSync(
    private val account: AccountRepository,
    private val sink: AccountLibrarySink,
) {
    private val mutex = Mutex()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _results = MutableSharedFlow<SyncResult>(extraBufferCapacity = 2)
    val results: SharedFlow<SyncResult> = _results.asSharedFlow()

    @Volatile
    var lastSyncMs: Long = 0L
        private set

    suspend fun syncIfStale(maxAgeMs: Long = 6L * 3_600_000L): SyncResult? =
        if (System.currentTimeMillis() - lastSyncMs < maxAgeMs) null else sync(report = false)

    suspend fun sync(report: Boolean = true): SyncResult? {
        if (!account.signedIn) return null
        return mutex.withLock {
            _running.value = true
            try {
                val errors = ArrayList<String>()
                val subs = runCatching {
                    account.subscribedChannels().onEach { sink.upsertSubscription(it) }.size
                }.onFailure { errors += "Subscriptions: ${it.message ?: "failed"}" }.getOrDefault(0)

                runCatching {
                    val subVideos = account.subscriptionsFeed().items
                    if (subVideos.isNotEmpty()) sink.importFeedVideos(subVideos)
                }.onFailure { errors += "SubscriptionsFeed: ${it.message ?: "failed"}" }

                val history = runCatching {
                    sink.importHistory(account.watchHistory())
                }.onFailure { errors += "History: ${it.message ?: "failed"}" }.getOrDefault(0)

                val searches = runCatching {
                    sink.importSearches(account.searchHistory())
                }.onFailure { errors += "Searches: ${it.message ?: "failed"}" }.getOrDefault(0)

                lastSyncMs = System.currentTimeMillis()
                SyncResult(subs, history, searches, errors).also {
                    if (report) _results.tryEmit(it)
                }
            } finally {
                _running.value = false
            }
        }
    }
}
