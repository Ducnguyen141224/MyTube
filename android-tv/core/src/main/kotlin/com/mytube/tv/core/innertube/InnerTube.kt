package com.mytube.tv.core.innertube

import com.mytube.tv.core.innertube.JsonExt.get
import com.mytube.tv.core.model.ChannelDetails
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ChannelTab
import com.mytube.tv.core.model.Chapter
import com.mytube.tv.core.model.ChatRole
import com.mytube.tv.core.model.ChipItem
import com.mytube.tv.core.model.Comment
import com.mytube.tv.core.model.CommentEdit
import com.mytube.tv.core.model.CommentPage
import com.mytube.tv.core.model.CommentsEntry
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.EndScreenItem
import com.mytube.tv.core.model.EndScreenTarget
import com.mytube.tv.core.model.HeatmapPoint
import com.mytube.tv.core.model.HomeFeed
import com.mytube.tv.core.model.LiveChatBatch
import com.mytube.tv.core.model.LiveChatMessage
import com.mytube.tv.core.model.LiveChatTokens
import com.mytube.tv.core.model.PagedResult
import com.mytube.tv.core.model.PlaylistDetails
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.ResolvedLink
import com.mytube.tv.core.model.SearchFilters
import com.mytube.tv.core.model.Shelf
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

data class WatchNextData(
    val title: String? = null,
    val description: String = "",
    val channelName: String = "",
    val channelId: String = "",
    val channelAvatar: String? = null,
    val channelSubscribers: Long = -1L,
    val channelVerified: Boolean = false,
    val viewCount: Long = -1L,
    val likeCount: Long = -1L,
    val uploadedText: String? = null,
    val related: List<ContentItem> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val heatmap: List<HeatmapPoint> = emptyList(),
    val commentsEntry: CommentsEntry = CommentsEntry(null),
    val liveChatTokens: LiveChatTokens? = null,
)

class InnerTubeApiException(val status: Int, message: String) : IOException(message)

/**
 * Complete InnerTube API client covering browse (Home/Explore/Music/Subscriptions/Library/History/
 * Channel/Playlist), search + filters + suggestions, watch-next (related, chapters, Most Replayed
 * heatmap), comments (Top/Timed/Newest + replies), read-only live chat, Shorts reel, and end screens.
 */
