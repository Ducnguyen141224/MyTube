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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.HistoryEntry
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvAvatar
import com.mytube.tv.ui.components.TvCardPlaylist
import com.mytube.tv.ui.components.TvConfirmDialog
import com.mytube.tv.ui.components.TvPlaylistCard
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun SubscriptionsScreen(
    app: MyTubeApp,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenAccount: () -> Unit = {},
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val account by app.core.account.account.collectAsState()
    val avatarTick by app.core.avatarCache.updates.collectAsState()
    val localSubs by app.core.db.subscriptions().all().collectAsState(initial = emptyList())
    val feedRows by app.core.db.feed().feed().collectAsState(initial = emptyList())
    val historyRows by app.core.db.history().all().collectAsState(initial = emptyList())
    val progressMap = remember(historyRows) {
        historyRows.associate { row ->
            val frac = if (row.durationSec > 0L) (row.positionMs.toFloat() / (row.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
            row.videoId to frac
        }
    }

    var remoteChannels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var remoteVideos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var remoteContinuation by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var selectedChannelUrl by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var autoRefreshedOnce by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    fun refreshSubscriptions() {
        if (refreshing) return
        refreshing = true
        errorText = null
        remoteContinuation = null
        scope.launch {
            try {
                if (app.core.account.signedIn) {
                    val ch = runCatching { app.core.account.subscribedChannels() }.getOrDefault(emptyList())
                    if (ch.isNotEmpty()) remoteChannels = ch
                    val feedPage = app.core.account.subscriptionsFeed(continuation = null)
                    remoteVideos = feedPage.items
                    remoteContinuation = feedPage.continuation
                } else {
                    app.core.feedRepository.refresh()
                }
            } catch (e: Exception) {
                errorText = e.message
            } finally {
                refreshing = false
            }
        }
    }

    fun loadMoreSubscriptions() {
        val next = remoteContinuation ?: return
        if (loadingMore || refreshing || !app.core.account.signedIn) return
        loadingMore = true
        scope.launch {
            runCatching { app.core.account.subscriptionsFeed(continuation = next) }
                .onSuccess { page ->
                    val existing = remoteVideos.map { it.id }.toHashSet()
                    remoteVideos = remoteVideos + page.items.filter { existing.add(it.id) }
                    remoteContinuation = page.continuation?.takeIf { it != next }
                }
            loadingMore = false
        }
    }

    // Load live account feed when signed in; auto-refresh local RSS once when signed out & cache empty
    LaunchedEffect(account, settings.incognito) {
        if (account == null) {
            remoteChannels = emptyList()
            remoteVideos = emptyList()
            remoteContinuation = null
        }
        if (settings.incognito) return@LaunchedEffect
        if (account != null) {
            refreshSubscriptions()
        } else if (!autoRefreshedOnce && localSubs.isNotEmpty() && feedRows.isEmpty()) {
            autoRefreshedOnce = true
            refreshSubscriptions()
        }
    }

    val mergedChannels = remember(remoteChannels, localSubs) {
        val byUrl = LinkedHashMap<String, ChannelItem>()
        for (c in remoteChannels) byUrl[c.url] = c
        for (s in localSubs) {
            val existing = byUrl[s.channelUrl]
            if (existing == null) {
                byUrl[s.channelUrl] = ChannelItem(s.channelUrl, s.channelId, s.name, s.avatar)
            } else if (existing.avatar.isNullOrBlank() && !s.avatar.isNullOrBlank()) {
                byUrl[s.channelUrl] = existing.copy(avatar = s.avatar)
            }
        }
        byUrl.values.toList()
    }

    val avatarByUrl = remember(mergedChannels) { mergedChannels.associate { it.url to it.avatar } }
    val avatarByName = remember(mergedChannels) { mergedChannels.associate { it.name.lowercase() to it.avatar } }

    val allVideos = remember(remoteVideos, feedRows, avatarByUrl, avatarByName, account, avatarTick) {
        val source = if (account != null && remoteVideos.isNotEmpty()) {
            remoteVideos.map { v ->
                if (!v.channelAvatar.isNullOrBlank()) v
                else v.copy(
                    channelAvatar = avatarByUrl[v.channelUrl]
                        ?: avatarByName[v.channelName.lowercase()]
                        ?: app.core.avatarCache.get(v.channelId, v.channelName, v.channelUrl),
                )
            }
        } else {
            feedRows.map { it.toVideo(avatarByUrl[it.channelUrl]) }
        }
        source
    }

    LaunchedEffect(allVideos) {
        if (allVideos.isNotEmpty()) {
            app.core.avatarCache.prefetch(scope, allVideos, maxLookups = 20)
        }
    }

    val filteredVideos = remember(allVideos, selectedChannelUrl, mergedChannels) {
        val target = selectedChannelUrl ?: return@remember allVideos
        val targetName = mergedChannels.firstOrNull { it.url == target }?.name
        allVideos.filter { v ->
            v.channelUrl == target || (!targetName.isNullOrBlank() && v.channelName.equals(targetName, ignoreCase = true))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("Subscriptions ({0})", mergedChannels.size),
                color = colors.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::refreshSubscriptions)
                    .background(colors.chipBg)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp), tint = colors.textPrimary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (refreshing) tr("Refreshing…") else tr("Refresh"),
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (settings.incognito) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("Subscriptions are hidden while Incognito is on."), color = colors.textSecondary, fontSize = 18.sp)
            }
            return@Column
        }

        if (mergedChannels.isEmpty() && allVideos.isEmpty() && !refreshing) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Subscriptions, null, Modifier.size(56.dp), tint = colors.textSecondary)
                Spacer(Modifier.height(14.dp))
                Text(
                    text = if (account == null) tr("Sign in to view your YouTube subscriptions") else tr("No subscriptions yet"),
                    color = colors.textSecondary,
                    fontSize = 18.sp,
                )
                if (account == null) {
                    Spacer(Modifier.height(20.dp))
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = onOpenAccount)
                            .background(colors.accent)
                            .padding(horizontal = 26.dp, vertical = 12.dp),
                    ) {
                        Text(tr("Sign in now"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            return@Column
        }

        // Horizontal subscribed channel strip with All filter chip
        if (mergedChannels.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "all_subs") {
                    val active = selectedChannelUrl == null
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = { selectedChannelUrl = null })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text(
                            tr("All channels"),
                            color = if (active) colors.chipSelectedFg else colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
                items(mergedChannels, key = { it.url }) { sub ->
                    val active = selectedChannelUrl == sub.url
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                                if (active) onOpenChannel(sub.url, sub.name) else selectedChannelUrl = sub.url
                            })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvAvatar(url = sub.avatar, size = 30.dp, name = sub.name)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = sub.name,
                            color = if (active) colors.chipSelectedFg else colors.textPrimary,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }

        when {
            refreshing && filteredVideos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("Loading subscriptions…"), color = colors.textSecondary, fontSize = 17.sp)
            }
            errorText != null && filteredVideos.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(errorText.orEmpty(), color = colors.textPrimary, fontSize = 17.sp)
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::refreshSubscriptions)
                        .background(colors.chipSelectedBg)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                ) {
                    Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            filteredVideos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    tr("No videos from the last {0} days in your feed yet. Sign in or subscribe to some channels to fill this up.", 14),
                    color = colors.textSecondary,
                    fontSize = 16.sp,
                )
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 248.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                itemsIndexed(filteredVideos, key = { i, v -> "${v.id}_$i" }) { _, v ->
                    TvVideoShelfCard(
                        video = v.toCardUi(strings, resumeProgress = maxOf(progressMap[v.id] ?: 0f, v.resumePercent)),
                        width = 252.dp,
                        onClick = { onPlayVideo(v, filteredVideos) },
                    )
                }
                if (account != null && remoteContinuation != null) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "subs_load_more") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadMoreSubscriptions)
                                    .background(colors.chipBg)
                                    .padding(horizontal = 28.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = if (loadingMore) tr("Loading…") else tr("Load more"),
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

@UnstableApi
@Composable
fun LibraryScreen(
    app: MyTubeApp,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenLocalPlaylist: (Long, String) -> Unit,
    onOpenRemotePlaylist: (String, String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLanCast: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val account by app.core.account.account.collectAsState()
    val summaries by app.core.db.playlists().summaries().collectAsState(initial = emptyList())
    val savedPlaylists by app.core.db.playlists().saved().collectAsState(initial = emptyList())
    val history by app.core.db.history().all().collectAsState(initial = emptyList())
    val blocked by app.core.db.misc().blocked().collectAsState(initial = emptyList())

    var accountPlaylists by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }

    LaunchedEffect(account, settings.incognito) {
        if (settings.incognito || account == null) {
            accountPlaylists = emptyList()
            return@LaunchedEffect
        }
        runCatching {
            accountPlaylists = app.core.account.playlists().distinctBy { it.id }
        }
    }

    if (settings.incognito) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(tr("Playlists and history are hidden while Incognito is on."), color = colors.textSecondary, fontSize = 18.sp)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item(key = "library_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Library"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = onOpenHistory)
                            .background(colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.History, null, Modifier.size(18.dp), tint = colors.textPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Watched videos"), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = onOpenLanCast)
                            .background(colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Cast, null, Modifier.size(18.dp), tint = colors.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("LAN Cast"), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Local playlists (Watch Later, Liked, Favorites, Custom)
        item(key = "local_playlists") {
            Column {
                Text(tr("Local playlists"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(summaries, key = { it.id }) { summary ->
                        val displayName = when (summary.id) {
                            AppDatabase.WATCH_LATER -> tr("Watch later")
                            AppDatabase.LIKED -> tr("Liked videos")
                            AppDatabase.FAVORITES -> tr("Favorites")
                            else -> summary.name
                        }
                        TvPlaylistCard(
                            playlist = TvCardPlaylist(
                                url = "local://${summary.id}",
                                title = displayName,
                                uploader = tr("On this device"),
                                thumbnailUrl = summary.thumbnail,
                                count = summary.count.toLong(),
                                metaText = "${summary.count} ${tr("Videos")}",
                            ),
                            onClick = { onOpenLocalPlaylist(summary.id, displayName) },
                        )
                    }
                }
            }
        }

        // Remote YouTube account playlists when signed in
        if (accountPlaylists.isNotEmpty()) {
            item(key = "account_playlists") {
                Column {
                    Text(tr("YouTube playlists"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(accountPlaylists, key = { it.url }) { p ->
                            TvPlaylistCard(
                                playlist = p.toCardUi(strings),
                                onClick = { onOpenRemotePlaylist(p.url, p.name) },
                            )
                        }
                    }
                }
            }
        }

        // Recent Watch History strip
        if (history.isNotEmpty()) {
            item(key = "recent_history") {
                val recentVideos = history.take(15).map { it.toVideo() }
                Column {
                    Text(tr("History"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(history.take(15), key = { it.videoId }) { entry ->
                            val frac = if (entry.durationSec > 0L) (entry.positionMs.toFloat() / (entry.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
                            TvVideoShelfCard(
                                video = entry.toVideo().toCardUi(strings, resumeProgress = frac),
                                width = 296.dp,
                                onClick = { onPlayVideo(entry.toVideo(), recentVideos) },
                            )
                        }
                    }
                }
            }
        }

        // Saved YouTube playlists
        if (savedPlaylists.isNotEmpty()) {
            item(key = "saved_playlists") {
                Column {
                    Text(tr("Saved playlists"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(savedPlaylists, key = { it.url }) { p ->
                            TvPlaylistCard(
                                playlist = TvCardPlaylist(
                                    url = p.url,
                                    title = p.name,
                                    uploader = p.uploader,
                                    thumbnailUrl = p.thumbnail,
                                    count = p.count,
                                    metaText = p.uploader,
                                ),
                                onClick = { onOpenRemotePlaylist(p.url, p.name) },
                            )
                        }
                    }
                }
            }
        }

        // Blocked channels list (one-click unblock)
        if (blocked.isNotEmpty()) {
            item(key = "blocked_channels") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Block, null, Modifier.size(20.dp), tint = colors.textSecondary)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Blocked channels"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    }
                    blocked.forEach { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .tvFocusablePill(shape = RoundedCornerShape(12.dp), onClick = {
                                    scope.launch { app.core.db.misc().unblock(c.url) }
                                })
                                .background(colors.surfaceElevated)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(c.name, color = colors.textPrimary, fontSize = 15.sp)
                            Text(tr("Remove"), color = colors.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun HistoryScreen(
    app: MyTubeApp,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenAccount: () -> Unit = {},
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val account by app.core.account.account.collectAsState()
    val avatarTick by app.core.avatarCache.updates.collectAsState()
    val entries by app.core.db.history().all().collectAsState(initial = emptyList())
    val localVideos = remember(entries) { entries.map { it.toVideo() } }
    val progressMap = remember(entries) {
        entries.associate { row ->
            val frac = if (row.durationSec > 0L) (row.positionMs.toFloat() / (row.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
            row.videoId to frac
        }
    }

    // Tab 0 = Account history (default when signed in), Tab 1 = On this device
    var selectedTab by remember(account != null) { mutableIntStateOf(if (account != null) 0 else 1) }
    var accountVideos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var accountContinuation by remember { mutableStateOf<String?>(null) }
    var accountLoadingMore by remember { mutableStateOf(false) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }

    var confirmClearAll by remember { mutableStateOf(false) }
    var pendingDeleteId by remember { mutableStateOf<HistoryEntry?>(null) }
    var lastDeletedEntry by remember { mutableStateOf<HistoryEntry?>(null) }

    fun loadAccountHistory() {
        if (accountLoading || account == null) return
        accountLoading = true
        accountError = null
        accountContinuation = null
        scope.launch {
            try {
                val page = app.core.account.watchHistoryPage(continuation = null, limit = 50)
                accountVideos = page.items
                accountContinuation = page.continuation
            } catch (e: Exception) {
                accountError = e.message ?: strings.get("Failed to load home feed")
            } finally {
                accountLoading = false
            }
        }
    }

    fun loadMoreAccountHistory() {
        val next = accountContinuation ?: return
        if (accountLoadingMore || accountLoading || account == null) return
        accountLoadingMore = true
        scope.launch {
            runCatching { app.core.account.watchHistoryPage(continuation = next, limit = 50) }
                .onSuccess { page ->
                    val existing = accountVideos.map { it.id }.toHashSet()
                    accountVideos = accountVideos + page.items.filter { existing.add(it.id) }
                    accountContinuation = page.continuation?.takeIf { it != next }
                }
            accountLoadingMore = false
        }
    }

    LaunchedEffect(accountVideos) {
        if (accountVideos.isNotEmpty()) {
            app.core.avatarCache.prefetch(scope, accountVideos, maxLookups = 20)
        }
    }

    LaunchedEffect(account, selectedTab) {
        if (account == null) {
            accountVideos = emptyList()
            accountContinuation = null
            accountError = null
        } else if (selectedTab == 0 && accountVideos.isEmpty()) {
            loadAccountHistory()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(tr("Watched videos"), color = colors.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (selectedTab == 0 && account != null) {
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadAccountHistory)
                            .background(colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp), tint = colors.textPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (accountLoading) tr("Refreshing history…") else tr("Sync from account"),
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else if (selectedTab == 1 && entries.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { confirmClearAll = true })
                            .background(colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = Color(0xFFFF6B6B))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Clear watch history"), color = colors.textPrimary, fontSize = 14.sp)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 2-tab pill switcher: Account history | On this device
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val tabs = listOf(tr("Account history"), tr("On this device"))
                tabs.forEachIndexed { idx, label ->
                    val active = idx == selectedTab
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = { selectedTab = idx })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (active) colors.chipSelectedFg else colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            if (selectedTab == 0) {
                when {
                    account == null -> Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Filled.AccountCircle, null, Modifier.size(56.dp), tint = colors.textSecondary)
                        Spacer(Modifier.height(14.dp))
                        Text(tr("Sign in to view your YouTube account watch history"), color = colors.textSecondary, fontSize = 18.sp)
                        Spacer(Modifier.height(20.dp))
                        Box(
                            modifier = Modifier
                                .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = onOpenAccount)
                                .background(colors.accent)
                                .padding(horizontal = 26.dp, vertical = 12.dp),
                        ) {
                            Text(tr("Sign in now"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    accountLoading && accountVideos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("Refreshing history…"), color = colors.textSecondary, fontSize = 17.sp)
                    }
                    accountError != null && accountVideos.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(accountError.orEmpty(), color = colors.textPrimary, fontSize = 17.sp)
                        Spacer(Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadAccountHistory)
                                .background(colors.chipSelectedBg)
                                .padding(horizontal = 24.dp, vertical = 10.dp),
                        ) {
                            Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    accountVideos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("No account watch history found"), color = colors.textSecondary, fontSize = 18.sp)
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 248.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        itemsIndexed(accountVideos, key = { i, v -> "${v.id}_$i" }) { _, v ->
                            val resolved = remember(v.id, v.channelAvatar, avatarTick) {
                                if (!v.channelAvatar.isNullOrBlank()) v
                                else v.copy(channelAvatar = app.core.avatarCache.get(v.channelId, v.channelName, v.channelUrl))
                            }
                            TvVideoShelfCard(
                                video = resolved.toCardUi(strings, resumeProgress = maxOf(progressMap[v.id] ?: 0f, v.resumePercent)),
                                width = 252.dp,
                                onClick = { onPlayVideo(resolved, accountVideos) },
                            )
                        }
                        if (accountContinuation != null) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "history_load_more") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadMoreAccountHistory)
                                            .background(colors.chipBg)
                                            .padding(horizontal = 28.dp, vertical = 12.dp),
                                    ) {
                                        Text(
                                            text = if (accountLoadingMore) tr("Loading…") else tr("Load more"),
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
            } else {
                if (entries.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(tr("No watch history yet"), color = colors.textSecondary, fontSize = 18.sp)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 248.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                    ) {
                        itemsIndexed(entries, key = { _, e -> e.videoId }) { _, entry ->
                            val frac = progressMap[entry.videoId] ?: 0f
                            TvVideoShelfCard(
                                video = entry.toVideo().toCardUi(strings, resumeProgress = frac),
                                width = 252.dp,
                                onLongClick = { pendingDeleteId = entry },
                                onClick = { onPlayVideo(entry.toVideo(), localVideos) },
                            )
                        }
                    }
                }
            }
        }

        // Undo bar for deleted individual history item
        lastDeletedEntry?.let { deleted ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 32.dp)
                    .background(Color(0xEE212121), RoundedCornerShape(24.dp))
                    .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr("Removed from watch history"), color = Color.White, fontSize = 14.sp)
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(18.dp), onClick = {
                            scope.launch { app.core.db.history().upsert(deleted) }
                            lastDeletedEntry = null
                        })
                        .background(colors.accent)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(tr("Undo"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (confirmClearAll) {
            TvConfirmDialog(
                title = tr("Confirm clear history"),
                message = tr("All watch history on this device and resume positions will be deleted."),
                confirmLabel = tr("Clear watch history"),
                cancelLabel = tr("Cancel"),
                destructive = true,
                onConfirm = {
                    confirmClearAll = false
                    lastDeletedEntry = null
                    scope.launch { app.core.db.history().clear() }
                },
                onDismiss = { confirmClearAll = false },
            )
        }

        pendingDeleteId?.let { target ->
            TvConfirmDialog(
                title = tr("Remove this video from history?"),
                message = target.title,
                confirmLabel = tr("Remove"),
                cancelLabel = tr("Cancel"),
                destructive = true,
                onConfirm = {
                    pendingDeleteId = null
                    lastDeletedEntry = target
                    scope.launch { app.core.db.history().delete(target.videoId) }
                },
                onDismiss = { pendingDeleteId = null },
            )
        }
    }
}
