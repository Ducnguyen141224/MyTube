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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvAvatar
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
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val subs by app.core.db.subscriptions().all().collectAsState(initial = emptyList())
    val feedRows by app.core.db.feed().feed().collectAsState(initial = emptyList())

    var selectedChannelUrl by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    val avatarMap = remember(subs) { subs.associate { it.channelUrl to it.avatar } }
    val filteredVideos = remember(feedRows, selectedChannelUrl, avatarMap) {
        feedRows
            .filter { selectedChannelUrl == null || it.channelUrl == selectedChannelUrl }
            .map { it.toVideo(avatarMap[it.channelUrl]) }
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
                text = tr("Subscriptions ({0})", subs.size),
                color = colors.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = {
                        if (!refreshing) {
                            refreshing = true
                            scope.launch {
                                runCatching { app.core.feedRepository.refresh() }
                                refreshing = false
                            }
                        }
                    })
                    .background(colors.chipBg)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp), tint = colors.textPrimary)
                Spacer(Modifier.width(8.dp))
                Text(if (refreshing) tr("Refreshing…") else tr("Refresh"), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }

        Spacer(Modifier.height(16.dp))

        if (settings.incognito) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("Subscriptions are hidden while Incognito is on."), color = colors.textSecondary, fontSize = 18.sp)
            }
            return@Column
        }

        if (subs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No subscriptions yet"), color = colors.textSecondary, fontSize = 18.sp)
            }
            return@Column
        }

        // Horizontal subscribed channel strip with All filter chip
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
            items(subs, key = { it.channelUrl }) { sub ->
                val active = selectedChannelUrl == sub.channelUrl
                Row(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                            if (active) onOpenChannel(sub.channelUrl, sub.name) else selectedChannelUrl = sub.channelUrl
                        })
                        .background(if (active) colors.chipSelectedBg else colors.chipBg)
                        .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvAvatar(sub.avatar, 30.dp)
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

        if (filteredVideos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No videos from the last {0} days in your feed yet. Sign in or subscribe to some channels to fill this up.", 14), color = colors.textSecondary, fontSize = 16.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 276.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                itemsIndexed(filteredVideos, key = { _, v -> v.id }) { _, v ->
                    TvVideoShelfCard(v.toCardUi(strings), width = 286.dp, onClick = { onPlayVideo(v, filteredVideos) })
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
    val summaries by app.core.db.playlists().summaries().collectAsState(initial = emptyList())
    val savedPlaylists by app.core.db.playlists().saved().collectAsState(initial = emptyList())
    val history by app.core.db.history().all().collectAsState(initial = emptyList())
    val blocked by app.core.db.misc().blocked().collectAsState(initial = emptyList())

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
                        Text(tr("History"), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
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
                Text(tr("Playlists"), color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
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
                            playlist = com.mytube.tv.ui.components.TvCardPlaylist(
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
                                width = 286.dp,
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
                                playlist = com.mytube.tv.ui.components.TvCardPlaylist(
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
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val entries by app.core.db.history().all().collectAsState(initial = emptyList())
    val videos = remember(entries) { entries.map { it.toVideo() } }
    // A17: explicit confirmation before Clear All and confirmation/Undo before single delete
    var confirmClearAll by remember { mutableStateOf(false) }
    var pendingDeleteId by remember { mutableStateOf<com.mytube.tv.core.db.HistoryEntry?>(null) }
    var lastDeletedEntry by remember { mutableStateOf<com.mytube.tv.core.db.HistoryEntry?>(null) }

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
                Text(tr("History"), color = colors.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (entries.isNotEmpty()) {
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
            Spacer(Modifier.height(20.dp))
            if (entries.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("No watch history yet"), color = colors.textSecondary, fontSize = 18.sp)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 276.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    itemsIndexed(entries, key = { _, e -> e.videoId }) { _, entry ->
                        val frac = if (entry.durationSec > 0L) (entry.positionMs.toFloat() / (entry.durationSec * 1000f)).coerceIn(0f, 1f) else 0f
                        TvVideoShelfCard(
                            video = entry.toVideo().toCardUi(strings, resumeProgress = frac),
                            width = 286.dp,
                            onLongClick = { pendingDeleteId = entry },
                            onClick = { onPlayVideo(entry.toVideo(), videos) },
                        )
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
            com.mytube.tv.ui.components.TvConfirmDialog(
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
            com.mytube.tv.ui.components.TvConfirmDialog(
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
