package com.mytube.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ChipItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.HomeFeed
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.Shelf
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvChannelCard
import com.mytube.tv.ui.components.TvPlaylistCard
import com.mytube.tv.ui.components.TvShortCard
import com.mytube.tv.ui.components.TvSkeletonCard
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.navigation.FocusMemory
import com.mytube.tv.ui.navigation.RequestTracker
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun HomeScreen(
    app: MyTubeApp,
    focusMemory: FocusMemory,
    railExpanded: Boolean,
    railFocusRequester: FocusRequester,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenShort: (VideoItem, List<VideoItem>) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
    onOpenMenu: (VideoItem) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val settings by app.core.settings.settings.collectAsState()
    val avatarTick by app.core.avatarCache.updates.collectAsState()
    val historyRows by app.core.db.history().all().collectAsState(initial = emptyList())
    val progressMap = remember(historyRows) {
        historyRows.associate { row ->
            val frac = if (row.durationSec > 0L) (row.positionMs.toFloat() / (row.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
            row.videoId to frac
        }
    }
    val continueWatchingVideos = remember(historyRows, settings.incognito) {
        if (settings.incognito) emptyList()
        else historyRows
            .filter { row ->
                row.durationSec > 0L &&
                    row.positionMs > 10_000L &&
                    (row.positionMs.toFloat() / (row.durationSec * 1000f)) < 0.95f
            }
            .take(12)
            .map { it.toVideo() }
    }

    var feed by remember { mutableStateOf<HomeFeed?>(null) }
    var chips by remember { mutableStateOf<List<ChipItem>>(emptyList()) }
    var selectedChipIndex by remember { mutableIntStateOf(0) }
    var activeChipToken by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var failedContinuation by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val deArrowOverrides = remember { mutableStateMapOf<String, Pair<String?, String?>>() }
    val scope = rememberCoroutineScope()

    // Monotonic tracker + cancellable Job prevents fast chip switches from showing stale results
    val requestTracker = remember { RequestTracker() }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    var activeLoadToken by remember { mutableIntStateOf(0) }

    // Restore last focused card + shelf position when returning from Watch
    val restoreFocusRequester = remember { FocusRequester() }
    val verticalListState = rememberLazyListState()
    var restoredOnce by remember { mutableStateOf(false) }

    val displayShelves = remember(feed, continueWatchingVideos, selectedChipIndex, strings.isVietnamese) {
        val base = feed?.shelves.orEmpty()
        if (selectedChipIndex == 0 && continueWatchingVideos.isNotEmpty()) {
            listOf(Shelf(title = strings.get("Continue watching"), items = continueWatchingVideos)) + base
        } else {
            base
        }
    }

    fun loadHome(chipToken: String?) {
        activeChipToken = chipToken
        loadJob?.cancel()
        loadingMore = false
        failedContinuation = null
        val token = requestTracker.nextToken()
        activeLoadToken = token
        loadJob = scope.launch {
            loading = true
            errorText = null
            try {
                val auth = app.core.account.tvAuth()
                val result = if (auth != null || chipToken != null) {
                    app.core.innerTube.browseHome(chipToken = chipToken, auth = auth)
                } else {
                    val personalJob = async {
                        try {
                            app.core.personalFeed.first()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    val browse = try {
                        app.core.innerTube.browseHome(auth = null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val personal = personalJob.await()
                    if (browse != null && personal.isNotEmpty()) {
                        browse.copy(
                            shelves = listOf(Shelf(strings.get("For you"), personal)) + browse.shelves,
                        )
                    } else {
                        browse ?: app.core.innerTube.browseExplore(null)
                    }
                }
                if (!requestTracker.isCurrent(token)) return@launch
                val filter = app.core.currentContentFilter()
                val filteredShelves = result.shelves.map { shelf ->
                    shelf.copy(items = shelf.items.filter { item -> filter.allows(item) })
                }.filter { it.items.isNotEmpty() }
                val filteredItems = result.items.filter { item -> filter.allows(item) }
                val normalizedShelves = if (filteredShelves.isNotEmpty()) {
                    filteredShelves
                } else {
                    buildFallbackShelves(
                        filteredItems,
                        strings.get("Recommended"),
                        strings.get("More recommendations"),
                        strings.get("Shorts"),
                    )
                }
                feed = result.copy(shelves = normalizedShelves, items = filteredItems)
                if (result.chips.isNotEmpty() && chipToken == null) {
                    chips = result.chips
                }
                restoredOnce = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestTracker.isCurrent(token)) {
                    errorText = e.message ?: strings.get("Failed to load home feed")
                }
            } finally {
                if (requestTracker.isCurrent(token)) {
                    loading = false
                }
            }
        }
    }

    fun loadMoreShelves() {
        val currentFeed = feed ?: return
        val next = currentFeed.continuation ?: return
        if (loading || loadingMore) return
        failedContinuation = null
        val capturedToken = activeLoadToken
        loadingMore = true
        scope.launch {
            try {
                val auth = app.core.account.tvAuth()
                // Pass chipToken = null so InnerTube.browseHome uses continuation instead of re-fetching chip
                val page = app.core.innerTube.browseHome(continuation = next, chipToken = null, auth = auth)
                if (!requestTracker.isCurrent(capturedToken)) return@launch
                val filter = app.core.currentContentFilter()
                val existingItemKeys = currentFeed.items.map { it.key }.toHashSet()
                val newItems = page.items.filter { filter.allows(it) && existingItemKeys.add(it.key) }
                val extraShelves = page.shelves.map { s ->
                    s.copy(items = s.items.filter { filter.allows(it) })
                }.filter { it.items.isNotEmpty() }
                val mergedShelves = if (extraShelves.isNotEmpty()) {
                    currentFeed.shelves + extraShelves
                } else if (newItems.isNotEmpty()) {
                    currentFeed.shelves + buildFallbackShelves(
                        newItems,
                        strings.get("More recommendations"),
                        strings.get("More recommendations"),
                        strings.get("Shorts"),
                    )
                } else {
                    currentFeed.shelves
                }
                val nextCont = page.continuation?.takeIf { it != next }
                feed = currentFeed.copy(
                    shelves = mergedShelves,
                    items = currentFeed.items + newItems,
                    continuation = nextCont,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Stop automatic retries for this page. The remote can still retry it.
                if (requestTracker.isCurrent(capturedToken)) failedContinuation = next
            } finally {
                if (requestTracker.isCurrent(capturedToken)) {
                    loadingMore = false
                }
            }
        }
    }

    LaunchedEffect(settings.language, settings.region, settings.incognito) {
        selectedChipIndex = 0
        loadHome(null)
    }

    // Auto-load next shelves when scrolling close to the bottom
    val nearBottom by remember {
        derivedStateOf {
            val total = verticalListState.layoutInfo.totalItemsCount
            val lastVisible = verticalListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 2
        }
    }
    LaunchedEffect(nearBottom, feed?.continuation, loading, loadingMore) {
        if (nearBottom && !loading && !loadingMore && feed?.continuation != null &&
            feed?.continuation != failedContinuation) {
            loadMoreShelves()
        }
    }

    // Restore focus to remembered shelf/card after feed mounts (Home -> Watch -> Back)
    val restoreShelfIndex = remember(displayShelves, loading) {
        displayShelves.withIndex().indexOfFirst { (i, s) ->
            "home_${i}_${s.title}" == focusMemory.lastShelfId
        }.coerceAtLeast(0)
    }
    LaunchedEffect(displayShelves, loading, railExpanded) {
        if (displayShelves.isEmpty() || loading || restoredOnce || railExpanded) return@LaunchedEffect
        verticalListState.scrollToItem(restoreShelfIndex)
        restoredOnce = runCatching { restoreFocusRequester.requestFocus() }.isSuccess
    }

    // Prefetch missing channel avatars progressively in background (bounded LRU)
    LaunchedEffect(displayShelves) {
        val videos = displayShelves.flatMap { it.items }.filterIsInstance<VideoItem>()
        if (videos.isNotEmpty()) {
            app.core.avatarCache.prefetch(this, videos, maxLookups = 12)
        }
    }

    // Apply DeArrow lazily to visible video cards when enabled
    LaunchedEffect(displayShelves, settings.daTitles, settings.daThumbnails, settings.daServer, settings.daThumbServer) {
        if (!settings.daTitles && !settings.daThumbnails) return@LaunchedEffect
        val videos = displayShelves.asSequence().flatMap { it.items }.filterIsInstance<VideoItem>()
            .distinctBy { it.id }.take(24).filterNot { deArrowOverrides.containsKey(it.id) }
        for (batch in videos.chunked(3)) {
            coroutineScope {
                for (v in batch) launch {
                    val b = try {
                        app.core.deArrow.branding(v.id, settings.daServer, settings.daThumbServer)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (b != null) deArrowOverrides[v.id] = b.title to b.thumbnailUrl
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = TvTokens.OverscanVertical),
    ) {
        // Top localized YouTube TV topic chips row
        if (chips.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = TvTokens.OverscanHorizontal),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(chips, key = { idx, c -> "${c.label}_$idx" }) { idx, chip ->
                    val active = idx == selectedChipIndex
                    Box(
                        modifier = Modifier
                            .then(if (idx == 0) Modifier.focusProperties { left = railFocusRequester } else Modifier)
                            .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = {
                                selectedChipIndex = idx
                                loadHome(if (idx == 0) null else chip.token)
                            })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = strings.get(chip.label),
                            color = if (active) colors.chipSelectedFg else colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        when {
            loading -> {
                Column(
                    modifier = Modifier.padding(horizontal = TvTokens.OverscanHorizontal),
                    verticalArrangement = Arrangement.spacedBy(26.dp),
                ) {
                    repeat(2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(TvTokens.CardGap)) {
                            repeat(3) { TvSkeletonCard(width = 316.dp) }
                        }
                    }
                }
            }
            errorText != null -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(errorText.orEmpty(), color = colors.textPrimary, fontSize = 18.sp)
                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = { loadHome(activeChipToken) })
                            .background(colors.chipSelectedBg)
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            else -> {
                if (displayShelves.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("No videos"), color = colors.textSecondary, fontSize = 18.sp)
                    }
                } else {
                    LazyColumn(
                        state = verticalListState,
                        contentPadding = PaddingValues(bottom = TvTokens.OverscanVertical + 28.dp),
                        verticalArrangement = Arrangement.spacedBy(TvTokens.ShelfSpacing),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(displayShelves, key = { idx, s -> "${s.title}_$idx" }) { shelfIdx, shelf ->
                            val shelfId = "home_${shelfIdx}_${shelf.title}"
                            val rememberedIdx = focusMemory.get(shelfId, 0).coerceAtMost(shelf.items.lastIndex.coerceAtLeast(0))
                            val rowState = rememberLazyListState(
                                initialFirstVisibleItemIndex = rememberedIdx,
                            )
                            val isRestoredShelf = restoreShelfIndex == shelfIdx
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.padding(horizontal = TvTokens.OverscanHorizontal),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (shelf.isShorts) {
                                        Icon(Icons.Filled.Whatshot, null, Modifier.size(22.dp), tint = colors.accent)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = shelf.title.ifBlank { tr("Recommended") },
                                        color = colors.textPrimary,
                                        fontSize = 21.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                val shelfVideos = shelf.items.filterIsInstance<VideoItem>()
                                LazyRow(
                                    state = rowState,
                                    contentPadding = PaddingValues(horizontal = TvTokens.OverscanHorizontal),
                                    horizontalArrangement = Arrangement.spacedBy(TvTokens.CardGap),
                                ) {
                                    itemsIndexed(shelf.items, key = { i, item -> "${item.key}_$i" }) { idx, item ->
                                        val attachRestore = isRestoredShelf && idx == rememberedIdx
                                        val restoreModifier = if (attachRestore) Modifier.focusRequester(restoreFocusRequester) else Modifier
                                        val cardModifier = if (idx == 0) {
                                            restoreModifier.focusProperties { left = railFocusRequester }
                                        } else restoreModifier
                                        when (item) {
                                            is VideoItem -> {
                                                val override = deArrowOverrides[item.id]
                                                val resolvedAvatar = item.channelAvatar
                                                    ?: remember(item.id, avatarTick) {
                                                        app.core.avatarCache.get(item.channelId, item.channelName, item.channelUrl)
                                                    }
                                                val branded = item.copy(
                                                    channelAvatar = resolvedAvatar,
                                                    deArrowTitle = if (settings.daTitles) override?.first else null,
                                                    deArrowThumbnail = if (settings.daThumbnails) override?.second else null,
                                                )
                                                val cardUi = branded.toCardUi(
                                                    strings = strings,
                                                    resumeProgress = maxOf(progressMap[item.id] ?: 0f, item.resumePercent),
                                                )
                                                if (shelf.isShorts || item.isShort) {
                                                    TvShortCard(
                                                        video = cardUi,
                                                        onFocused = { focusMemory.remember(shelfId, idx) },
                                                        onClick = { onOpenShort(branded, shelfVideos) },
                                                        modifier = cardModifier,
                                                    )
                                                } else {
                                                    TvVideoShelfCard(
                                                        video = cardUi,
                                                        width = 316.dp,
                                                        onFocused = { focusMemory.remember(shelfId, idx) },
                                                        onLongClick = { onOpenMenu(branded) },
                                                        onClick = { onPlayVideo(branded, shelfVideos) },
                                                        modifier = cardModifier,
                                                    )
                                                }
                                            }
                                            is ChannelItem -> TvChannelCard(
                                                channel = item.toCardUi(strings),
                                                onClick = { onOpenChannel(item.url, item.name) },
                                                modifier = cardModifier,
                                            )
                                            is PlaylistItem -> TvPlaylistCard(
                                                playlist = item.toCardUi(strings),
                                                onClick = { onOpenPlaylist(item.url, item.name) },
                                                modifier = cardModifier,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (feed?.continuation != null) {
                            item(key = "home_load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = ::loadMoreShelves)
                                            .background(colors.chipBg)
                                            .padding(horizontal = 28.dp, vertical = 12.dp),
                                    ) {
                                        Text(
                                            text = when {
                                                loadingMore -> tr("Loading…")
                                                failedContinuation != null -> tr("Try again")
                                                else -> tr("Load more shelves")
                                            },
                                            color = colors.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun buildFallbackShelves(
    items: List<ContentItem>,
    primaryTitle: String,
    moreTitle: String,
    shortsTitle: String,
): List<Shelf> {
    if (items.isEmpty()) return emptyList()
    val shorts = items.filter { it is VideoItem && it.isShort }
    val regular = items.filterNot { it is VideoItem && it.isShort }
    val shelves = mutableListOf<Shelf>()
    regular.chunked(8).forEachIndexed { idx, chunk ->
        val title = if (idx == 0) primaryTitle else moreTitle
        shelves += Shelf(title = title, items = chunk, isShorts = false)
    }
    if (shorts.isNotEmpty()) {
        val insertAt = minOf(1, shelves.size)
        shelves.add(insertAt, Shelf(title = shortsTitle, items = shorts, isShorts = true))
    }
    return shelves
}
