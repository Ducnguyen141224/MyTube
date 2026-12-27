package com.mytube.tv.ui.screens

import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.model.Comment
import com.mytube.tv.core.model.HomeFeed
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.CommentsListPanel
import com.mytube.tv.ui.components.OledScreensaverOverlay
import com.mytube.tv.ui.components.TvAvatar
import com.mytube.tv.ui.components.TvSidePanel
import com.mytube.tv.ui.components.TvVideoShelfCard
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.mappers.toRowUi
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import com.mytube.tv.util.TvFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TV Shorts player reusing the **EXACT SAME single shared ExoPlayer** instance on [SurfaceView]
 * (ZERO second ExoPlayer leak!):
 * - A08: dynamic 9:16 surface calculated from available container height (never hardcoded 480dp!)
 * - A12: index stays synced with `pState.queueIndex` after auto-advance
 * - A20: shows real network error message + Retry button
 * - A04: Back closes Comments panel before exiting Shorts
 */
@UnstableApi
@Composable
fun ShortsScreen(
    app: MyTubeApp,
    startVideoId: String?,
    onOpenChannel: (String, String) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val pState by app.playerManager.state.collectAsState()

    var shorts by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showComments by remember { mutableStateOf(false) }
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }

    BackHandler(enabled = showComments) {
        showComments = false
    }

    fun loadShorts() {
        loading = true
        errorText = null
        scope.launch {
            try {
                val reel = app.core.innerTube.shortsFeed(seedVideoId = startVideoId, auth = app.core.account.tvAuth())
                val list = reel.items
                shorts = list
                index = if (startVideoId != null) list.indexOfFirst { it.id == startVideoId }.coerceAtLeast(0) else 0
                if (list.isNotEmpty()) {
                    app.playerManager.playVideo(list[index], queue = list, isShorts = true)
                }
            } catch (e: Exception) {
                errorText = e.message ?: strings.get("Failed to load Shorts")
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(startVideoId) { loadShorts() }

    // A12: keep Shorts displayed index locked to shared player queueIndex after auto-advance
    LaunchedEffect(pState.isShortsSession, pState.queueIndex) {
        if (pState.isShortsSession && pState.queueIndex in shorts.indices) {
            index = pState.queueIndex
        }
    }

    // Stop Shorts playback cleanly when leaving the Shorts screen so audio doesn't leak onto Home
    DisposableEffect(Unit) {
        onDispose {
            if (app.playerManager.state.value.isShortsSession) {
                app.playerManager.stopPlayback()
            }
        }
    }

    LaunchedEffect(showComments, pState.details?.id) {
        if (!showComments) return@LaunchedEffect
        val id = pState.details?.id ?: return@LaunchedEffect
        val entry = runCatching { app.core.innerTube.commentsEntry(id, app.core.account.tvAuth()) }.getOrNull()
        val token = entry?.sortTop ?: entry?.token ?: return@LaunchedEffect
        val page = runCatching { app.core.innerTube.comments(token, app.core.account.tvAuth()) }.getOrNull()
        comments = page?.comments.orEmpty()
    }

    fun step(delta: Int) {
        if (shorts.isEmpty()) return
        val next = (index + delta).coerceIn(0, shorts.lastIndex)
        if (next != index) {
            index = next
            showComments = false
            comments = emptyList()
            app.playerManager.playVideo(shorts[next], queue = shorts, isShorts = true)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || showComments) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> { step(1); true }
                    Key.DirectionUp -> { step(-1); true }
                    Key.DirectionCenter, Key.Enter -> { app.playerManager.togglePlayPause(); true }
                    else -> false
                }
            },
    ) {
        // A08: exact 9:16 portrait surface computed from actual container height
        val surfaceW = (maxHeight * 9f / 16f).coerceAtMost(maxWidth)
        val surfaceH = (surfaceW * 16f / 9f).coerceAtMost(maxHeight)
        val currentShort = shorts.getOrNull(index)

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("Loading…"), color = Color.White, fontSize = 18.sp)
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
                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadShorts)
                        .background(colors.chipSelectedBg)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                ) {
                    Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            currentShort == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No Shorts found"), color = colors.textSecondary, fontSize = 18.sp)
            }
            else -> {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            app.playerManager.attachSurfaceView(this)
                        }
                    },
                    onRelease = { view ->
                        app.playerManager.detachSurfaceView(view)
                    },
                    modifier = Modifier
                        .size(width = surfaceW, height = surfaceH)
                        .align(Alignment.Center),
                )

                // Bottom-left metadata + Subscribe
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = TvTokens.OverscanHorizontal, bottom = TvTokens.OverscanVertical, end = 120.dp)
                        .width(420.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.tvFocusablePill(shape = CircleShape, onClick = {
                            if (currentShort.channelUrl.isNotBlank()) onOpenChannel(currentShort.channelUrl, currentShort.channelName)
                        })) {
                            TvAvatar(url = currentShort.channelAvatar, size = 42.dp, name = currentShort.channelName)
                        }
                        Text(currentShort.channelName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Box(
                            modifier = Modifier
                                .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = { app.playerManager.toggleSubscribe() })
                                .background(if (pState.subscribed) Color.White.copy(alpha = 0.2f) else Color.White)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (pState.subscribed) tr("Subscribed") else tr("Subscribe"),
                                color = if (pState.subscribed) Color.White else Color.Black,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = currentShort.title,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Right-side Shorts action stack
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = TvTokens.OverscanHorizontal),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ShortActionCircle(Icons.Filled.KeyboardArrowUp, tr("Previous Short")) { step(-1) }
                    ShortActionCircle(Icons.Filled.ThumbUp, tr("Like"), active = pState.liked) { app.playerManager.toggleLike() }
                    ShortActionCircle(Icons.Filled.ThumbDown, tr("Dislike")) { showComments = true }
                    ShortActionCircle(Icons.AutoMirrored.Filled.Comment, tr("Comments")) { showComments = true }
                    ShortActionCircle(
                        if (pState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (pState.isPlaying) tr("Pause") else tr("Play"),
                    ) { app.playerManager.togglePlayPause() }
                    ShortActionCircle(Icons.Filled.KeyboardArrowDown, tr("Next Short")) { step(1) }
                }
            }
        }

        TvSidePanel(
            visible = showComments,
            title = tr("Comments"),
            closeContentDescription = tr("Close"),
            onClose = { showComments = false },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            CommentsListPanel(
                comments = comments.map { it.toRowUi() },
                emptyText = tr("No comments yet"),
                loadMoreLabel = null,
                onLoadMore = null,
            )
        }
    }
}

