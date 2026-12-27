package com.mytube.tv.core.feed

import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.VideoItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.random.Random

/** Local history/search/RSS source read by [PersonalFeed]. */
interface PersonalFeedSource {
    suspend fun recentWatchedIds(limit: Int): List<Pair<String, Boolean>>
    suspend fun recentSearches(limit: Int): List<String>
    suspend fun recentSubscriptionVideos(sinceMs: Long, limit: Int): List<VideoItem>
}

/**
 * Smart local recommendation engine combining:
 * - Watch history seeds (latest 3 + shuffled older 30).
 * - Recent searches (top 2 + shuffled 6).
 * - 14-day fresh uploads from subscribed RSS feeds.
 * - Optional signed-in account Home feed (2 local : 1 account ratio).
 * - Channel diversity spread so no single channel clusters consecutive cards.
 */
class PersonalFeed(
    private val source: PersonalFeedSource,
    private val account: AccountRepository? = null,
    private val relatedProvider: suspend (String) -> List<ContentItem>,
    private val searchProvider: suspend (String) -> List<ContentItem>,
    private val random: Random = Random.Default,
) {
    private val seeds = ArrayDeque<String>()
    private val searches = ArrayDeque<String>()
    private val shown = HashSet<String>()
    private val explored = HashSet<String>()
    private var watched: Set<String> = emptySet()
    private var accountToken: String? = null
    private var accountDone = true
    private val personalPool = ArrayList<String>()

    var builtFromVideoId: String? = null
        private set

    val hasMore: Boolean
        get() = seeds.isNotEmpty() || searches.isNotEmpty() || !accountDone || personalPool.any { it !in explored }

    suspend fun first(): List<VideoItem> {
        seeds.clear()
        searches.clear()
        shown.clear()
        explored.clear()
        personalPool.clear()

        val history = source.recentWatchedIds(60)
        watched = history.map { it.first }.toHashSet()
        builtFromVideoId = history.firstOrNull()?.first
        val ordered = history.filter { !it.second }.map { it.first }.ifEmpty { history.map { it.first } }
        seeds += ordered.take(3)
        seeds += ordered.drop(3).take(30).shuffled(random)

        val recentQ = source.recentSearches(8)
        searches += recentQ.take(2)
        searches += recentQ.drop(2).shuffled(random)

        accountToken = null
        accountDone = account?.signedIn != true
        return page(first = true)
    }

    suspend fun next(): List<VideoItem> = page(first = false)

    fun addShown(items: List<ContentItem>) {
        items.filterIsInstance<VideoItem>().forEach {
            if (shown.add(it.id) && !it.isShort) personalPool += it.id
        }
    }

    private suspend fun page(first: Boolean): List<VideoItem> = coroutineScope {
        if (seeds.isEmpty() && searches.isEmpty()) {
            seeds += personalPool.filter { it !in explored }.shuffled(random).take(4)
        }
        val seedIds = List(minOf(if (first) 5 else 4, seeds.size)) { seeds.removeFirst() }
        explored += seedIds
        val queries = List(minOf(if (first) 2 else 1, searches.size)) { searches.removeFirst() }

        val accountJob = async {
            val acc = account
            if (accountDone || acc == null) {
                emptyList()
            } else {
                val feed = runCatching { acc.homeFeed(accountToken) }.getOrNull()
                accountToken = feed?.continuation
                if (feed == null || feed.continuation == null) accountDone = true
                feed?.items.orEmpty()
            }
        }
        val relatedJobs = seedIds.map { id -> async { runCatching { relatedProvider(id) }.getOrDefault(emptyList()) } }
        val searchJobs = queries.map { q -> async { runCatching { searchProvider(q) }.getOrDefault(emptyList()) } }
        val fresh = if (first) {
            val cutoff = System.currentTimeMillis() - 14L * 86_400_000L
            source.recentSubscriptionVideos(cutoff, 80).shuffled(random).take(12)
        } else {
            emptyList()
        }

        val pools = (relatedJobs.awaitAll() + searchJobs.awaitAll()).map { list ->
            val vids = list.filterIsInstance<VideoItem>().filter(::usable)
            (vids.take(4) + vids.drop(4).take(10).shuffled(random).take(4)).toMutableList()
        }.toMutableList()
        if (fresh.isNotEmpty()) {
            pools.add(minOf(1, pools.size), fresh.filter(::usable).toMutableList())
        }

        val personal = roundRobin(pools)
        personal.filter { !it.isShort }.forEach { personalPool += it.id }

        val fromAccount = accountJob.await().filterIsInstance<VideoItem>().filter(::usable)
        val merged = LinkedHashMap<String, VideoItem>()
        val pIt = personal.iterator()
        val aIt = fromAccount.iterator()
        while (pIt.hasNext() || aIt.hasNext()) {
            repeat(2) { if (pIt.hasNext()) pIt.next().let { merged.putIfAbsent(it.id, it) } }
            if (aIt.hasNext()) aIt.next().let { merged.putIfAbsent(it.id, it) }
        }
        val diversified = spreadByChannel(merged.values.toList())
        diversified.forEach { shown += it.id }
        diversified
    }

    private fun usable(v: VideoItem): Boolean = v.id !in watched && v.id !in shown && !v.isUpcoming

    private fun roundRobin(pools: List<MutableList<VideoItem>>): List<VideoItem> {
        val out = LinkedHashMap<String, VideoItem>()
        var progressed = true
        while (progressed) {
            progressed = false
            for (pool in pools) {
                if (pool.isNotEmpty()) {
                    val v = pool.removeAt(0)
                    out.putIfAbsent(v.id, v)
                    progressed = true
                }
            }
        }
        return out.values.toList()
    }

    companion object {
        /** Spreads videos so the same channel does not appear back-to-back whenever alternatives exist. */
        fun spreadByChannel(videos: List<VideoItem>, minGap: Int = 2): List<VideoItem> {
            if (videos.size <= 2) return videos
            val remaining = ArrayDeque(videos)
            val result = ArrayList<VideoItem>(videos.size)
            while (remaining.isNotEmpty()) {
                val recentChannels = result.takeLast(minGap)
                    .map { (it.channelId ?: it.channelName).lowercase() }
                    .filter { it.isNotEmpty() }
                    .toSet()
                val idx = remaining.indexOfFirst {
                    val key = (it.channelId ?: it.channelName).lowercase()
                    key.isEmpty() || key !in recentChannels
                }
                val chosen = if (idx >= 0) remaining.removeAt(idx) else remaining.removeFirst()
                result += chosen
            }
            return result
        }
    }
}
