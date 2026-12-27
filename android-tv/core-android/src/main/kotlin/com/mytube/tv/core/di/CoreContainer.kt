package com.mytube.tv.core.di

import android.content.Context
import com.mytube.tv.core.account.AccountLibrarySink
import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.account.AccountSync
import com.mytube.tv.core.account.KeystoreSecureStore
import com.mytube.tv.core.account.OAuthCredentials
import com.mytube.tv.core.account.WatchReporter
import com.mytube.tv.core.backup.FullBackup
import com.mytube.tv.core.backup.RestoreResult
import com.mytube.tv.core.backup.SubscriptionFormats
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.FeedVideo
import com.mytube.tv.core.db.HistoryEntry
import com.mytube.tv.core.db.SearchQuery
import com.mytube.tv.core.db.Subscription
import com.mytube.tv.core.feed.ContentFilter
import com.mytube.tv.core.feed.ContentFilterConfig
import com.mytube.tv.core.feed.FeedRepository
import com.mytube.tv.core.feed.FeedStore
import com.mytube.tv.core.feed.PersonalFeed
import com.mytube.tv.core.feed.PersonalFeedSource
import com.mytube.tv.core.innertube.ChannelAvatarCache
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.NewPipeFallbackExtractor
import com.mytube.tv.core.innertube.StreamResolver
import com.mytube.tv.core.lan.LanCastServer
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.VideoDetails
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.net.NetworkConfig
import com.mytube.tv.core.player.EjsSolver
import com.mytube.tv.core.prefs.SettingKeys
import com.mytube.tv.core.prefs.SettingsRepository
import com.mytube.tv.core.proxy.LocalStreamProxy
import com.mytube.tv.core.services.ChannelRssClient
import com.mytube.tv.core.services.DeArrowClient
import com.mytube.tv.core.services.ReturnYouTubeDislikeClient
import com.mytube.tv.core.services.SponsorBlockClient
import com.mytube.tv.core.update.AppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File

/**
 * Hand-wired dependency container exposing every core service to `:app-tv` (zero Hilt/Koin bloat).
 *
 * Create once in `Application.onCreate()` and call [close] when tearing down in tests/shutdown.
 */