class InnerTube(
    val http: HttpClient,
    @Volatile var language: String = "en",
    @Volatile var region: String = "US",
) {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile var avatarCache: ChannelAvatarCache? = null
    private val visitorMutex = Mutex()
    private var cachedVisitor: Pair<String, Long>? = null

    suspend fun call(
        endpoint: String,
        profile: ClientProfile = ClientProfile.WEB,
        auth: InnerTubeAuth? = null,
        visitorData: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    profile.writeToClientObject(this, language, region, visitorData)
                }
            }
            body()
        }
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", profile.userAgent)
            put("X-YouTube-Client-Name", profile.clientId)
            put("X-YouTube-Client-Version", profile.clientVersion)
            put("Origin", ORIGIN)
            if (!visitorData.isNullOrBlank()) put("X-Goog-Visitor-Id", visitorData)
            when (auth) {
                is InnerTubeAuth.Bearer -> put("Authorization", "Bearer ${auth.token}")
                is InnerTubeAuth.Cookies -> {
                    put("Cookie", auth.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    sapisidHash(auth.cookies)?.let { put("Authorization", it) }
                    put("X-Origin", ORIGIN)
                    put("Referer", "$ORIGIN/")
                    put("X-Goog-AuthUser", "0")
                    put("X-Youtube-Bootstrap-Logged-In", "true")
                    auth.pageId?.takeIf { it.isNotEmpty() && it.length <= 32 && it.all(Char::isDigit) }
                        ?.let { put("X-Goog-PageId", it) }
                }
                null -> Unit
            }
            putAll(extraHeaders)
        }
        val (status, text) = http.postJson("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false", payload.toString(), headers)
        if (status !in 200..299) {
            val msg = runCatching { JsonExt.s(json.parseToJsonElement(text), "/error/message") }.getOrNull()
            throw InnerTubeApiException(status, msg ?: "YouTube returned HTTP $status")
        }
        json.parseToJsonElement(text) as? JsonObject ?: throw IOException("Unexpected YouTube response")
    }

    /** Session-cached anonymous visitor id (6h TTL). Reduces bot checks significantly. */
    suspend fun visitorData(forceRefresh: Boolean = false): String? = visitorMutex.withLock {
        val now = System.currentTimeMillis()
        cachedVisitor?.let { (v, at) ->
            if (!forceRefresh && now - at < VISITOR_TTL_MS) return@withLock v
        }
        val vd = runCatching {
            val r = call("visitor_id", ClientProfile.WEB) {}
            JsonExt.s(r, "/responseContext/visitorData")
        }.getOrNull()
        if (!vd.isNullOrBlank()) {
            cachedVisitor = vd to now
        }
        vd
    }

    // ───────────────────────── Browse ─────────────────────────

    suspend fun browseHome(
        continuation: String? = null,
        chipToken: String? = null,
        auth: InnerTubeAuth? = null,
    ): HomeFeed {
        val profile = if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB
        val token = chipToken ?: continuation
        // Anonymous multi-shelf continuation: "explore:<offset>"
        if (token != null && token.startsWith(EXPLORE_CONT_PREFIX)) {
            val offset = token.removePrefix(EXPLORE_CONT_PREFIX).toIntOrNull()?.coerceAtLeast(0) ?: 0
            return browseExploreBatch(offset = offset, batchSize = 3, includeShorts = false, auth = auth)
        }
        // Topic-channel chip routing when anonymous Home falls back to Explore categories.
        if (token != null && token.startsWith("UC") && token.length == 24) {
            val feed = browseId(token, auth).let { raw ->
                val enriched = if (raw.shelves.isEmpty() && raw.items.isNotEmpty()) {
                    raw.copy(shelves = listOf(Shelf(exploreLabel(token, language), raw.items)))
                } else raw
                enriched.copy(chips = exploreChips(selectedId = token))
            }
            return avatarCache?.fillFeed(feed, maxLookups = 12) ?: feed
        }
        if (chipToken == EXPLORE_ALL_TOKEN) {
            return browseExplore(auth)
        }
        val r = call("browse", profile, auth) {
            if (token != null) put("continuation", token) else put("browseId", "FEwhat_to_watch")
        }
        val contentRoot = r["contents"] ?: r["onResponseReceivedActions"] ?: r["continuationContents"]
        val (_, shelves) = ItemParser.shelves(contentRoot ?: r)
        val page = ItemParser.collect(contentRoot ?: r)
        val chips = ItemParser.chips(r)
        if (token == null && page.items.isEmpty() && shelves.isEmpty()) {
            return browseExplore(auth)
        }
        val feed = HomeFeed(
            shelves = shelves,
            items = page.items,
            chips = chips,
            continuation = page.continuation,
        )
        return avatarCache?.fillFeed(feed, maxLookups = 12) ?: feed
    }

    /**
     * YouTube removed `FEexplore` and `FEtrending` in 2025 (now HTTP 400).
     * Fetches rich multi-category shelves in parallel from official topic channel IDs
     * (Music, Gaming, News, Sports, Live + Shorts) with localized Vietnamese/English labels
     * and `explore:<offset>` continuation chaining for scrolling down.
     */
    suspend fun browseExplore(auth: InnerTubeAuth? = null, channelId: String? = null): HomeFeed {
        if (!channelId.isNullOrBlank()) {
            val single = browseId(channelId, auth).let { raw ->
                val shelves = if (raw.shelves.isEmpty() && raw.items.isNotEmpty()) {
                    listOf(Shelf(exploreLabel(channelId, language), raw.items))
                } else raw.shelves
                raw.copy(shelves = shelves, chips = exploreChips(selectedId = channelId))
            }
            return avatarCache?.fillFeed(single, maxLookups = 12) ?: single
        }
        return browseExploreBatch(offset = 0, batchSize = 5, includeShorts = true, auth = auth)
    }

    private suspend fun browseExploreBatch(
        offset: Int,
        batchSize: Int,
        includeShorts: Boolean,
        auth: InnerTubeAuth?,
    ): HomeFeed = coroutineScope {
        val slice = EXPLORE_CHANNELS.drop(offset).take(batchSize)
        val chips = exploreChips(selectedId = EXPLORE_ALL_TOKEN)
        if (slice.isEmpty()) {
            return@coroutineScope HomeFeed(shelves = emptyList(), items = emptyList(), chips = chips, continuation = null)
        }
        val shortsJob: kotlinx.coroutines.Deferred<List<VideoItem>>? = if (includeShorts) {
            async { runCatching { shortsFeed(auth = auth).items.take(12) }.getOrDefault(emptyList()) }
        } else null
        val shelfJobs = slice.map { (_, chId) ->
            async {
                val label = exploreLabel(chId, language)
                runCatching { browseId(chId, auth) }.getOrNull()?.let { feed ->
                    val items = feed.items.ifEmpty { feed.shelves.flatMap { it.items } }.distinctBy { it.key }.take(16)
                    if (items.isNotEmpty()) Shelf(title = label, items = items) else null
                }
            }
        }
        val shelves = ArrayList<Shelf>()
        val loaded = shelfJobs.awaitAll().filterNotNull()
        loaded.forEachIndexed { idx, shelf ->
            shelves += shelf
            if (idx == 0 && shortsJob != null) {
                val shorts = shortsJob.await()
                if (shorts.isNotEmpty()) {
                    shelves += Shelf(title = "Shorts", items = shorts, isShorts = true)
                }
            }
        }
        if (loaded.isEmpty() && shortsJob != null) {
            val shorts = shortsJob.await()
            if (shorts.isNotEmpty()) shelves += Shelf(title = "Shorts", items = shorts, isShorts = true)
        }
        val nextOffset = offset + slice.size
        val nextCont = if (nextOffset < EXPLORE_CHANNELS.size) "$EXPLORE_CONT_PREFIX$nextOffset" else null
        val flatItems = shelves.flatMap { it.items }.distinctBy { it.key }
        val result = HomeFeed(shelves = shelves, items = flatItems, chips = chips, continuation = nextCont)
        avatarCache?.fillFeed(result, maxLookups = 12) ?: result
    }

    suspend fun browseMusic(auth: InnerTubeAuth? = null): HomeFeed {
        val feed = browseId(MUSIC_CHANNEL_ID, auth).copy(chips = exploreChips(selectedId = MUSIC_CHANNEL_ID))
        return avatarCache?.fillFeed(feed, maxLookups = 12) ?: feed
    }

    private fun exploreChips(selectedId: String): List<ChipItem> {
        val allLabel = if (language.equals("vi", ignoreCase = true)) "Tất cả" else "All"
        return buildList {
            add(ChipItem(label = allLabel, token = EXPLORE_ALL_TOKEN, selected = selectedId == EXPLORE_ALL_TOKEN))
            for ((_, id) in EXPLORE_CHANNELS) {
                add(ChipItem(label = exploreLabel(id, language), token = id, selected = id == selectedId))
            }
        }
    }

    suspend fun browseSubscriptions(auth: InnerTubeAuth? = null): PagedResult<ContentItem> =
        ItemParser.collect(call("browse", if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB, auth) {
            put("browseId", "FEsubscriptions")
        }["contents"])

    /** Dedicated TV/Web subscriptions video feed with continuation pagination and filled channel avatars. */
    suspend fun browseSubscriptionsFeed(
        auth: InnerTubeAuth,
        continuation: String? = null,
    ): PagedResult<VideoItem> {
        val profile = if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB
        val r = call("browse", profile, auth) {
            if (!continuation.isNullOrBlank()) put("continuation", continuation) else put("browseId", "FEsubscriptions")
        }
        val root = r["contents"] ?: r["onResponseReceivedActions"] ?: r["continuationContents"] ?: r
        val page = ItemParser.collect(root)
        val videos = page.items.filterIsInstance<VideoItem>().distinctBy { it.id }
        val filled = avatarCache?.fillAvatars(videos, maxLookups = 16) ?: videos
        return PagedResult(filled, page.continuation?.takeIf { it != continuation })
    }

    /** Signed-in YouTube account playlists (`FEplaylist_aggregation`, falling back to `FElibrary`). */
    suspend fun browseAccountPlaylists(auth: InnerTubeAuth): List<PlaylistItem> {
        val profile = if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB
        val out = LinkedHashMap<String, PlaylistItem>()
        suspend fun fetchAndParse(browseId: String) {
            val r = call("browse", profile, auth) { put("browseId", browseId) }
            for (t in JsonExt.findAll(r, "tileRenderer")) {
                if (JsonExt.str(t["contentType"]) != "TILE_CONTENT_TYPE_PLAYLIST") continue
                val id = JsonExt.str(t["contentId"]) ?: continue
                if (id in out) continue
                val md = JsonExt.at(t, "/metadata/tileMetadataRenderer")
                val title = md?.let { JsonExt.optText(it["title"]) }.orEmpty()
                val parts = JsonExt.findAll(md, "lineItemRenderer")
                    .mapNotNull { JsonExt.optText(it["text"])?.trim() }
                    .filter { it.isNotEmpty() && it != "•" }
                val count = parts.firstNotNullOfOrNull { LocaleParser.parseCount(it) } ?: -1L
                val thumb = JsonExt.bestThumb(JsonExt.at(t, "/header/tileHeaderRenderer/thumbnail"))
                out[id] = PlaylistItem(
                    url = "$ORIGIN/playlist?list=$id",
                    id = id,
                    name = AdFilter.oneLine(title),
                    thumbnail = thumb,
                    uploader = parts.firstOrNull { LocaleParser.parseCount(it) == null }.orEmpty(),
                    count = count,
                    isMix = id.startsWith("RD"),
                )
            }
            for (item in ItemParser.collect(r["contents"] ?: r).items) {
                if (item is PlaylistItem) out.putIfAbsent(item.id, item)
            }
        }
        runCatching { fetchAndParse("FEplaylist_aggregation") }
        if (out.isEmpty()) {
            runCatching { fetchAndParse("FElibrary") }
        }
        return out.values.toList()
    }

    suspend fun browseLibrary(auth: InnerTubeAuth? = null): HomeFeed = browseId("FElibrary", auth)

    /** Paginated account watch history (`FEhistory`) preserving resume percentages and filling avatars. */
    suspend fun browseHistoryPage(
        auth: InnerTubeAuth,
        continuation: String? = null,
        limit: Int = 50,
    ): PagedResult<VideoItem> {
        val profile = if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB
        val r = call("browse", profile, auth) {
            if (!continuation.isNullOrBlank()) put("continuation", continuation) else put("browseId", "FEhistory")
        }
        if (continuation == null && profile == ClientProfile.WEB &&
            JsonExt.bool(JsonExt.at(r, "/responseContext/mainAppWebResponseContext/loggedOut")) == true
        ) {
            throw IOException("Session expired. Please sign in again.")
        }
        val page = ItemParser.collect(r)
        val videos = page.items.filterIsInstance<VideoItem>()
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .take(limit)
        val filled = avatarCache?.fillAvatars(videos, maxLookups = 16) ?: videos
        return PagedResult(filled, page.continuation?.takeIf { it != continuation })
    }

    suspend fun browseHistory(auth: InnerTubeAuth, limit: Int = 200): List<VideoItem> {
        val out = LinkedHashMap<String, VideoItem>()
        var cont: String? = null
        repeat(6) {
            val remaining = (limit - out.size).coerceAtLeast(1)
            val page = browseHistoryPage(auth, continuation = cont, limit = remaining)
            for (v in page.items) out.putIfAbsent(v.id, v)
            cont = page.continuation?.takeIf { it != cont }
            if (cont == null || out.size >= limit) return out.values.take(limit)
        }
        return out.values.take(limit)
    }

    /** Lightweight channel avatar fetch used by [ChannelAvatarCache]. */
    suspend fun channelAvatar(channelId: String): String? {
        if (!channelId.startsWith("UC")) return null
        val r = call("browse", ClientProfile.WEB) { put("browseId", channelId) }
        return JsonExt.smallThumb(JsonExt.at(r, "/metadata/channelMetadataRenderer/avatar"))
            ?: JsonExt.smallThumb(
                JsonExt.at(r, "/header/pageHeaderRenderer/content/pageHeaderViewModel/image/decoratedAvatarViewModel/avatar/avatarViewModel/image"),
            )
            ?: JsonExt.findAll(r["header"], "avatarViewModel").firstNotNullOfOrNull { JsonExt.smallThumb(it["image"]) }
    }

    /** Finds a channel by exact display name: `(channelId, avatarUrl)`. */
    suspend fun channelByName(name: String): Pair<String, String?>? {
        val want = name.trim().lowercase()
        if (want.isEmpty()) return null
        val page = search(name, SearchFilters(type = 2))
        return page.items.filterIsInstance<ChannelItem>()
            .firstOrNull { it.name.trim().lowercase() == want }
            ?.let { it.id to it.avatar }
    }

    private suspend fun browseId(id: String, auth: InnerTubeAuth?): HomeFeed {
        val r = call("browse", ClientProfile.WEB, auth) { put("browseId", id) }
        val (_, shelves) = ItemParser.shelves(r)
        val page = ItemParser.collect(r["contents"])
        return HomeFeed(shelves = shelves, items = page.items, chips = ItemParser.chips(r), continuation = page.continuation)
    }

    suspend fun browseChannel(channelIdOrUrl: String, tabParams: String? = null, continuation: String? = null): ChannelDetails {
        val id = extractChannelId(channelIdOrUrl)
            ?: resolveBrowseId(channelIdOrUrl)
            ?: throw IOException("Could not resolve channel: $channelIdOrUrl")
        val r = call("browse", ClientProfile.WEB) {
            if (continuation != null) {
                put("continuation", continuation)
            } else {
                put("browseId", id)
                if (!tabParams.isNullOrBlank()) put("params", tabParams)
            }
        }
        val meta = r["metadata"]?.get("channelMetadataRenderer")
        val header = r["header"]
        val avatar = JsonExt.findAll(header, "avatarViewModel").firstOrNull()?.let { JsonExt.bestThumb(it["image"]) }
            ?: JsonExt.bestThumb(meta?.get("avatar"))
        val banner = JsonExt.findAll(header, "imageBannerViewModel").firstOrNull()?.let { JsonExt.bestThumb(it["image"]) }
            ?: JsonExt.bestThumb(JsonExt.find(header, "banner"))
        val name = JsonExt.str(meta?.get("title")) ?: JsonExt.optText(JsonExt.find(header, "title")).orEmpty()
        val handle = JsonExt.str(JsonExt.find(header, "channelHandle"))
            ?: JsonExt.s(header, "/pageHeaderRenderer/content/pageHeaderViewModel/metadata/contentMetadataViewModel/metadataRows/0/metadataParts/0/text/content")
        val subsText = JsonExt.findAll(header, "contentMetadataViewModel")
            .flatMap { JsonExt.arr(it["metadataRows"]) }
            .flatMap { JsonExt.arr(it["metadataParts"]) }
            .mapNotNull { JsonExt.s(it, "/text/content") }
            .firstOrNull { it.contains("subscriber", true) || it.contains("đăng ký", true) }
        val tabs = JsonExt.arr(JsonExt.at(r, "/contents/twoColumnBrowseResultsRenderer/tabs")).mapNotNull { el ->
            val t = el["tabRenderer"] ?: return@mapNotNull null
            val title = JsonExt.optText(t["title"]) ?: return@mapNotNull null
            val params = JsonExt.s(t, "/endpoint/browseEndpoint/params")
            ChannelTab(title = title, params = params, selected = JsonExt.bool(t["selected"]) == true)
        }
        val selectedContent = JsonExt.arr(JsonExt.at(r, "/contents/twoColumnBrowseResultsRenderer/tabs"))
            .mapNotNull { it["tabRenderer"] }
            .firstOrNull { JsonExt.bool(it["selected"]) == true }
            ?.get("content")
            ?: r["onResponseReceivedActions"]
        val (featured, shelves) = ItemParser.shelves(selectedContent)
        val collected = ItemParser.collect(selectedContent)
        return ChannelDetails(
            url = ItemParser.channelUrl(id),
            id = id,
            name = AdFilter.oneLine(name),
            avatar = avatar,
            banner = banner,
            subscribers = LocaleParser.parseCount(subsText) ?: -1L,
            description = JsonExt.str(meta?.get("description")).orEmpty(),
            verified = header?.toString()?.contains("VERIFIED") == true,
            handle = handle,
            tabs = tabs,
            featured = featured,
            shelves = shelves,
            items = collected.items,
            continuation = collected.continuation,
        )
    }

    suspend fun browsePlaylist(playlistIdOrUrl: String, continuation: String? = null): PlaylistDetails {
        val listId = extractPlaylistId(playlistIdOrUrl) ?: playlistIdOrUrl.removePrefix("VL")
        val r = call("browse", ClientProfile.WEB) {
            if (continuation != null) put("continuation", continuation) else put("browseId", "VL$listId")
        }
        val meta = r["metadata"]?.get("playlistMetadataRenderer")
        val header = JsonExt.find(r, "playlistHeaderRenderer") ?: JsonExt.find(r, "pageHeaderViewModel")
        val title = JsonExt.str(meta?.get("title")) ?: JsonExt.optText(header?.get("title")).orEmpty()
        val description = JsonExt.str(meta?.get("description")).orEmpty()
        val uploader = JsonExt.optText(header?.get("ownerText")).orEmpty()
        val uploaderId = JsonExt.s(header, "/ownerEndpoint/browseEndpoint/browseId")
        val countText = JsonExt.optText(header?.get("numVideosText"))
        val page = ItemParser.collect(r["contents"] ?: r["onResponseReceivedActions"])
        val videos = page.items.filterIsInstance<VideoItem>()
        return PlaylistDetails(
            url = "https://www.youtube.com/playlist?list=$listId",
            id = listId,
            name = AdFilter.oneLine(title),
            uploader = AdFilter.oneLine(uploader),
            uploaderUrl = uploaderId?.let(ItemParser::channelUrl),
            uploaderAvatar = null,
            thumbnail = videos.firstOrNull()?.thumbnail,
            count = LocaleParser.parseCount(countText) ?: videos.size.toLong(),
            description = description,
            items = videos,
            continuation = page.continuation,
        )
    }

    // ───────────────────────── Search ─────────────────────────

    private suspend fun requestSearch(auth: InnerTubeAuth?, body: JsonObjectBuilder.() -> Unit): JsonObject {
        val profile = if (auth is InnerTubeAuth.Bearer) ClientProfile.TVHTML5_V7 else ClientProfile.WEB
        return try {
            call("search", profile, auth, body = body)
        } catch (e: IOException) {
            // Retry only transient errors on this read-only endpoint, never an auth error or rate limit.
            if (e !is java.net.SocketException &&
                (e !is InnerTubeApiException || e.status !in setOf(500, 502, 503, 504))) throw e
            delay(350)
            call("search", profile, auth, body = body)
        }
    }

    suspend fun search(query: String, filters: SearchFilters = SearchFilters(), auth: InnerTubeAuth? = null): PagedResult<ContentItem> {
        val r = requestSearch(auth) {
            put("query", query)
            filters.encode()?.let { put("params", it) }
        }
        return withContext(Dispatchers.Default) { ItemParser.collect(r["contents"] ?: r) }
    }

    suspend fun searchMore(continuation: String, auth: InnerTubeAuth? = null): PagedResult<ContentItem> {
        val r = requestSearch(auth) { put("continuation", continuation) }
        return withContext(Dispatchers.Default) {
            ItemParser.collect(r["onResponseReceivedCommands"] ?: r["onResponseReceivedActions"]
                ?: r["continuationContents"] ?: r)
        }
    }

    suspend fun searchSuggestions(query: String, auth: InnerTubeAuth? = null): List<String> = withContext(Dispatchers.IO) {
        val hl = HttpClient.urlencode(language)
        val gl = HttpClient.urlencode(region)
        val q = HttpClient.urlencode(query)
        val client = if (auth is InnerTubeAuth.Bearer) "youtube-lr" else "youtube"
        val url = "https://suggestqueries-clients6.youtube.com/complete/search?client=$client&ds=yt&xhr=t&q=$q&hl=$hl&gl=$gl"
        val headers = LinkedHashMap<String, String>()
        when (auth) {
            is InnerTubeAuth.Bearer -> {
                headers["Authorization"] = "Bearer ${auth.token}"
                headers["User-Agent"] = ClientProfile.TVHTML5_V7.userAgent
            }
            is InnerTubeAuth.Cookies -> {
                headers["Cookie"] = auth.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                headers["User-Agent"] = HttpClient.BROWSER_UA
            }
            null -> headers["User-Agent"] = HttpClient.BROWSER_UA
        }
        val (status, text) = http.getTextOrNull(url, headers)
        if (status !in 200..299) return@withContext emptyList()
        parseSuggestions(text)
    }

    // ───────────────────────── Watch Next, Chapters & Heatmap ─────────────────────────

    suspend fun watchNext(videoId: String, auth: InnerTubeAuth? = null): WatchNextData {
        val r = call("next", ClientProfile.WEB, auth) { put("videoId", videoId) }
        return parseWatchNext(r)
    }

    internal fun parseWatchNext(r: JsonObject): WatchNextData {
        val primary = JsonExt.at(r, "/contents/twoColumnWatchNextResults/results/results/contents")
        val primaryInfo = JsonExt.arr(primary).firstNotNullOfOrNull { it["videoPrimaryInfoRenderer"] }
        val secondaryInfo = JsonExt.arr(primary).firstNotNullOfOrNull { it["videoSecondaryInfoRenderer"] }
        val owner = secondaryInfo?.get("owner")?.get("videoOwnerRenderer")
        val title = JsonExt.optText(primaryInfo?.get("title"))
        val viewCountText = JsonExt.optText(primaryInfo?.get("viewCount")?.get("videoViewCountRenderer")?.get("viewCount"))
        val likeText = JsonExt.findAll(primaryInfo, "segmentedLikeDislikeButtonViewModel")
            .firstOrNull()?.let { JsonExt.s(it, "/likeButtonViewModel/likeButtonViewModel/toggleButtonViewModel/toggleButtonViewModel/defaultButtonViewModel/buttonViewModel/title") }
            ?: JsonExt.findAll(primaryInfo, "toggleButtonRenderer")
                .firstOrNull()?.let { JsonExt.optText(it["defaultText"]) }
        val uploadedText = JsonExt.optText(primaryInfo?.get("dateText"))
        val description = JsonExt.optText(secondaryInfo?.get("attributedDescription"))
            ?: JsonExt.optText(secondaryInfo?.get("description"))
            .orEmpty()
        val channelName = JsonExt.optText(owner?.get("title")).orEmpty()
        val channelId = JsonExt.s(owner, "/navigationEndpoint/browseEndpoint/browseId").orEmpty()
        val channelAvatar = JsonExt.smallThumb(owner?.get("thumbnail"))
        val subsText = JsonExt.optText(owner?.get("subscriberCountText"))
        val verified = owner?.get("badges")?.toString()?.contains("VERIFIED") == true

        val secondaryResults = JsonExt.at(r, "/contents/twoColumnWatchNextResults/secondaryResults")
        val related = if (secondaryResults != null) ItemParser.collect(secondaryResults).items else emptyList()

        val chapters = parseChapters(r)
        val heatmap = parseHeatmap(r)
        val commentsEntry = parseCommentsEntry(r)
        val liveChat = parseLiveChatTokens(r)

        return WatchNextData(
            title = title?.let(AdFilter::oneLine),
            description = description,
            channelName = AdFilter.oneLine(channelName),
            channelId = channelId,
            channelAvatar = channelAvatar,
            channelSubscribers = LocaleParser.parseCount(subsText) ?: -1L,
            channelVerified = verified,
            viewCount = LocaleParser.parseCount(viewCountText) ?: -1L,
            likeCount = LocaleParser.parseCount(likeText) ?: -1L,
            uploadedText = uploadedText,
            related = related,
            chapters = chapters,
            heatmap = heatmap,
            commentsEntry = commentsEntry,
            liveChatTokens = liveChat,
        )
    }

    internal fun parseChapters(r: JsonObject): List<Chapter> {
        val out = LinkedHashMap<Long, Chapter>()
        // macroMarkersListItemRenderer inside engagementPanels or playerOverlays
        for (item in JsonExt.findAll(r, "macroMarkersListItemRenderer")) {
            val title = JsonExt.optText(item["title"]) ?: continue
            val timeStr = JsonExt.optText(item["timeDescription"])
                ?: JsonExt.long(JsonExt.at(item, "/onTap/watchEndpoint/startTimeSeconds"))?.let(LocaleParser::formatDuration)
            val sec = JsonExt.long(JsonExt.at(item, "/onTap/watchEndpoint/startTimeSeconds"))
                ?: LocaleParser.parseDuration(timeStr)
                ?: continue
            out.putIfAbsent(sec, Chapter(AdFilter.oneLine(title), sec, JsonExt.bestThumb(item["thumbnail"])))
        }
        // chapterRenderer inside playerBar
        for (item in JsonExt.findAll(r, "chapterRenderer")) {
            val title = JsonExt.optText(item["title"]) ?: continue
            val ms = JsonExt.long(item["timeRangeStartMillis"]) ?: continue
            val sec = ms / 1000L
            out.putIfAbsent(sec, Chapter(AdFilter.oneLine(title), sec, JsonExt.bestThumb(item["thumbnail"])))
        }
        return out.values.sortedBy { it.startSec }
    }

    internal fun parseHeatmap(r: JsonObject): List<HeatmapPoint> {
        val out = ArrayList<HeatmapPoint>()
        // Modern YouTube: frameworkUpdates -> entityBatchUpdate -> mutations -> macroMarkersListEntity
        for (entity in JsonExt.findAll(r, "macroMarkersListEntity")) {
            val list = JsonExt.arr(JsonExt.at(entity, "/markersList/markers"))
            for (m in list) {
                val startMs = JsonExt.long(m["startMillis"]) ?: continue
                val durMs = JsonExt.long(m["durationMillis"]) ?: continue
                val score = JsonExt.double(m["intensityScoreNormalized"]) ?: continue
                out += HeatmapPoint(startMs, durMs, score.coerceIn(0.0, 1.0))
            }
            if (out.isNotEmpty()) return out
        }
        // Legacy fallback: heatMarkerRenderer
        for (m in JsonExt.findAll(r, "heatMarkerRenderer")) {
            val startMs = JsonExt.long(m["timeRangeStartMillis"]) ?: continue
            val durMs = JsonExt.long(m["markerDurationMillis"]) ?: continue
            val score = JsonExt.double(m["heatMarkerIntensityScoreNormalized"]) ?: continue
            out += HeatmapPoint(startMs, durMs, score.coerceIn(0.0, 1.0))
        }
        return out
    }

    // ───────────────────────── Comments (Top / Timed / Newest + Replies) ─────────────────────────

    suspend fun commentsEntry(videoId: String, auth: InnerTubeAuth? = null): CommentsEntry =
        parseCommentsEntry(call("next", ClientProfile.WEB, auth) { put("videoId", videoId) })

    internal fun parseCommentsEntry(r: JsonObject): CommentsEntry {
        val section = JsonExt.findAll(r["contents"], "itemSectionRenderer")
            .firstOrNull { JsonExt.str(it["sectionIdentifier"]) == "comment-item-section" }
        val token = ItemParser.continuationToken(JsonExt.at(section, "/contents/0/continuationItemRenderer"))
        val menu = JsonExt.arr(JsonExt.find(r["engagementPanels"], "sortFilterSubMenuRenderer")["subMenuItems"])
        return extractSortTokens(menu, fallbackToken = token)
    }

    private fun extractSortTokens(menu: List<JsonElement>, fallbackToken: String? = null): CommentsEntry {
        var top: String? = null
        var timed: String? = null
        var newest: String? = null
        menu.forEachIndexed { idx, item ->
            val title = JsonExt.optText(item["title"]).orEmpty().lowercase()
            val tok = JsonExt.s(item, "/serviceEndpoint/continuationCommand/token") ?: return@forEachIndexed
            when {
                "timed" in title || "thời gian" in title -> timed = tok
                "new" in title || "mới" in title -> newest = tok
                "top" in title || "hàng đầu" in title -> top = tok
                idx == 0 && top == null -> top = tok
                idx == 1 && newest == null -> newest = tok
                idx == 2 && timed == null -> timed = tok
            }
        }
        return CommentsEntry(token = fallbackToken ?: top, sortTop = top, sortTimed = timed, sortNew = newest)
    }

    suspend fun comments(token: String, auth: InnerTubeAuth? = null): CommentPage =
        parseComments(call("next", ClientProfile.WEB, auth) { put("continuation", token) })

    internal fun parseComments(r: JsonObject): CommentPage {
        val payloads = HashMap<String, JsonElement>()
        val states = HashMap<String, JsonElement>()
        val surfaces = HashMap<String, JsonElement>()
        val commentSurfaces = HashMap<String, JsonElement>()
        val everything = HashMap<String, JsonElement>()

        for (m in JsonExt.arr(JsonExt.at(r, "/frameworkUpdates/entityBatchUpdate/mutations"))) {
            val key = JsonExt.str(m["entityKey"]).orEmpty()
            val p = m["payload"] ?: continue
            everything[key] = p
            p["commentEntityPayload"]?.let { payloads[key] = it }
            p["engagementToolbarStateEntityPayload"]?.let { states[key] = it }
            p["engagementToolbarSurfaceEntityPayload"]?.let { surfaces[key] = it }
            p["commentSurfaceEntityPayload"]?.let { commentSurfaces[key] = it }
        }

        val list = ArrayList<JsonElement>()
        for (k in listOf("onResponseReceivedEndpoints", "onResponseReceivedActions")) {
            for (e in JsonExt.arr(r[k])) {
                for (kind in listOf("reloadContinuationItemsCommand", "appendContinuationItemsAction")) {
                    list += JsonExt.arr(JsonExt.at(e, "/$kind/continuationItems"))
                }
            }
        }

        val comments = ArrayList<Comment>()
        var continuation: String? = null
        var countText: String? = null
        var createParams: String? = null
        var sortEntry = CommentsEntry(null)

        for (it in list) {
            it["commentsHeaderRenderer"]?.let { h ->
                countText = JsonExt.optText(h["countText"])
                createParams = JsonExt.str(JsonExt.find(h["createRenderer"], "createCommentEndpoint")["createCommentParams"])
                    ?.takeIf { p -> p.isNotEmpty() }
                val sub = JsonExt.arr(JsonExt.at(h, "/sortMenu/sortFilterSubMenuRenderer/subMenuItems"))
                sortEntry = extractSortTokens(sub)
            }
            val thread = it["commentThreadRenderer"]
            val vm = thread?.get("commentViewModel")?.let { c -> c["commentViewModel"] ?: c } ?: it["commentViewModel"]
            if (vm != null) {
                val p = payloads[JsonExt.str(vm["commentKey"]).orEmpty()]
                if (p != null) {
                    val props = p["properties"]
                    val author = p["author"]
                    val toolbar = p["toolbar"]
                    val state = states[JsonExt.str(vm["toolbarStateKey"]).orEmpty()]
                    val heart = JsonExt.str(state["heartState"]).orEmpty()
                    val liked = JsonExt.str(state["likeState"]) == "TOOLBAR_LIKE_STATE_LIKED"
                    val surface = surfaces[JsonExt.str(vm["toolbarSurfaceKey"]).orEmpty()]
                    val attachment = commentSurfaces[JsonExt.str(vm["commentSurfaceKey"]).orEmpty()]
                        ?.let { JsonExt.at(it, "/imageAttachmentViewModel/commentImageAttachmentViewModel") }
                    val imgUrl = attachment?.let { JsonExt.s(it, "/image/sources/0/url") }
                    val imgRatio = attachment?.let { JsonExt.double(it["aspectRatio"])?.toFloat()?.coerceIn(0.2f, 5f) } ?: 1f
                    val repliesToken = JsonExt.arr(JsonExt.at(thread, "/replies/commentRepliesRenderer/contents"))
                        .firstNotNullOfOrNull { c -> c["continuationItemRenderer"] }
                        ?.let(ItemParser::continuationToken)
                    val likedCount = JsonExt.s(toolbar, "/likeCountLiked").orEmpty().trim()
                    val notLikedCount = JsonExt.s(toolbar, "/likeCountNotliked").orEmpty().trim()
                    comments += Comment(
                        id = JsonExt.s(props, "/commentId").orEmpty(),
                        author = JsonExt.s(author, "/displayName").orEmpty(),
                        authorChannelId = JsonExt.s(author, "/channelId"),
                        authorAvatar = JsonExt.s(author, "/avatarThumbnailUrl")?.let(JsonExt::limitAvatar),
                        text = JsonExt.s(props, "/content/content").orEmpty(),
                        publishedText = JsonExt.s(props, "/publishedTime").orEmpty(),
                        likesText = if (liked) likedCount else notLikedCount,
                        replyCountText = JsonExt.s(toolbar, "/replyCount").orEmpty(),
                        repliesToken = repliesToken,
                        isCreator = JsonExt.bool(author["isCreator"]) == true,
                        verified = JsonExt.bool(author["isVerified"]) == true,
                        pinned = vm["pinnedText"] != null,
                        hearted = heart.contains("HEARTED") && !heart.contains("UNHEARTED"),
                        imageUrl = imgUrl,
                        imageAspectRatio = imgRatio,
                        liked = liked,
                        likeActions = commentActions(surface["likeCommand"]),
                        unlikeActions = commentActions(surface["unlikeCommand"]),
                        replyParams = surface["replyCommand"]?.let { c ->
                            JsonExt.str(JsonExt.find(c, "createCommentReplyEndpoint")["createReplyParams"])
                                ?: JsonExt.str(JsonExt.find(c, "createCommentEndpoint")["createCommentParams"])
                        }?.takeIf { s -> s.isNotEmpty() },
                    )
                }
            }
            it["continuationItemRenderer"]?.let { c -> continuation = ItemParser.continuationToken(c) }
        }
        return CommentPage(
            comments = comments,
            continuation = continuation,
            countText = countText,
            sortTopToken = sortEntry.sortTop,
            sortTimedToken = sortEntry.sortTimed,
            sortNewToken = sortEntry.sortNew,
            createParams = createParams,
        )
    }

    private fun commentActions(node: JsonElement?): List<String> {
        val ep = JsonExt.find(node, "performCommentActionEndpoint") ?: return emptyList()
        val many = JsonExt.arr(ep["actions"]).mapNotNull { JsonExt.str(it) }
        return many.ifEmpty { listOfNotNull(JsonExt.str(ep["action"])) }
    }

    // ───────────────────────── Live Chat (read-only Top / All) ─────────────────────────

    suspend fun liveChatTokens(videoId: String, auth: InnerTubeAuth? = null): LiveChatTokens? =
        parseLiveChatTokens(call("next", ClientProfile.WEB, auth) { put("videoId", videoId) })

    internal fun parseLiveChatTokens(r: JsonObject): LiveChatTokens? {
        val lc = JsonExt.find(r, "liveChatRenderer") ?: return null
        if (JsonExt.bool(lc["isReplay"]) == true) return null
        val top = JsonExt.s(lc, "/continuations/0/reloadContinuationData/continuation") ?: return null
        val all = top.replaceFirst("ggEMCAQY", "ggEMCAEY")
        val owner = JsonExt.find(r, "videoOwnerRenderer")
        val channelId = JsonExt.s(owner, "/navigationEndpoint/browseEndpoint/browseId")?.takeIf { it.startsWith("UC") }
        return LiveChatTokens(topToken = top, allToken = all, channelId = channelId)
    }

    suspend fun pollLiveChat(continuation: String, auth: InnerTubeAuth? = null): LiveChatBatch =
        parseLiveChat(call("live_chat/get_live_chat", ClientProfile.WEB, auth) { put("continuation", continuation) })

    internal fun parseLiveChat(r: JsonObject): LiveChatBatch {
        val c = JsonExt.at(r, "/continuationContents/liveChatContinuation") ?: throw IOException("Chat has ended")
        val messages = JsonExt.arr(c["actions"]).mapNotNull { a ->
            val item = JsonExt.at(a, "/addChatItemAction/item") ?: return@mapNotNull null
            val text = item["liveChatTextMessageRenderer"]
            val paid = item["liveChatPaidMessageRenderer"]
            val node = text ?: paid ?: return@mapNotNull null
            var role = ChatRole.VIEWER
            var verified = false
            for (b in JsonExt.arr(node["authorBadges"])) {
                val badge = b["liveChatAuthorBadgeRenderer"] ?: b
                when (JsonExt.s(badge, "/icon/iconType")) {
                    "OWNER" -> role = ChatRole.OWNER
                    "MODERATOR" -> if (role != ChatRole.OWNER) role = ChatRole.MODERATOR
                    "VERIFIED" -> verified = true
                    null -> if (badge["customThumbnail"] != null && role == ChatRole.VIEWER) role = ChatRole.MEMBER
                }
            }
            val emojis = LinkedHashMap<String, String>()
            val bodyText = buildString {
                val runs = JsonExt.arr(node["message"]?.get("runs"))
                if (runs.isEmpty()) append(JsonExt.optText(node["message"]).orEmpty())
                else for (run in runs) {
                    val t = JsonExt.str(run["text"])
                    if (t != null) {
                        append(t)
                    } else {
                        val e = run["emoji"] ?: continue
                        if (JsonExt.bool(e["isCustomEmoji"]) == true) {
                            val shortcut = JsonExt.s(e, "/shortcuts/0").orEmpty()
                            JsonExt.smallThumb(e["image"])?.let { if (shortcut.isNotEmpty()) emojis[shortcut] = it }
                            append(shortcut)
                        } else {
                            append(JsonExt.str(e["emojiId"]).orEmpty())
                        }
                    }
                }
            }
            LiveChatMessage(
                id = JsonExt.str(node["id"]).orEmpty(),
                author = JsonExt.optText(node["authorName"]).orEmpty(),
                authorPhoto = JsonExt.smallThumb(node["authorPhoto"]),
                text = bodyText,
                role = role,
                verified = verified,
                paid = if (paid != null) JsonExt.optText(paid["purchaseAmountText"]) else null,
                emojis = emojis,
            )
        }
        val nextObj = (JsonExt.at(c, "/continuations/0") as? JsonObject)?.values?.firstOrNull()
        return LiveChatBatch(
            messages = messages,
            nextContinuation = JsonExt.str(nextObj["continuation"]),
            timeoutMs = (JsonExt.long(nextObj["timeoutMs"]) ?: 5_000L).coerceIn(1_000L, 15_000L),
        )
    }

    // ───────────────────────── Shorts Reel ─────────────────────────

    suspend fun shortsFeed(continuation: String? = null, seedVideoId: String? = null, auth: InnerTubeAuth? = null): PagedResult<VideoItem> {
        val first = ArrayList<VideoItem>()
        val seq = continuation ?: if (!seedVideoId.isNullOrBlank()) {
            val idBytes = seedVideoId.toByteArray(Charsets.UTF_8)
            Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(0x0a, idBytes.size.toByte()) + idBytes)
        } else {
            val r = call("reel/reel_item_watch", ClientProfile.WEB, auth) {
                put("params", "CA8%3D")
                put("disablePlayerResponse", true)
                put("inputType", "REEL_WATCH_INPUT_TYPE_SEEDLESS")
            }
            if (!AdFilter.isAd(r["replacementEndpoint"])) {
                JsonExt.s(r, "/replacementEndpoint/reelWatchEndpoint/videoId")
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { first += VideoItem(id = it, title = "", thumbnail = VideoItem.shortsThumbFor(it), isShort = true) }
            }
            JsonExt.str(r["sequenceContinuation"]) ?: throw IOException("YouTube returned no Shorts")
        }
        val s = call("reel/reel_watch_sequence", ClientProfile.WEB, auth) { put("sequenceParams", seq) }
        val ids = JsonExt.arr(s["entries"]).filterNot(AdFilter::isAd)
            .mapNotNull { JsonExt.s(it, "/command/reelWatchEndpoint/videoId") }
        val items = (first + ids.map { VideoItem(id = it, title = "", thumbnail = VideoItem.shortsThumbFor(it), isShort = true) })
            .distinctBy { it.id }
        return PagedResult(items, JsonExt.s(s, "/continuationEndpoint/continuationCommand/token"))
    }

    // ───────────────────────── End Screens (HTML scrape) ─────────────────────────

    suspend fun fetchEndScreen(videoId: String): List<EndScreenItem> = withContext(Dispatchers.IO) {
        val html = runCatching {
            http.getText(
                "$ORIGIN/watch?v=$videoId&hl=$language&gl=$region&has_verified=1&bpctr=9999999999",
                mapOf(
                    "User-Agent" to HttpClient.BROWSER_UA,
                    "Accept-Language" to language,
                    "Cookie" to "CONSENT=YES+1; SOCS=CAI",
                ),
            )
        }.getOrDefault("")
        val extracted = extractJsObject(html, "ytInitialPlayerResponse") ?: return@withContext emptyList()
        val parsed = runCatching { json.parseToJsonElement(extracted) as? JsonObject }.getOrNull() ?: return@withContext emptyList()
        parseEndScreens(parsed)
    }

    suspend fun resolveLink(raw: String): ResolvedLink? {
        val input = raw.trim()
        if (input.isEmpty() || input.length > 2048) return null
        val lowerInput = input.lowercase()
        // Reject explicit non-http(s) schemes (e.g. javascript:, file:, intent:, ftp:).
        if (":" in input.substringBefore('/') && !lowerInput.startsWith("http://") && !lowerInput.startsWith("https://")) {
            return null
        }
        val normalized = if (lowerInput.startsWith("http://") || lowerInput.startsWith("https://")) input else "https://$input"
        val uri = runCatching { java.net.URI(normalized) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.rawAuthority?.contains('@') == true) return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        if (host != "youtu.be" && host != "youtube.com") return null
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty().split('&').filter { it.contains('=') }
            .associate { it.substringBefore('=') to HttpClient.urldecode(it.substringAfter('=')) }

        val startSec = parseStartSeconds(query["t"] ?: uri.rawFragment?.substringAfter("t=", "").orEmpty()).coerceAtLeast(0L)
        if (host == "youtu.be") {
            val id = path.trim('/').substringBefore('/').takeIf(::isVideoId) ?: return null
            return ResolvedLink.Video(id, startSec)
        }
        if (path == "/watch" && query["v"]?.let(::isVideoId) == true) {
            return ResolvedLink.Video(query["v"]!!, startSec)
        }
        if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
            val id = path.trim('/').split('/').getOrNull(1)?.takeIf(::isVideoId) ?: return null
            return ResolvedLink.Video(id, startSec)
        }
        if (path == "/playlist") {
            val listId = query["list"]?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{2,128}")) } ?: return null
            return ResolvedLink.Playlist("$ORIGIN/playlist?list=$listId")
        }
        if (path.startsWith("/channel/") || path.startsWith("/@") || path.startsWith("/c/") || path.startsWith("/user/")) {
            if (path.contains("..")) return null
            return ResolvedLink.Channel(normalized)
        }
        return null
    }

    private suspend fun resolveBrowseId(url: String): String? = runCatching {
        val r = call("navigation/resolve_url", ClientProfile.WEB) { put("url", url) }
        JsonExt.str(JsonExt.find(r, "browseEndpoint")["browseId"])
    }.getOrNull()

    companion object {
        const val ORIGIN = "https://www.youtube.com"
        const val MUSIC_CHANNEL_ID = "UC-9-kyTW8ZkZNDHQJ6FgpwQ"
        const val DEFAULT_EXPLORE_CHANNEL_ID = "UCOpNcN46UbXVtpKMrmU4Abg"
        const val EXPLORE_ALL_TOKEN = "explore:all"
        const val EXPLORE_CONT_PREFIX = "explore:"
        val EXPLORE_CHANNELS: List<Pair<String, String>> = listOf(
            "Music" to "UC-9-kyTW8ZkZNDHQJ6FgpwQ",
            "Gaming" to "UCOpNcN46UbXVtpKMrmU4Abg",
            "News" to "UCYfdidRxbB8Qhf0Nx7ioOYw",
            "Sports" to "UCEgdi0XIXXZ-qJOFPf4JSKw",
            "Live" to "UC4R8DWoMoI7CAwX8_LjQHig",
            "Fashion & Beauty" to "UCrpQ4p1Ql_hG8rKXIKM1MOQ",
            "Learning" to "UCtFRv9O2AHqOZjjynzrv-xg",
        )
        private val EXPLORE_LABELS_VI: Map<String, String> = mapOf(
            "UC-9-kyTW8ZkZNDHQJ6FgpwQ" to "Âm nhạc",
            "UCOpNcN46UbXVtpKMrmU4Abg" to "Trò chơi",
            "UCYfdidRxbB8Qhf0Nx7ioOYw" to "Tin tức",
            "UCEgdi0XIXXZ-qJOFPf4JSKw" to "Thể thao",
            "UC4R8DWoMoI7CAwX8_LjQHig" to "Trực tiếp",
            "UCrpQ4p1Ql_hG8rKXIKM1MOQ" to "Thời trang & Làm đẹp",
            "UCtFRv9O2AHqOZjjynzrv-xg" to "Học tập",
        )

        fun exploreLabel(channelId: String, language: String): String =
            if (language.equals("vi", ignoreCase = true)) {
                EXPLORE_LABELS_VI[channelId] ?: EXPLORE_CHANNELS.firstOrNull { it.second == channelId }?.first.orEmpty()
            } else {
                EXPLORE_CHANNELS.firstOrNull { it.second == channelId }?.first.orEmpty()
            }

        private const val VISITOR_TTL_MS = 6L * 3_600_000L

        fun isVideoId(s: String): Boolean = s.length == 11 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        fun extractChannelId(input: String): String? {
            if (input.startsWith("UC") && input.length == 24) return input
            val after = input.substringAfter("/channel/", "")
            return after.substringBefore('/').substringBefore('?').takeIf { it.startsWith("UC") && it.length == 24 }
        }

        fun extractPlaylistId(input: String): String? {
            val q = input.substringAfter("list=", "").substringBefore('&').substringBefore('#')
            if (q.isNotEmpty()) return q
            return input.takeIf { !it.contains('/') && it.length >= 2 }
        }

        internal fun parseStartSeconds(raw: String): Long {
            if (raw.isBlank()) return 0L
            raw.toLongOrNull()?.let { return it }
            var total = 0L
            Regex("(\\d+)([hms])").findAll(raw).forEach { m ->
                val v = m.groupValues[1].toLongOrNull() ?: 0L
                total += when (m.groupValues[2]) {
                    "h" -> v * 3600L
                    "m" -> v * 60L
                    else -> v
                }
            }
            return total
        }

        internal fun parseSuggestions(text: String): List<String> {
            val start = text.indexOf('[')
            val end = text.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val root = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: return emptyList()
            val list = root.getOrNull(1) as? JsonArray ?: return emptyList()
            val out = LinkedHashSet<String>()
            for (e in list) {
                val q = when (e) {
                    is JsonArray -> JsonExt.str(e.getOrNull(0))
                    else -> JsonExt.str(e)
                }?.trim()
                if (!q.isNullOrEmpty()) out += q
            }
            return out.toList()
        }

        internal fun extractJsObject(html: String, name: String): String? {
            var i = html.indexOf("$name = {").takeIf { it >= 0 }?.let { it + name.length + 3 }
                ?: html.indexOf("$name={").takeIf { it >= 0 }?.let { it + name.length + 1 }
                ?: return null
            val start = i
            var depth = 0
            var inString = false
            while (i < html.length) {
                val ch = html[i]
                if (inString) {
                    if (ch == '\\') i++ else if (ch == '"') inString = false
                } else when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return html.substring(start, i + 1)
                }
                i++
            }
            return null
        }

        internal fun parseEndScreens(r: JsonObject): List<EndScreenItem> {
            val out = ArrayList<EndScreenItem>()
            for (item in JsonExt.arr(JsonExt.at(r, "/endscreen/endscreenRenderer/elements"))) {
                val el = item["endscreenElementRenderer"] ?: continue
                val style = JsonExt.str(el["style"]).orEmpty()
                val width = JsonExt.double(el["width"])?.toFloat() ?: 0f
                val startMs = JsonExt.long(el["startMs"]) ?: 0L
                val endMs = JsonExt.long(el["endMs"]) ?: 0L
                if (width <= 0f || endMs <= startMs) continue
                val vid = JsonExt.s(el, "/endpoint/watchEndpoint/videoId")
                val pid = JsonExt.s(el, "/endpoint/watchEndpoint/playlistId")
                val target: EndScreenTarget = when {
                    vid != null && style == "PLAYLIST" && pid != null -> EndScreenTarget.Playlist(pid, vid)
                    vid != null -> EndScreenTarget.Video(vid, pid)
                    else -> JsonExt.s(el, "/endpoint/watchPlaylistEndpoint/playlistId")?.let { EndScreenTarget.Playlist(it) }
                        ?: JsonExt.s(el, "/endpoint/browseEndpoint/browseId")?.let { id ->
                            if (id.startsWith("VL")) EndScreenTarget.Playlist(id.removePrefix("VL")) else EndScreenTarget.Channel(id)
                        }
                        ?: continue
                }
                val thumbs = JsonExt.arr(JsonExt.at(el, "/image/thumbnails"))
                out += EndScreenItem(
                    style = style,
                    title = AdFilter.oneLine(JsonExt.optText(el["title"]).orEmpty()),
                    image = thumbs.lastOrNull()?.let { JsonExt.str(it["url"]) }?.let(JsonExt::fixUrl),
                    left = JsonExt.double(el["left"])?.toFloat() ?: 0f,
                    top = JsonExt.double(el["top"])?.toFloat() ?: 0f,
                    width = width,
                    aspectRatio = (JsonExt.double(el["aspectRatio"])?.toFloat() ?: (16f / 9f)).coerceAtLeast(0.25f),
                    startMs = startMs,
                    endMs = endMs,
                    target = target,
                )
            }
            return out
        }

        fun sapisidHash(cookies: Map<String, String>, nowSec: Long = System.currentTimeMillis() / 1000L): String? {
            val parts = listOf(
                "SAPISIDHASH" to "SAPISID",
                "SAPISID1PHASH" to "__Secure-1PAPISID",
                "SAPISID3PHASH" to "__Secure-3PAPISID",
            ).mapNotNull { (scheme, name) ->
                val v = cookies[name] ?: (if (name == "SAPISID") cookies["__Secure-3PAPISID"] else null) ?: return@mapNotNull null
                val hash = MessageDigest.getInstance("SHA-1")
                    .digest("$nowSec $v $ORIGIN".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                "$scheme ${nowSec}_$hash"
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }
    }
}