@Composable
private fun ShortActionCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Box(
        modifier = Modifier
            .size(50.dp)
            .tvFocusablePill(shape = CircleShape, onClick = onClick)
            .background(if (active) colors.accent else Color.White.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(26.dp), tint = Color.White)
    }
}

/** Music / Audio-only mode screen with real error/Retry state (A20) and OLED screensaver. */
@UnstableApi
@Composable
fun MusicScreen(
    app: MyTubeApp,
    onPlayAudio: (VideoItem, List<VideoItem>) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val pState by app.playerManager.state.collectAsState()
    val progress by app.playerManager.progress.collectAsState()
    val avatarTick by app.core.avatarCache.updates.collectAsState()

    var feed by remember { mutableStateOf<HomeFeed?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var screensaverVisible by remember { mutableStateOf(false) }

    fun loadMusic() {
        loading = true
        errorText = null
        scope.launch {
            try {
                feed = app.core.innerTube.browseMusic(app.core.account.tvAuth())
            } catch (e: Exception) {
                errorText = e.message ?: strings.get("Failed to load home feed")
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(settings.language, settings.region) { loadMusic() }

    LaunchedEffect(feed) {
        val videos = (feed?.shelves?.flatMap { it.items }.orEmpty() + feed?.items.orEmpty())
            .filterIsInstance<VideoItem>()
        if (videos.isNotEmpty()) {
            app.core.avatarCache.prefetch(scope, videos, maxLookups = 20)
        }
    }

    LaunchedEffect(pState.isPlaying, pState.audioOnly, pState.lastInteractionMs, settings.screensaverDelaySec) {
        val delaySec = settings.screensaverDelaySec
        if (delaySec <= 0 || !pState.audioOnly) {
            screensaverVisible = false
            return@LaunchedEffect
        }
        delay(delaySec * 1000L)
        screensaverVisible = true
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = TvTokens.OverscanVertical),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = TvTokens.OverscanHorizontal),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Headphones, null, Modifier.size(28.dp), tint = colors.accent)
                Spacer(Modifier.width(10.dp))
                Text(tr("Music mode"), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))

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
                            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = ::loadMusic)
                            .background(colors.chipSelectedBg)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                    ) {
                        Text(tr("Retry"), color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
                else -> {
                    val shelves = feed?.shelves.orEmpty()
                    if (shelves.isEmpty()) {
                        val items = feed?.items?.filterIsInstance<VideoItem>().orEmpty()
                        if (items.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(tr("No videos"), color = colors.textSecondary, fontSize = 18.sp)
                            }
                        } else {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = TvTokens.OverscanHorizontal),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                itemsIndexed(items, key = { i, v -> "${v.id}_$i" }) { _, v ->
                                    val resolved = remember(v.id, v.channelAvatar, avatarTick) {
                                        if (!v.channelAvatar.isNullOrBlank()) v
                                        else v.copy(channelAvatar = app.core.avatarCache.get(v.channelId, v.channelName, v.channelUrl))
                                    }
                                    TvVideoShelfCard(resolved.toCardUi(strings), width = 280.dp, onClick = { onPlayAudio(resolved, items) })
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 84.dp),
                            verticalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            itemsIndexed(shelves, key = { i, s -> "${s.title}_$i" }) { _, shelf ->
                                val vids = shelf.items.filterIsInstance<VideoItem>()
                                if (vids.isNotEmpty()) {
                                    Column {
                                        Text(
                                            shelf.title,
                                            color = colors.textPrimary,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = TvTokens.OverscanHorizontal),
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = TvTokens.OverscanHorizontal),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            itemsIndexed(vids, key = { i, v -> "${v.id}_$i" }) { _, v ->
                                                val resolved = remember(v.id, v.channelAvatar, avatarTick) {
                                                    if (!v.channelAvatar.isNullOrBlank()) v
                                                    else v.copy(channelAvatar = app.core.avatarCache.get(v.channelId, v.channelName, v.channelUrl))
                                                }
                                                TvVideoShelfCard(resolved.toCardUi(strings), width = 280.dp, onClick = { onPlayAudio(resolved, vids) })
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

        OledScreensaverOverlay(
            visible = screensaverVisible,
            title = pState.current?.title.orEmpty(),
            subtitle = pState.current?.channelName.orEmpty(),
            artworkUrl = pState.current?.thumbnail,
            timeText = TvFormat.position(progress.positionMs),
            hintText = tr("Press any key to wake"),
            onDismiss = {
                screensaverVisible = false
                app.playerManager.markUserInteraction()
            },
        )
    }
}