class CoreContainer(
    context: Context,
    appVersionName: String = "1.0.1",
    applicationId: String = context.packageName,
    isDebug: Boolean = false,
) : Closeable {
    val appContext: Context = context.applicationContext
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val isLowRamDevice: Boolean = SettingsRepository.detectLowRamDevice(appContext)
    val db: AppDatabase = AppDatabase.build(appContext)
    val settings: SettingsRepository = SettingsRepository(appContext, scope, isLowRamDevice)
    val http: HttpClient = HttpClient(appContext.cacheDir)

    val innerTube: InnerTube = InnerTube(
        http = http,
        language = settings.current.language,
        region = settings.current.region,
    )

    val avatarCache: ChannelAvatarCache = ChannelAvatarCache(
        lookupById = { id -> innerTube.channelAvatar(id) },
        lookupByName = { name -> innerTube.channelByName(name) },
    ).also { innerTube.avatarCache = it }

    val secureStore: KeystoreSecureStore = KeystoreSecureStore(appContext)
    val account: AccountRepository = AccountRepository(
        store = secureStore,
        innerTube = innerTube,
        http = http,
        credentialsProvider = {
            val s = settings.current
            if (s.oauthClientId.isNotBlank() && s.oauthClientSecret.isNotBlank()) {
                OAuthCredentials(s.oauthClientId.trim(), s.oauthClientSecret.trim())
            } else {
                OAuthCredentials()
            }
        },
    ).also { it.avatarCache = avatarCache }

    val ejsSolver: EjsSolver = EjsSolver(
        http = http,
        updateDir = File(appContext.filesDir, "ejs"),
    )

    val proxy: LocalStreamProxy = LocalStreamProxy(
        httpClient = http,
        preferCodec = { settings.current.preferredCodec.id },
        preferHdr = { settings.current.preferHdr },
    )

    val newPipeFallback: NewPipeFallbackExtractor = NewPipeFallbackExtractor(
        http = http,
        languageProvider = { settings.current.language },
        regionProvider = { settings.current.region },
    )

    val streamResolver: StreamResolver = StreamResolver(
        innerTube = innerTube,
        ejsSolver = ejsSolver,
        http = http,
        proxy = proxy,
        fallbackExtractor = newPipeFallback,
        accessTokenProvider = { account.accessTokenOrNull() },
        backendProvider = { settings.current.streamBackend },
        codecPrefProvider = { settings.current.preferredCodec },
        preferHdrProvider = { settings.current.preferHdr },
        incognitoProvider = { settings.current.incognito },
        enableNewPipeFallbackProvider = { settings.current.enableNewPipeFallback },
    )

    val sponsorBlock: SponsorBlockClient = SponsorBlockClient(http)
    val deArrow: DeArrowClient = DeArrowClient(http)
    val ryd: ReturnYouTubeDislikeClient = ReturnYouTubeDislikeClient(http)
    val rss: ChannelRssClient = ChannelRssClient(http)

    val watchReporter: WatchReporter = WatchReporter(
        account = account,
        innerTube = innerTube,
        http = http,
        isEnabled = { settings.current.saveWatchHistory && !settings.current.incognito },
        scope = scope,
    )

    val accountSync: AccountSync = AccountSync(
        account = account,
        sink = object : AccountLibrarySink {
            override suspend fun upsertSubscription(channel: ChannelItem) {
                db.subscriptions().upsert(Subscription(channel.url, channel.id, channel.name, channel.avatar))
            }

            override suspend fun importHistory(videos: List<VideoItem>): Int {
                var added = 0
                for ((idx, v) in videos.withIndex()) {
                    if (db.history().get(v.id) != null) continue
                    db.history().upsert(
                        HistoryEntry(
                            videoId = v.id,
                            title = v.title,
                            channelName = v.channelName,
                            channelUrl = v.channelUrl,
                            thumbnail = v.thumbnail,
                            durationSec = v.durationSec,
                            watchedAt = v.uploadedAt ?: (System.currentTimeMillis() - idx * 1000L),
                            isShort = v.isShort,
                        ),
                    )
                    added++
                }
                return added
            }

            override suspend fun importSearches(queries: List<String>): Int {
                var count = 0
                queries.forEachIndexed { idx, q ->
                    val trimmed = q.trim()
                    if (trimmed.isNotEmpty()) {
                        db.misc().addSearch(SearchQuery(trimmed, System.currentTimeMillis() - idx * 100L))
                        count++
                    }
                }
                return count
            }

            override suspend fun importFeedVideos(videos: List<VideoItem>): Int {
                val now = System.currentTimeMillis()
                val feedVideos = videos.mapIndexedNotNull { idx, v ->
                    val chUrl = v.channelUrl.ifBlank {
                        v.channelId?.takeIf { it.startsWith("UC") }?.let { "https://www.youtube.com/channel/$it" }.orEmpty()
                    }
                    if (chUrl.isBlank()) return@mapIndexedNotNull null
                    FeedVideo(
                        videoId = v.id,
                        channelUrl = chUrl,
                        channelName = v.channelName,
                        title = v.title,
                        thumbnail = v.thumbnail,
                        durationSec = v.durationSec,
                        viewCount = v.viewCount,
                        uploadedAt = v.uploadedAt ?: (now - idx * 1000L),
                        isShort = v.isShort,
                    )
                }
                if (feedVideos.isNotEmpty()) {
                    db.feed().upsert(feedVideos)
                }
                avatarCache.seedVideos(videos)
                return feedVideos.size
            }
        },
    )

    val feedRepository: FeedRepository = FeedRepository(
        store = object : FeedStore {
            override suspend fun subscribedChannels(): List<ChannelItem> =
                db.subscriptions().list().map { ChannelItem(it.channelUrl, it.channelId, it.name, it.avatar) }

            override suspend fun upsertFeedVideos(channel: ChannelItem, videos: List<VideoItem>) {
                db.feed().upsert(
                    videos.map {
                        FeedVideo(
                            videoId = it.id,
                            channelUrl = channel.url,
                            channelName = channel.name,
                            title = it.title,
                            thumbnail = it.thumbnail,
                            durationSec = it.durationSec,
                            viewCount = it.viewCount,
                            uploadedAt = it.uploadedAt ?: 0L,
                            isShort = it.isShort,
                        )
                    },
                )
            }

            override suspend fun pruneOlderThan(cutoffMs: Long) = db.feed().pruneOlderThan(cutoffMs)
            override suspend fun pruneUnsubscribed() = db.feed().pruneUnsubscribed()
        },
        rssClient = rss,
        channelFallback = { sub ->
            innerTube.browseChannel(sub.id).items.filterIsInstance<VideoItem>()
        },
    )

    val personalFeed: PersonalFeed = PersonalFeed(
        source = object : PersonalFeedSource {
            override suspend fun recentWatchedIds(limit: Int): List<Pair<String, Boolean>> =
                db.history().recent(limit).map { it.videoId to it.isShort }

            override suspend fun recentSearches(limit: Int): List<String> =
                db.misc().recentSearches(limit).map { it.query }

            override suspend fun recentSubscriptionVideos(sinceMs: Long, limit: Int): List<VideoItem> {
                val avatars = db.subscriptions().list().associate { it.channelUrl to it.avatar }
                return db.feed().latest(limit)
                    .filter { it.uploadedAt >= sinceMs }
                    .map { it.toVideo(avatars[it.channelUrl]) }
            }
        },
        account = account,
        relatedProvider = { id -> innerTube.watchNext(id, account.tvAuth()).related },
        searchProvider = { q -> innerTube.search(q, auth = account.tvAuth()).items },
    )

    val lanCast: LanCastServer = LanCastServer()

    val appUpdater: AppUpdater = AppUpdater(
        context = appContext,
        scope = scope,
        settings = settings,
        http = http,
        appVersionName = appVersionName,
        applicationId = applicationId,
        isDebug = isDebug,
        repoProvider = { settings.current.updateRepo },
        includePrereleaseProvider = { settings.current.updateIncludePrerelease },
        lastCheckMsProvider = { settings.current.lastUpdateCheckMs },
        saveLastCheckMs = { ms -> scope.launch { settings.set(SettingKeys.lastUpdateCheckMs, ms) } },
    )

    init {
        scope.launch {
            runCatching {
                val subs = db.subscriptions().list().map {
                    ChannelItem(it.channelUrl, it.channelId, it.name, it.avatar)
                }
                avatarCache.seed(subs)
            }
        }
        scope.launch {
            settings.settings.collect { s ->
                http.updateConfig(
                    NetworkConfig(
                        ipv4Only = s.ipv4Only,
                        proxyType = s.proxyType,
                        proxyHost = s.proxyHost,
                        proxyPort = s.proxyPort,
                    ),
                )
                innerTube.language = s.language
                innerTube.region = s.region
            }
        }
    }

    /** Convenience loader combining stream waterfall + watch-next metadata (chapters/heatmap/related). */
    suspend fun loadVideoDetails(videoId: String, forceRefresh: Boolean = false): VideoDetails = coroutineScope {
        val auth = account.tvAuth()
        val streamsDeferred = async { streamResolver.resolve(videoId, forceRefresh) }
        val nextDeferred = async { runCatching { innerTube.watchNext(videoId, auth) }.getOrNull() }
        val streams = streamsDeferred.await()
        val next = nextDeferred.await()
        val channelId = streams.channelId.ifBlank { next?.channelId.orEmpty() }
        VideoDetails(
            id = videoId,
            title = streams.title.ifBlank { next?.title.orEmpty() },
            description = next?.description?.ifBlank { streams.description } ?: streams.description,
            channelName = streams.author.ifBlank { next?.channelName.orEmpty() },
            channelUrl = if (channelId.isNotBlank()) "https://www.youtube.com/channel/$channelId" else "",
            channelId = channelId,
            channelAvatar = next?.channelAvatar,
            channelSubscribers = next?.channelSubscribers ?: -1L,
            channelVerified = next?.channelVerified ?: false,
            viewCount = streams.viewCount ?: next?.viewCount ?: -1L,
            likeCount = next?.likeCount ?: -1L,
            uploadedText = next?.uploadedText,
            uploadedAt = null,
            durationSec = streams.lengthSecs,
            thumbnail = VideoItem.maxThumbnailFor(videoId),
            isLive = streams.isLive,
            isShort = false,
            hlsUrl = streams.hlsUrl,
            dashUrl = streams.dashUrl,
            hlsOnly = streams.hlsOnly,
            videoStreams = streams.video,
            audioStreams = streams.audio,
            muxedStreams = streams.muxed,
            chapters = next?.chapters.orEmpty(),
            heatmap = next?.heatmap.orEmpty(),
            captions = streams.captions,
            storyboards = listOfNotNull(streams.storyboard),
            related = next?.related.orEmpty(),
            endScreen = streams.endScreen,
            originalLanguage = streams.originalLanguage,
            defaultCaptionIndex = streams.defaultCaptionIndex,
            loudnessDb = streams.loudnessDb,
            streamSource = streams.source,
        )
    }

    /** Builds a [ContentFilter] snapshot using current settings, blocked channels, and history. */
    suspend fun currentContentFilter(): ContentFilter {
        val s = settings.current
        val blocked = db.misc().blocked().first().map { it.url }.toSet()
        val watched = if (s.hideWatched) db.history().recent(1000).map { it.videoId }.toSet() else emptySet()
        return ContentFilter(
            ContentFilterConfig(
                hideShorts = s.hideShorts,
                hideLive = s.hideLive,
                hideUpcoming = s.hideUpcoming,
                hideWatched = s.hideWatched,
                blockedKeywords = s.blockedKeywords,
                notInterested = s.notInterested,
                blockedChannels = blocked,
                watchedIds = watched,
            ),
        )
    }

    /** Fills missing channel avatars using the bounded LRU [avatarCache]. */
    suspend fun fillAvatars(videos: List<VideoItem>): List<VideoItem> =
        avatarCache.fillAvatars(videos)

    /** Unified A25 privacy gate: false when Incognito is on OR `saveWatchHistory` is disabled. */
    val canSaveWatchHistory: Boolean
        get() = settings.current.saveWatchHistory && !settings.current.incognito

    /** Writes a local history entry ONLY when [canSaveWatchHistory] is true. */
    suspend fun recordLocalHistory(entry: HistoryEntry): Boolean {
        if (!canSaveWatchHistory) return false
        db.history().upsert(entry)
        return true
    }

    /** Updates playback resume position ONLY when [canSaveWatchHistory] is true. */
    suspend fun updateLocalPosition(videoId: String, positionMs: Long): Boolean {
        if (!canSaveWatchHistory) return false
        db.history().setPosition(videoId, positionMs)
        return true
    }

    suspend fun exportFullBackup(): String = FullBackup.export(db, settings)
    suspend fun restoreFullBackup(json: String): RestoreResult = FullBackup.restore(json, db, settings)

    suspend fun importSubscriptions(text: String): Int {
        val fmt = SubscriptionFormats.detect(text) ?: return 0
        val parsed = SubscriptionFormats.parse(text, fmt)
        return db.subscriptions().insertAll(parsed).count { it != -1L }
    }

    override fun close() {
        watchReporter.close()
        lanCast.stop()
        proxy.close()
        scope.cancel()
        db.close()
    }
}
