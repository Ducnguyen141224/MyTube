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
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun HomeScreen(
    app: MyTubeApp,
    focusMemory: FocusMemory,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenShort: (VideoItem, List<VideoItem>) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
    onOpenMenu: (VideoItem) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val settings by app.core.settings.settings.collectAsState()
    val progressRows by app.core.db.history().progress().collectAsState(initial = emptyList())
    val progressMap = remember(progressRows) {
        progressRows.associate { row ->
            val frac = if (row.durationSec > 0L) (row.positionMs.toFloat() / (row.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
            row.videoId to frac
        }
    }

    var feed by remember { mutableStateOf<HomeFeed?>(null) }
    var chips by remember { mutableStateOf<List<ChipItem>>(emptyList()) }
    var selectedChipIndex by remember { mutableIntStateOf(0) }
    var activeChipToken by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val deArrowOverrides = remember { mutableStateMapOf<String, Pair<String?, String?>>() }
    val scope = rememberCoroutineScope()

    // A06: monotonic tracker + cancellable Job prevents fast chip switches from showing stale results
    val requestTracker = remember { RequestTracker() }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    // A05: restore last focused card + shelf position when returning from Watch
    val restoreFocusRequester = remember { FocusRequester() }
    val verticalListState = rememberLazyListState()
    var restoredOnce by remember { mutableStateOf(false) }

    fun loadHome(chipToken: String?) {
        activeChipToken = chipToken
        loadJob?.cancel()
        val token = requestTracker.nextToken()
        loadJob = scope.launch {
            loading = true
            errorText = null
            try {
                val auth = app.core.account.tvAuth()
                val result = if (auth != null || chipToken != null) {
                    app.core.innerTube.browseHome(chipToken = chipToken, auth = auth)
                } else {
                    val browse = runCatching { app.core.innerTube.browseHome(auth = null) }.getOrNull()
                    val personal = runCatching { app.core.personalFeed.first() }.getOrDefault(emptyList())
                    if (browse != null && personal.isNotEmpty()) {
                        browse.copy(
                            shelves = listOf(Shelf(strings.get("Home"), personal)) + browse.shelves,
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
                    buildFallbackShelves(filteredItems, strings.get("Home"), strings.get("Shorts"))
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

    LaunchedEffect(settings.language, settings.region, settings.incognito) {
        selectedChipIndex = 0
        loadHome(null)
    }

    // Restore focus to remembered shelf/card after feed mounts (Home -> Watch -> Back)
    LaunchedEffect(feed, loading) {
        val f = feed ?: return@LaunchedEffect
        if (loading || restoredOnce) return@LaunchedEffect
        val targetShelfId = focusMemory.lastShelfId ?: return@LaunchedEffect
        val shelfIdx = f.shelves.indexOfFirst { idxMatch ->
            val i = f.shelves.indexOf(idxMatch)
            "home_${i}_${idxMatch.title}" == targetShelfId
        }
        if (shelfIdx >= 0) {
            restoredOnce = true
            verticalListState.scrollToItem(shelfIdx)
            runCatching { restoreFocusRequester.requestFocus() }
        }
    }

    // Apply DeArrow lazily to visible video cards when enabled
    LaunchedEffect(feed, settings.daTitles, settings.daThumbnails) {
        if (!settings.daTitles && !settings.daThumbnails) return@LaunchedEffect
        val videos = feed?.shelves?.flatMap { it.items }?.filterIsInstance<VideoItem>()?.take(24).orEmpty()
        for (v in videos) {
            if (deArrowOverrides.containsKey(v.id)) continue
            scope.launch {
                val b = runCatching { app.core.deArrow.branding(v.id, settings.daServer, settings.daThumbServer) }.getOrNull()
                if (b != null) {
                    deArrowOverrides[v.id] = b.title to b.thumbnailUrl
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = TvTokens.OverscanVertical),
    ) {
        // Topic chips row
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
                            .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = {
                                selectedChipIndex = idx
                                loadHome(if (idx == 0) null else chip.token)
                            })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = chip.label,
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
                            repeat(4) { TvSkeletonCard(width = 310.dp) }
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
                            // A06: Retry re-requests the currently active chip, NOT default Home
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = { loadHome(activeChipToken) })
                            .background(colors.chipSelectedBg)
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            else -> {
                val shelves = feed?.shelves.orEmpty()
                if (shelves.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("No videos"), color = colors.textSecondary, fontSize = 18.sp)
                    }
                } else {
                    LazyColumn(
                        state = verticalListState,
                        contentPadding = PaddingValues(bottom = TvTokens.OverscanVertical + 24.dp),
                        verticalArrangement = Arrangement.spacedBy(TvTokens.ShelfSpacing),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(shelves, key = { idx, s -> "${s.title}_$idx" }) { shelfIdx, shelf ->
                            val shelfId = "home_${shelfIdx}_${shelf.title}"
                            val rememberedIdx = focusMemory.get(shelfId, 0)
                            val rowState = rememberLazyListState(
                                initialFirstVisibleItemIndex = rememberedIdx.coerceIn(0, (shelf.items.size - 1).coerceAtLeast(0)),
                            )
                            val isRestoredShelf = focusMemory.lastShelfId == shelfId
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
                                        text = shelf.title.ifBlank { tr("Home") },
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
                                        val cardModifier = if (attachRestore) Modifier.focusRequester(restoreFocusRequester) else Modifier
                                        when (item) {
                                            is VideoItem -> {
                                                val override = deArrowOverrides[item.id]
                                                val branded = item.copy(
                                                    deArrowTitle = if (settings.daTitles) override?.first else null,
                                                    deArrowThumbnail = if (settings.daThumbnails) override?.second else null,
                                                )
                                                val cardUi = branded.toCardUi(
                                                    strings = strings,
                                                    resumeProgress = progressMap[item.id] ?: 0f,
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
                                                        width = 310.dp,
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
                    }
                }
            }
        }
    }
}

private fun buildFallbackShelves(
    items: List<ContentItem>,
    homeTitle: String,
    shortsTitle: String,
): List<Shelf> {
    if (items.isEmpty()) return emptyList()
    val shorts = items.filter { it is VideoItem && it.isShort }
    val regular = items.filterNot { it is VideoItem && it.isShort }
    val shelves = mutableListOf<Shelf>()
    regular.chunked(8).forEachIndexed { idx, chunk ->
        val title = if (idx == 0) homeTitle else ""
        shelves += Shelf(title = title, items = chunk, isShorts = false)
    }
    if (shorts.isNotEmpty()) {
        val insertAt = minOf(1, shelves.size)
        shelves.add(insertAt, Shelf(title = shortsTitle, items = shorts, isShorts = true))
    }
    return shelves
}
