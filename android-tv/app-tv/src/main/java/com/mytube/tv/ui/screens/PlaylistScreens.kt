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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.SavedPlaylist
import com.mytube.tv.core.model.PlaylistDetails
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun PlaylistScreen(
    app: MyTubeApp,
    playlistUrl: String,
    initialTitle: String,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val saved by app.core.db.playlists().isSaved(playlistUrl).collectAsState(initial = false)
    val avatarTick by app.core.avatarCache.updates.collectAsState()
    var details by remember(playlistUrl) { mutableStateOf<PlaylistDetails?>(null) }
    var continuation by remember(playlistUrl) { mutableStateOf<String?>(null) }
    var loadingMore by remember(playlistUrl) { mutableStateOf(false) }
    var loading by remember(playlistUrl) { mutableStateOf(true) }
    var errorText by remember(playlistUrl) { mutableStateOf<String?>(null) }

    fun loadPlaylist() {
        loading = true
        errorText = null
        scope.launch {
            try {
                val res = app.core.innerTube.browsePlaylist(playlistUrl)
                details = res
                continuation = res.continuation
            } catch (e: Exception) {
                errorText = e.message ?: strings.get("Failed to load playlist")
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(playlistUrl) { loadPlaylist() }

    // A07: continuation pagination for large playlists
    fun loadMore() {
        val next = continuation ?: return
        val cur = details ?: return
        if (loadingMore) return
        loadingMore = true
        scope.launch {
            runCatching { app.core.innerTube.browsePlaylist(playlistUrl, continuation = next) }
                .onSuccess { page ->
                    val merged = (cur.items + page.items).distinctBy { it.id }
                    details = cur.copy(items = merged, continuation = page.continuation)
                    continuation = page.continuation
                }
            loadingMore = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
    ) {
        val d = details
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = d?.name?.ifBlank { initialTitle } ?: initialTitle,
                    color = colors.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                val meta = buildString {
                    if (!d?.uploader.isNullOrBlank()) append(d!!.uploader)
                    if (d != null && d.items.isNotEmpty()) {
                        if (isNotEmpty()) append(" • ")
                        append("${d.items.size}")
                        if (continuation != null && d.count > d.items.size) append(" / ${d.count}")
                        append(" ${tr("Videos")}")
                    }
                }
                if (meta.isNotBlank()) {
                    Text(meta, color = colors.textSecondary, fontSize = 15.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (d != null && d.items.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                                onPlayVideo(d.items.first(), d.items)
                            })
                            .background(colors.chipSelectedBg)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = colors.chipSelectedFg)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("Play all"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                            val info = details ?: return@tvFocusablePill
                            scope.launch {
                                if (saved) app.core.db.playlists().unsave(info.url)
                                else app.core.db.playlists().save(
                                    SavedPlaylist(info.url, info.name, info.thumbnail, info.uploader, info.count),
                                )
                            }
                        })
                        .background(if (saved) colors.accent.copy(alpha = 0.28f) else colors.chipBg)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (saved) tr("Saved") else tr("Save"),
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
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
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadPlaylist)
                        .background(colors.chipSelectedBg)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                ) {
                    Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            d == null || d.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No videos in this playlist yet"), color = colors.textSecondary, fontSize = 17.sp)
            }
            else -> {
                LaunchedEffect(d.items) {
                    if (d.items.isNotEmpty()) {
                        app.core.avatarCache.prefetch(scope, d.items, maxLookups = 16)
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 248.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    itemsIndexed(d.items, key = { i, v -> "${v.id}_$i" }) { _, v ->
                        val resolved = remember(v.id, v.channelAvatar, avatarTick) {
                            if (!v.channelAvatar.isNullOrBlank()) v
                            else v.copy(channelAvatar = app.core.avatarCache.get(v.channelId, v.channelName, v.channelUrl))
                        }
                        TvVideoShelfCard(resolved.toCardUi(strings), width = 252.dp, onClick = { onPlayVideo(resolved, d.items) })
                    }
                    if (continuation != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "playlist_load_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadMore)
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
}

@UnstableApi
@Composable
fun LocalPlaylistScreen(
    app: MyTubeApp,
    playlistId: Long,
    initialTitle: String,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val rows by app.core.db.playlists().videos(playlistId).collectAsState(initial = emptyList())
    val videos = remember(rows) { rows.map { it.toVideo() } }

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
            Text(initialTitle, color = colors.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            if (videos.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = { onPlayVideo(videos.first(), videos) })
                        .background(colors.chipSelectedBg)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = colors.chipSelectedFg)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Play all"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (videos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No videos in this playlist yet"), color = colors.textSecondary, fontSize = 17.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 248.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                itemsIndexed(videos, key = { _, v -> v.id }) { _, v ->
                    TvVideoShelfCard(
                        video = v.toCardUi(strings),
                        width = 252.dp,
                        onLongClick = {
                            scope.launch { app.core.db.playlists().removeVideo(playlistId, v.id) }
                        },
                        onClick = { onPlayVideo(v, videos) },
                    )
                }
            }
        }
    }
}
