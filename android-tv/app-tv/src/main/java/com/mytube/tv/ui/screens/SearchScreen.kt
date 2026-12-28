package com.mytube.tv.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Mic
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.SearchQuery
import com.mytube.tv.core.innertube.InnerTubeApiException
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.SearchFilters
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvChannelCard
import com.mytube.tv.ui.components.TvPlaylistCard
import com.mytube.tv.ui.components.TvSearchKeyboard
import com.mytube.tv.ui.components.TvShortCard
import com.mytube.tv.ui.components.TvSidePanel
import com.mytube.tv.ui.components.TvToggleRow
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.navigation.RequestTracker
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun SearchScreen(
    app: MyTubeApp,
    initialQuery: String = "",
    railFocusRequester: FocusRequester,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenShort: (VideoItem, List<VideoItem>) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val recentSearches by app.core.db.misc().searches().collectAsState(initial = emptyList())
    val avatarTick by app.core.avatarCache.updates.collectAsState()

    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var submittedQuery by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<List<ContentItem>>(emptyList()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var paginationError by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(SearchFilters()) }
    var showFilters by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // A06: cancel stale search/suggestion requests on clear or new search
    val searchTracker = remember { RequestTracker() }
    val suggestTracker = remember { RequestTracker() }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var paginationJob by remember { mutableStateOf<Job?>(null) }
    val firstKeyFocus = remember { FocusRequester() }
    val filterButtonFocus = remember { FocusRequester() }

    var voiceMessage by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    var lastFilters by remember { mutableStateOf<SearchFilters?>(null) }

    fun editQuery(value: String) {
        voiceMessage = null
        val unchanged = value.trim() == query.trim()
        query = value
        if (unchanged) return
        suggestions = emptyList()
        suggestTracker.invalidate()
        if (value.trim() == submittedQuery) return
        searchJob?.cancel()
        paginationJob?.cancel()
        searchTracker.invalidate()
        submittedQuery = ""
        results = emptyList()
        continuation = null
        loading = false
        loadingMore = false
        paginationError = false
        errorText = null
    }

    // A04: Back closes Search Filters panel before popping Search screen
    BackHandler(enabled = showFilters) {
        showFilters = false
    }

    fun saveQuery(term: String) {
        if (!settings.incognito && settings.saveSearchHistory) {
            scope.launch { runCatching { app.core.db.misc().addSearch(SearchQuery(term)) } }
        }
    }

    fun runSearch(term: String, appliedFilters: SearchFilters = filters, automatic: Boolean = false) {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return
        if (trimmed == submittedQuery && appliedFilters == lastFilters && errorText == null &&
            (loading || results.isNotEmpty())) {
            if (preview && !automatic) {
                preview = false
                suggestions = emptyList()
                if (!loading) saveQuery(trimmed)
            }
            return
        }
        preview = automatic
        lastFilters = appliedFilters
        searchJob?.cancel()
        paginationJob?.cancel()
        val token = searchTracker.nextToken()
        submittedQuery = trimmed
        if (!automatic) {
            suggestions = emptyList()
            suggestTracker.invalidate()
        }
        loading = true
        loadingMore = false
        paginationError = false
        errorText = null
        results = emptyList()
        continuation = null
        searchJob = scope.launch {
            try {
                val auth = app.core.account.tvAuth()
                val page = app.core.innerTube.search(trimmed, appliedFilters, auth)
                if (!searchTracker.isCurrent(token)) return@launch
                val contentFilter = app.core.currentContentFilter()
                results = page.items.filter { contentFilter.allows(it) }.sortedBy { it is VideoItem && it.isShort }
                continuation = page.continuation
                if (!preview) saveQuery(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (searchTracker.isCurrent(token)) {
                    val code = when (e) {
                        is InnerTubeApiException -> "HTTP ${e.status}"
                        is java.net.UnknownHostException -> "DNS"
                        is java.net.SocketTimeoutException -> "TIMEOUT"
                        is javax.net.ssl.SSLException -> "TLS"
                        is java.io.IOException -> "NETWORK"
                        else -> "SEARCH"
                    }
                    errorText = strings.get("Failed to load search results") + " ($code)"
                }
            } finally {
                if (searchTracker.isCurrent(token)) {
                    loading = false
                }
            }
        }
    }

    // A07: continuation pagination
    fun loadMore() {
        val next = continuation ?: return
        if (loadingMore || loading) return
        val token = searchTracker.nextToken()
        loadingMore = true
        paginationError = false
        paginationJob = scope.launch {
            try {
                val page = app.core.innerTube.searchMore(next, app.core.account.tvAuth())
                if (!searchTracker.isCurrent(token)) return@launch
                val contentFilter = app.core.currentContentFilter()
                val extra = page.items.filter { contentFilter.allows(it) }
                val existingKeys = results.map { it.key }.toHashSet()
                results = results + extra.filter { existingKeys.add(it.key) }
                continuation = page.continuation?.takeUnless { it == next }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (searchTracker.isCurrent(token)) paginationError = true
            } finally {
                if (searchTracker.isCurrent(token)) loadingMore = false
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull { it.isNotBlank() }?.trim()
            if (!spoken.isNullOrBlank()) {
                editQuery(spoken)
                runSearch(spoken)
            } else {
                voiceMessage = strings.get("Try again")
            }
        }
    }

    fun speak() {
        voiceMessage = null
        keyboardController?.hide()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (strings.isVietnamese) "vi-VN" else "en-US")
            putExtra(RecognizerIntent.EXTRA_PROMPT, strings.get("Speak your search"))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching { voiceLauncher.launch(intent) }.onFailure {
            voiceMessage = strings.get("Voice search is unavailable on this device")
        }
    }

    LaunchedEffect(query, submittedQuery, showFilters) {
        val term = query.trim()
        if (term.isEmpty() || term == submittedQuery || showFilters) return@LaunchedEffect
        delay(650)
        if (term == query.trim() && term != submittedQuery) runSearch(term, automatic = true)
    }

    // Debounced autocomplete suggestions with cancellation guard
    val suggestionTerm = if (preview || submittedQuery.isEmpty()) query.trim() else ""
    LaunchedEffect(suggestionTerm) {
        val trimmed = suggestionTerm
        val token = suggestTracker.nextToken()
        if (trimmed.length < 2) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(280L)
        val fetched = runCatching { app.core.innerTube.searchSuggestions(trimmed) }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }.distinct().take(8)
        if (suggestTracker.isCurrent(token)) {
            suggestions = fetched
        }
    }

    LaunchedEffect(results, preview) {
        val videos = results.filterIsInstance<VideoItem>()
        if (videos.isNotEmpty() && !preview) {
            app.core.avatarCache.prefetch(this, videos, maxLookups = 12)
        }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) runSearch(initialQuery)
        firstKeyFocus.requestFocus()
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                modifier = Modifier.width(328.dp).fillMaxHeight()
                    .verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(44.dp).tvFocusablePill(shape = CircleShape, onClick = ::speak)
                        .background(colors.surfaceElevated), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Mic, tr("Voice search"), Modifier.size(23.dp), tint = colors.textPrimary)
                    }
                // Direct IME-friendly text field for Vietnamese Telex / Bluetooth keyboards / Mobile TV remote
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(colors.surfaceElevated)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, tr("Search"), Modifier.size(20.dp), tint = colors.textSecondary)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = tr("Search YouTube…"),
                                color = colors.textTertiary,
                                fontSize = 15.sp,
                                maxLines = 1,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = ::editQuery,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                keyboardController?.hide()
                                firstKeyFocus.requestFocus()
                                runSearch(query)
                            }),
                            modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                                if (event.key != Key.Enter && event.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyUp) {
                                    keyboardController?.hide()
                                    firstKeyFocus.requestFocus()
                                    runSearch(query)
                                }
                                true
                            },
                        )
                    }
                }
                }
                voiceMessage?.let { Text(it, color = colors.textSecondary, fontSize = 14.sp) }
                Spacer(Modifier.height(16.dp))

                TvSearchKeyboard(
                    spaceLabel = tr("Space"),
                    backspaceLabel = tr("Backspace"),
                    clearLabel = tr("Clear search"),
                    searchLabel = tr("Search"),
                    voiceLabel = tr("Speak your search"),
                    voiceAvailable = false,
                    onChar = { ch -> editQuery(query + ch) },
                    onBackspace = { if (query.isNotEmpty()) editQuery(query.dropLast(1)) },
                    onClear = { editQuery("") },
                    onSearch = { runSearch(query) },
                    onVoice = ::speak,
                    entryFocus = firstKeyFocus,
                    leftFocus = railFocusRequester,
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .focusRequester(filterButtonFocus)
                        .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = { showFilters = true })
                        .background(if (filters.activeCount > 0) colors.accent.copy(alpha = 0.28f) else colors.chipBg)
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.FilterList, tr("Filters"), Modifier.size(18.dp), tint = colors.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (filters.activeCount > 0) "${tr("Filters")} (${filters.activeCount})" else tr("Filters"),
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // Right column: suggestions / recent searches + adaptive grid results + Load more
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = query.ifBlank { strings.get("Search") },
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                    maxLines = 1, modifier = Modifier.padding(bottom = 12.dp),
                )
                val chipList = when {
                    suggestions.isNotEmpty() -> suggestions
                    query.isBlank() && !settings.incognito && settings.saveSearchHistory ->
                        recentSearches.map { it.query }.distinct().take(10)
                    else -> emptyList()
                }
                if (chipList.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(chipList, key = { it }) { item ->
                            Row(
                                modifier = Modifier
                                    .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = {
                                        firstKeyFocus.requestFocus()
                                        editQuery(item)
                                        runSearch(item)
                                    })
                                    .background(colors.chipBg)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (suggestions.isEmpty()) {
                                    Icon(Icons.Filled.History, null, Modifier.size(15.dp), tint = colors.textSecondary)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(item, color = colors.textPrimary, fontSize = 14.sp, maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("Loading…"), color = colors.textSecondary, fontSize = 18.sp)
                    }
                    errorText != null -> Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(errorText.orEmpty(), color = colors.textPrimary, fontSize = 17.sp)
                        Spacer(Modifier.height(12.dp))
                        Box(
                            modifier = Modifier
                                .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { runSearch(submittedQuery) })
                                .background(colors.chipSelectedBg)
                                .padding(horizontal = 22.dp, vertical = 10.dp),
                        ) {
                            Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    results.isEmpty() && continuation == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = when {
                                query.isBlank() -> tr("Type to search videos, channels, or playlists")
                                submittedQuery.isBlank() -> tr("Loading…")
                                else -> tr("No results found")
                            },
                            color = colors.textSecondary,
                            fontSize = 17.sp,
                        )
                    }
                    else -> {
                        val videoList = remember(results) { results.filterIsInstance<VideoItem>() }
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 260.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                            contentPadding = PaddingValues(bottom = 32.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(results, key = { idx, item -> "${item.key}_$idx" }) { _, item ->
                                when (item) {
                                    is VideoItem -> if (item.isShort) {
                                        TvShortCard(item.toCardUi(strings), width = 180.dp, onClick = { onOpenShort(item, videoList) })
                                    } else {
                                        val resolved = remember(item.id, item.channelAvatar, avatarTick) {
                                            if (!item.channelAvatar.isNullOrBlank()) item
                                            else item.copy(channelAvatar = app.core.avatarCache.get(item.channelId, item.channelName, item.channelUrl))
                                        }
                                        TvVideoShelfCard(resolved.toCardUi(strings), width = 252.dp, onClick = { onPlayVideo(resolved, videoList) })
                                    }
                                    is ChannelItem -> TvChannelCard(item.toCardUi(strings), width = 260.dp, onClick = { onOpenChannel(item.url, item.name) })
                                    is PlaylistItem -> TvPlaylistCard(item.toCardUi(strings), width = 276.dp, onClick = { onOpenPlaylist(item.url, item.name) })
                                }
                            }
                            if (continuation != null) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "search_load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadMore)
                                                .background(colors.chipBg)
                                                .padding(horizontal = 28.dp, vertical = 12.dp),
                                        ) {
                                            Text(
                                                text = when {
                                                    loadingMore -> tr("Loading…")
                                                    paginationError -> tr("Try again")
                                                    else -> tr("Load more")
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

        // Right-side Search Filters panel (focus restore on close)
        TvSidePanel(
            visible = showFilters,
            title = tr("Filters"),
            closeContentDescription = tr("Close"),
            returnFocusRequester = filterButtonFocus,
            onClose = { showFilters = false },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TvToggleRow(tr("Live"), checked = filters.live, onToggle = { filters = filters.copy(live = !filters.live) })
                TvToggleRow("4K", checked = filters.fourK, onToggle = { filters = filters.copy(fourK = !filters.fourK) })
                TvToggleRow(tr("HDR"), checked = filters.hdr, onToggle = { filters = filters.copy(hdr = !filters.hdr) })
                TvToggleRow(tr("Captions"), checked = filters.subtitles, onToggle = { filters = filters.copy(subtitles = !filters.subtitles) })
                TvToggleRow(tr("Creative Commons"), checked = filters.creativeCommons, onToggle = { filters = filters.copy(creativeCommons = !filters.creativeCommons) })
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusablePill(shape = RoundedCornerShape(14.dp), onClick = {
                            showFilters = false
                            runSearch(query, filters)
                        })
                        .background(colors.accent)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("Done"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusablePill(shape = RoundedCornerShape(14.dp), onClick = {
                            filters = SearchFilters()
                            showFilters = false
                            runSearch(query, SearchFilters())
                        })
                        .background(colors.chipBg)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("Reset"), color = colors.textPrimary, fontSize = 15.sp)
                }
            }
        }
    }
}
