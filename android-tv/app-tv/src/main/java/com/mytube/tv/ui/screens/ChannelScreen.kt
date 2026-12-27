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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.Subscription
import com.mytube.tv.core.model.ChannelDetails
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.TvAvatar
import com.mytube.tv.ui.components.TvChannelCard
import com.mytube.tv.ui.components.TvPlaylistCard
import com.mytube.tv.ui.components.TvShortCard
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.navigation.RequestTracker
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import com.mytube.tv.util.TvFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun ChannelScreen(
    app: MyTubeApp,
    channelUrl: String,
    initialName: String,
    onPlayVideo: (VideoItem, List<VideoItem>) -> Unit,
    onOpenShort: (VideoItem, List<VideoItem>) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val subscribed by app.core.db.subscriptions().isSubscribed(channelUrl).collectAsState(initial = false)
    val avatarTick by app.core.avatarCache.updates.collectAsState()

    var details by remember(channelUrl) { mutableStateOf<ChannelDetails?>(null) }
    var selectedTab by remember(channelUrl) { mutableIntStateOf(0) }
    var activeTabParams by remember(channelUrl) { mutableStateOf<String?>(null) }
    var continuation by remember(channelUrl) { mutableStateOf<String?>(null) }
    var loadingMore by remember(channelUrl) { mutableStateOf(false) }
    var loading by remember(channelUrl) { mutableStateOf(true) }
    var errorText by remember(channelUrl) { mutableStateOf<String?>(null) }

    // A06: cancel stale tab requests on fast switch
    val tabTracker = remember(channelUrl) { RequestTracker() }
    var tabJob by remember(channelUrl) { mutableStateOf<Job?>(null) }

    fun loadTab(tabParams: String?) {
        activeTabParams = tabParams
        tabJob?.cancel()
        val token = tabTracker.nextToken()
        tabJob = scope.launch {
            loading = true
            errorText = null
            continuation = null
            try {
                val res = app.core.innerTube.browseChannel(channelUrl, tabParams = tabParams)
                if (!tabTracker.isCurrent(token)) return@launch
                details = res
                continuation = res.continuation
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tabTracker.isCurrent(token)) {
                    errorText = e.message ?: strings.get("Failed to load channel")
                }
            } finally {
                if (tabTracker.isCurrent(token)) loading = false
            }
        }
    }

    // A07: continuation pagination for large channels
    fun loadMore() {
        val next = continuation ?: return
        val cur = details ?: return
        if (loadingMore || loading) return
        val token = tabTracker.nextToken()
        loadingMore = true
        scope.launch {
            try {
                val page = app.core.innerTube.browseChannel(channelUrl, tabParams = activeTabParams, continuation = next)
                if (!tabTracker.isCurrent(token)) return@launch
                val merged = (cur.items + page.items).distinctBy { it.key }
                details = cur.copy(items = merged, continuation = page.continuation)
                continuation = page.continuation
            } catch (_: Exception) {
                // Keep loaded videos intact
            } finally {
                loadingMore = false
            }
        }
    }

    LaunchedEffect(channelUrl) { loadTab(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
    ) {
        val d = details
        if (!d?.banner.isNullOrBlank()) {
            AsyncImage(
                model = d?.banner,
                contentDescription = d?.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.skeleton),
            )
            Spacer(Modifier.height(16.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                TvAvatar(url = d?.avatar, size = 72.dp, name = d?.name?.ifBlank { initialName } ?: initialName)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = d?.name?.ifBlank { initialName } ?: initialName,
                            color = colors.textPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (d?.verified == true) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = colors.textSecondary)
                        }
                    }
                    val subsMeta = if ((d?.subscribers ?: -1L) >= 0L) {
                        TvFormat.compactCount(d!!.subscribers, strings.isVietnamese)
                    } else {
                        d?.handle.orEmpty()
                    }
                    if (subsMeta.isNotBlank()) {
                        Text(subsMeta, color = colors.textSecondary, fontSize = 15.sp)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(24.dp), onClick = {
                        val info = details ?: return@tvFocusablePill
                        scope.launch {
                            if (subscribed) {
                                app.core.db.subscriptions().delete(info.url)
                                if (app.core.account.signedIn && info.id.isNotBlank()) {
                                    runCatching { app.core.account.setSubscribed(info.id, false) }
                                }
                            } else {
                                app.core.db.subscriptions().upsert(Subscription(info.url, info.id, info.name, info.avatar))
                                if (app.core.account.signedIn && info.id.isNotBlank()) {
                                    runCatching { app.core.account.setSubscribed(info.id, true) }
                                }
                            }
                        }
                    })
                    .background(if (subscribed) colors.chipBg else colors.subscribeBg)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(
                    text = if (subscribed) tr("Subscribed") else tr("Subscribe"),
                    color = if (subscribed) colors.textPrimary else colors.subscribeFg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (d != null && d.tabs.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(d.tabs, key = { idx, t -> "${t.title}_$idx" }) { idx, tab ->
                    val active = idx == selectedTab
                    Box(
                        modifier = Modifier
                            .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = {
                                selectedTab = idx
                                loadTab(tab.params)
                            })
                            .background(if (active) colors.chipSelectedBg else colors.chipBg)
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = tab.title,
                            color = if (active) colors.chipSelectedFg else colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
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
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { loadTab(activeTabParams) })
                        .background(colors.chipSelectedBg)
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                ) {
                    Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            else -> {
                val allItems = d?.items?.ifEmpty { d.shelves.flatMap { it.items } }.orEmpty()
                val videos = allItems.filterIsInstance<VideoItem>()
                LaunchedEffect(videos) {
                    if (videos.isNotEmpty()) {
                        app.core.avatarCache.prefetch(scope, videos, maxLookups = 16)
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 248.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(allItems, key = { idx, item -> "${item.key}_$idx" }) { _, item ->
                        when (item) {
                            is VideoItem -> if (item.isShort) {
                                TvShortCard(item.toCardUi(strings), width = 186.dp, onClick = { onOpenShort(item, videos) })
                            } else {
                                val resolvedAvatar = item.channelAvatar
                                    ?: d?.avatar
                                    ?: remember(item.id, avatarTick) {
                                        app.core.avatarCache.get(item.channelId, item.channelName, item.channelUrl)
                                    }
                                val resolved = item.copy(channelAvatar = resolvedAvatar)
                                TvVideoShelfCard(resolved.toCardUi(strings), width = 252.dp, onClick = { onPlayVideo(resolved, videos) })
                            }
                            is ChannelItem -> TvChannelCard(item.toCardUi(strings), onClick = { onOpenChannel(item.url, item.name) })
                            is PlaylistItem -> TvPlaylistCard(item.toCardUi(strings), onClick = { onOpenPlaylist(item.url, item.name) })
                        }
                    }
                    if (continuation != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "channel_load_more") {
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
