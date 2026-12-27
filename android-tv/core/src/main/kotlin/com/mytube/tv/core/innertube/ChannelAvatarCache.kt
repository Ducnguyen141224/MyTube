package com.mytube.tv.core.innertube

import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.HomeFeed
import com.mytube.tv.core.model.Shelf
import com.mytube.tv.core.model.VideoItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.Locale

/**
 * Bounded LRU cache (500 entries, 10-minute miss TTL, max 4 concurrent lookups)
 * resolving missing YouTube channel avatars across TV/history/search feeds.
 *
 * Pure JVM (no `android.*`). Deduplicates concurrent in-flight requests for the same channel.
 */
class ChannelAvatarCache(
    private val lookupById: suspend (String) -> String?,
    private val lookupByName: suspend (String) -> Pair<String, String?>? = { null },
    private val maxEntries: Int = MAX_ENTRIES,
    private val missTtlMs: Long = MISS_TTL_MS,
    maxConcurrency: Int = 4,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class CacheEntry(
        val avatarUrl: String?,
        val channelId: String? = null,
        val cachedAtMs: Long,
    )

    private val lock = Any()
    private val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val inFlightLock = Mutex()
    private val inFlight = HashMap<String, CompletableDeferred<CacheEntry>>()

    private val entries = object : LinkedHashMap<String, CacheEntry>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > maxEntries
    }

    private val _updates = MutableStateFlow(0L)
    /** Monotonic counter bumped whenever new avatar URLs are resolved into cache. */
    val updates: StateFlow<Long> = _updates.asStateFlow()

    private fun idKey(id: String): String = "id:$id"
    private fun nameKey(name: String): String = "name:${name.trim().lowercase(Locale.ROOT)}"

    private fun resolveChannelId(channelId: String?, channelUrl: String? = null): String? {
        if (!channelId.isNullOrBlank() && channelId.startsWith("UC")) return channelId
        if (!channelUrl.isNullOrBlank()) return InnerTube.extractChannelId(channelUrl)
        return null
    }

    fun seed(channels: List<ChannelItem>) {
        val now = nowMs()
        var changed = false
        synchronized(lock) {
            for (ch in channels) {
                val avatar = ch.avatar?.takeIf { it.isNotBlank() } ?: continue
                if (ch.id.isNotBlank()) {
                    val prev = entries[idKey(ch.id)]
                    if (prev?.avatarUrl != avatar) {
                        entries[idKey(ch.id)] = CacheEntry(avatar, ch.id, now)
                        changed = true
                    }
                }
                if (ch.name.isNotBlank()) {
                    entries[nameKey(ch.name)] = CacheEntry(avatar, ch.id.ifBlank { null }, now)
                }
            }
        }
        if (changed) _updates.value += 1L
    }

    fun seedVideos(videos: List<VideoItem>) {
        val now = nowMs()
        var changed = false
        synchronized(lock) {
            for (v in videos) {
                val avatar = v.channelAvatar?.takeIf { it.isNotBlank() } ?: continue
                val id = resolveChannelId(v.channelId, v.channelUrl)
                if (id != null) {
                    val prev = entries[idKey(id)]
                    if (prev?.avatarUrl != avatar) {
                        entries[idKey(id)] = CacheEntry(avatar, id, now)
                        changed = true
                    }
                }
                if (v.channelName.isNotBlank()) {
                    entries[nameKey(v.channelName)] = CacheEntry(avatar, id, now)
                }
            }
        }
        if (changed) _updates.value += 1L
    }

    /** Synchronous cache hit lookup (never performs I/O). */
    fun get(channelId: String?, channelName: String? = null, channelUrl: String? = null): String? {
        val id = resolveChannelId(channelId, channelUrl)
        val now = nowMs()
        synchronized(lock) {
            if (id != null) {
                entries[idKey(id)]?.let { entry ->
                    if (!entry.avatarUrl.isNullOrBlank()) return entry.avatarUrl
                    if (now - entry.cachedAtMs < missTtlMs) return null
                }
            }
            if (!channelName.isNullOrBlank()) {
                entries[nameKey(channelName)]?.let { entry ->
                    if (!entry.avatarUrl.isNullOrBlank()) return entry.avatarUrl
                }
            }
        }
        return null
    }

    /** Looks up a channel avatar by ID (preferred) or name, using bounded concurrency and 10m miss caching. */
    suspend fun lookup(channelId: String?, channelName: String? = null, channelUrl: String? = null): String? =
        lookupEntry(channelId, channelName, channelUrl)?.avatarUrl

    private suspend fun lookupEntry(channelId: String?, channelName: String?, channelUrl: String?): CacheEntry? {
        val id = resolveChannelId(channelId, channelUrl)
        val trimmedName = channelName?.trim()?.takeIf { it.isNotEmpty() }
        val key = when {
            id != null -> idKey(id)
            trimmedName != null -> nameKey(trimmedName)
            else -> return null
        }

        val now = nowMs()
        synchronized(lock) {
            entries[key]?.let { existing ->
                if (!existing.avatarUrl.isNullOrBlank()) return existing
                if (now - existing.cachedAtMs < missTtlMs) return null
            }
        }

        val (deferred, isOwner) = inFlightLock.withLock {
            val existing = inFlight[key]
            if (existing != null) {
                existing to false
            } else {
                CompletableDeferred<CacheEntry>().also { inFlight[key] = it } to true
            }
        }
        if (!isOwner) return deferred.await().takeIf { !it.avatarUrl.isNullOrBlank() }

        val entry = try {
            semaphore.withPermit {
                if (id != null) {
                    val avatar = runCatching { lookupById(id) }.getOrNull()?.takeIf { it.isNotBlank() }
                    CacheEntry(avatarUrl = avatar, channelId = id, cachedAtMs = nowMs())
                } else {
                    val hit = runCatching { lookupByName(trimmedName!!) }.getOrNull()
                    CacheEntry(
                        avatarUrl = hit?.second?.takeIf { it.isNotBlank() },
                        channelId = hit?.first?.takeIf { it.isNotBlank() },
                        cachedAtMs = nowMs(),
                    )
                }
            }
        } finally {
            inFlightLock.withLock { inFlight.remove(key) }
        }

        synchronized(lock) {
            entries[key] = entry
            if (id != null && !trimmedName.isNullOrBlank() && !entry.avatarUrl.isNullOrBlank()) {
                entries[nameKey(trimmedName)] = entry
            } else if (!entry.channelId.isNullOrBlank() && !entry.avatarUrl.isNullOrBlank()) {
                entries[idKey(entry.channelId)] = entry
            }
        }
        deferred.complete(entry)
        if (!entry.avatarUrl.isNullOrBlank()) {
            _updates.value += 1L
        }
        return entry.takeIf { !it.avatarUrl.isNullOrBlank() }
    }

    /**
     * Fills missing `channelAvatar` (and missing `channelId` when resolved by name) across [videos].
     * First applies instant cache hits, then resolves up to [maxLookups] unique missing channels in parallel.
     */
    suspend fun fillAvatars(videos: List<VideoItem>, maxLookups: Int = 16): List<VideoItem> {
        if (videos.isEmpty()) return videos
        seedVideos(videos)

        val missingKeys = LinkedHashMap<String, Triple<String?, String?, String?>>()
        val now = nowMs()
        for (v in videos) {
            if (!v.channelAvatar.isNullOrBlank()) continue
            val id = resolveChannelId(v.channelId, v.channelUrl)
            val key = when {
                id != null -> idKey(id)
                v.channelName.isNotBlank() -> nameKey(v.channelName)
                else -> continue
            }
            if (key in missingKeys) continue
            val cachedFresh = synchronized(lock) {
                entries[key]?.let { !it.avatarUrl.isNullOrBlank() || now - it.cachedAtMs < missTtlMs } == true
            }
            if (!cachedFresh) {
                missingKeys[key] = Triple(id, v.channelName.takeIf { it.isNotBlank() }, v.channelUrl.takeIf { it.isNotBlank() })
            }
        }

        if (missingKeys.isNotEmpty() && maxLookups > 0) {
            coroutineScope {
                missingKeys.values.take(maxLookups).map { (id, name, url) ->
                    async { lookupEntry(id, name, url) }
                }.awaitAll()
            }
        }

        return videos.map { v ->
            if (!v.channelAvatar.isNullOrBlank()) return@map v
            val id = resolveChannelId(v.channelId, v.channelUrl)
            val hit = synchronized(lock) {
                (id?.let { entries[idKey(it)] })
                    ?: v.channelName.takeIf { it.isNotBlank() }?.let { entries[nameKey(it)] }
            }
            if (hit != null && !hit.avatarUrl.isNullOrBlank()) {
                v.copy(
                    channelAvatar = hit.avatarUrl,
                    channelId = v.channelId ?: hit.channelId,
                )
            } else {
                v
            }
        }
    }

    suspend fun fillFeed(feed: HomeFeed, maxLookups: Int = 16): HomeFeed {
        val allVideos = ArrayList<VideoItem>()
        allVideos += feed.items.filterIsInstance<VideoItem>()
        feed.shelves.forEach { s -> allVideos += s.items.filterIsInstance<VideoItem>() }
        if (allVideos.isEmpty()) return feed
        val filled = fillAvatars(allVideos.distinctBy { it.id }, maxLookups).associateBy { it.id }
        fun mapItem(item: ContentItem): ContentItem =
            if (item is VideoItem) filled[item.id] ?: item else item
        return feed.copy(
            items = feed.items.map(::mapItem),
            shelves = feed.shelves.map { s -> Shelf(s.title, s.items.map(::mapItem), s.isShorts) },
        )
    }

    /** Non-blocking background warmer for Compose screens; observers react via [updates]. */
    fun prefetch(scope: CoroutineScope, videos: List<VideoItem>, maxLookups: Int = 20) {
        if (videos.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            fillAvatars(videos, maxLookups)
        }
    }

    companion object {
        const val MAX_ENTRIES = 500
        const val MISS_TTL_MS = 10L * 60_000L
    }
}
