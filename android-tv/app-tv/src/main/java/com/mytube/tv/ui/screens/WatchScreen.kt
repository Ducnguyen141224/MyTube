package com.mytube.tv.ui.screens

import android.view.Gravity
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.model.Comment
import com.mytube.tv.core.model.EndScreenTarget
import com.mytube.tv.core.model.LiveChatMessage
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.LocalTvStrings
import com.mytube.tv.i18n.tr
import com.mytube.tv.player.AspectMode
import com.mytube.tv.player.TvPlayerEvent
import com.mytube.tv.ui.components.AmbientGlowLayer
import com.mytube.tv.ui.components.CaptionStyleHelper
import com.mytube.tv.ui.components.ChapterItemRow
import com.mytube.tv.ui.components.CommentsListPanel
import com.mytube.tv.ui.components.LiveChatList
import com.mytube.tv.ui.components.OledScreensaverOverlay
import com.mytube.tv.ui.components.SeekbarChapterUi
import com.mytube.tv.ui.components.SeekbarHeatmapPointUi
import com.mytube.tv.ui.components.SeekbarMath
import com.mytube.tv.ui.components.SeekbarSegmentUi
import com.mytube.tv.ui.components.SeekbarStoryboardUi
import com.mytube.tv.ui.components.SponsorAskPill
import com.mytube.tv.ui.components.SponsorSkipToast
import com.mytube.tv.ui.components.StatsForNerdsOverlay
import com.mytube.tv.ui.components.TvChoiceRow
import com.mytube.tv.ui.components.TvPanelTabRow
import com.mytube.tv.ui.components.TvSidePanel
import com.mytube.tv.ui.components.TvToggleRow
import com.mytube.tv.ui.components.UpNextCountdownCard
import com.mytube.tv.ui.components.WatchOsdLabels
import com.mytube.tv.ui.components.WatchOsdOverlay
import com.mytube.tv.ui.components.WatchOsdUiState
import com.mytube.tv.ui.components.EndScreenOverlay
import com.mytube.tv.ui.components.tvFocusablePill
import com.mytube.tv.ui.mappers.toCardUi
import com.mytube.tv.ui.mappers.toRowUi
import com.mytube.tv.ui.navigation.PlayerOverlay
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.util.TvFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen Android TV Watch Player powered by a single shared ExoPlayer on [SurfaceView]
 * (never TextureView!) with exact YouTube on TV (Cobalt 2025/2026) OSD & side panels.
 */
@UnstableApi
@Composable
fun WatchScreen(
    app: MyTubeApp,
    overlay: PlayerOverlay,
    onSetOverlay: (PlayerOverlay) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
) {
    val colors = MyTubeTheme.colors
    val strings = LocalTvStrings.current
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val pState by app.playerManager.state.collectAsState()
    val progress by app.playerManager.progress.collectAsState()
    val playlistSummaries by app.core.db.playlists().summaries().collectAsState(initial = emptyList())

    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var seekbarFocused by remember { mutableStateOf(true) }
    var showStats by remember { mutableStateOf(false) }
    var skipToast by remember { mutableStateOf<TvPlayerEvent.Skipped?>(null) }
    var screensaverVisible by remember { mutableStateOf(false) }
    var okHeldBoost by remember { mutableStateOf(false) }
    var activeCues by remember { mutableStateOf<CueGroup?>(null) }
    var videoAspectRatio by remember { mutableStateOf(16f / 9f) }

    // Panel sub-states
    var descTabIndex by remember { mutableIntStateOf(0) }
    var commentsTabIndex by remember { mutableIntStateOf(0) }
    var commentsList by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var commentsNext by remember { mutableStateOf<String?>(null) }
    var commentsTopToken by remember { mutableStateOf<String?>(null) }
    var commentsTimedToken by remember { mutableStateOf<String?>(null) }
    var commentsNewToken by remember { mutableStateOf<String?>(null) }
    var liveChatMessages by remember { mutableStateOf<List<LiveChatMessage>>(emptyList()) }
    var liveChatToken by remember { mutableStateOf<String?>(null) }

    val details = pState.details
    val current = pState.current

    // Collect SponsorBlock / Sleep toast events
    LaunchedEffect(Unit) {
        app.playerManager.events.collect { ev ->
            when (ev) {
                is TvPlayerEvent.Skipped -> {
                    skipToast = ev
                    delay(5_500L)
                    if (skipToast == ev) skipToast = null
                }
                else -> Unit
            }
        }
    }

    // Listen for subtitle cues to render via Media3 SubtitleView over SurfaceView
    DisposableEffect(app.playerManager.player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                activeCues = cueGroup
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0 && videoSize.width > 0) {
                    videoAspectRatio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                }
            }
        }
        app.playerManager.player.addListener(listener)
        onDispose { app.playerManager.player.removeListener(listener) }
    }

    // Auto-hide OSD when playing & idle (pause timer when inside side panels or scrubbing)
    LaunchedEffect(overlay, pState.isPlaying, pState.lastInteractionMs, scrubMs, settings.controlsTimeoutSec) {
        if (overlay == PlayerOverlay.Osd && pState.isPlaying && scrubMs == null) {
            delay(settings.controlsTimeoutSec.coerceIn(2, 15) * 1000L)
            onSetOverlay(PlayerOverlay.None)
        }
    }

    // OLED Black pixel-shifting screensaver during pause / audio-only after idle delay
    LaunchedEffect(pState.isPlaying, pState.audioOnly, pState.lastInteractionMs, settings.screensaverDelaySec) {
        val delaySec = settings.screensaverDelaySec
        if (delaySec <= 0 || (pState.isPlaying && !pState.audioOnly)) {
            screensaverVisible = false
            return@LaunchedEffect
        }
        delay(delaySec * 1000L)
        screensaverVisible = true
    }

    // Load comments lazily when Comments panel opens
    LaunchedEffect(overlay, details?.id, commentsTabIndex) {
        if (overlay != PlayerOverlay.Comments || details == null) return@LaunchedEffect
        if (commentsTopToken == null && commentsList.isEmpty()) {
            val entry = runCatching { app.core.innerTube.commentsEntry(details.id, app.core.account.tvAuth()) }.getOrNull()
            if (entry != null) {
                commentsTopToken = entry.sortTop ?: entry.token
                commentsTimedToken = entry.sortTimed
                commentsNewToken = entry.sortNew
            }
        }
        val token = when (commentsTabIndex) {
            1 -> commentsTimedToken ?: commentsTopToken
            2 -> commentsNewToken ?: commentsTopToken
            else -> commentsTopToken
        } ?: return@LaunchedEffect
        val page = runCatching { app.core.innerTube.comments(token, app.core.account.tvAuth()) }.getOrNull()
        if (page != null) {
            commentsList = page.comments
            commentsNext = page.continuation
        }
    }

    // Read-only Live Chat polling loop while LiveChat panel is visible
    LaunchedEffect(overlay, details?.id, details?.isLive) {
        if (overlay != PlayerOverlay.LiveChat || details == null || !details.isLive) return@LaunchedEffect
        var token = liveChatToken ?: runCatching {
            app.core.innerTube.liveChatTokens(details.id, app.core.account.tvAuth())?.topToken
        }.getOrNull()
        while (token != null) {
            val batch = runCatching { app.core.innerTube.pollLiveChat(token!!) }.getOrNull() ?: break
            liveChatToken = batch.nextContinuation
            liveChatMessages = (liveChatMessages + batch.messages).takeLast(120)
            token = batch.nextContinuation
            delay(batch.timeoutMs.coerceIn(1_500L, 10_000L))
        }
    }

    // Reset comment/chat caches when video changes
    LaunchedEffect(details?.id) {
        commentsList = emptyList()
        commentsNext = null
        commentsTopToken = null
        commentsTimedToken = null
        commentsNewToken = null
        liveChatMessages = emptyList()
        liveChatToken = null
    }

    val resizeMode = when (pState.aspectMode) {
        AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }

    val endScreenVisible = settings.showEndScreens && overlay == PlayerOverlay.None &&
        details != null && !details.isLive && ((progress.durationMs - progress.positionMs) in 1..20_000L)

    val videoFocus = remember { FocusRequester() }
    val focusVideo = overlay == PlayerOverlay.None && !endScreenVisible &&
        skipToast == null && pState.skipPrompt == null && pState.autoplayCountdownSec <= 0 && pState.error == null
    LaunchedEffect(focusVideo) {
        if (focusVideo) videoFocus.requestFocus()
    }
    DisposableEffect(focusVideo) {
        onDispose {
            if (okHeldBoost) {
                okHeldBoost = false
                app.playerManager.setSpeedBoost(false)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                app.playerManager.markUserInteraction()
                if (screensaverVisible && event.type == KeyEventType.KeyDown) {
                    screensaverVisible = false
                    return@onPreviewKeyEvent true
                }
                // A01: never steal OK from EndScreen cards, SponsorBlock Skip/Unskip, Up Next, or Error Retry!
                if (overlay == PlayerOverlay.None) {
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter -> {
                            val interceptOk = com.mytube.tv.ui.navigation.PlayerKeyRouter.shouldInterceptHiddenOk(
                                osdHidden = true,
                                screensaverVisible = screensaverVisible,
                                endScreenVisible = endScreenVisible,
                                skipToastVisible = skipToast != null,
                                skipPromptVisible = pState.skipPrompt != null,
                                upNextVisible = pState.autoplayCountdownSec > 0 && pState.upNext != null,
                                errorVisible = pState.error != null,
                            )
                            if (!interceptOk) return@onPreviewKeyEvent false
                            when (event.type) {
                                KeyEventType.KeyDown -> {
                                    if (event.nativeKeyEvent.repeatCount >= 1 && !okHeldBoost) {
                                        okHeldBoost = true
                                        app.playerManager.setSpeedBoost(true)
                                    }
                                    true
                                }
                                KeyEventType.KeyUp -> {
                                    if (okHeldBoost) {
                                        okHeldBoost = false
                                        app.playerManager.setSpeedBoost(false)
                                    } else {
                                        app.playerManager.togglePlayPause()
                                        onSetOverlay(PlayerOverlay.Osd)
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        Key.DirectionUp, Key.DirectionDown -> {
                            val hasInteractiveOverlay = endScreenVisible || skipToast != null ||
                                pState.skipPrompt != null || pState.autoplayCountdownSec > 0 || pState.error != null
                            if (hasInteractiveOverlay) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyDown) onSetOverlay(PlayerOverlay.Osd)
                            true
                        }
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (endScreenVisible || pState.autoplayCountdownSec > 0) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyDown) {
                                onSetOverlay(PlayerOverlay.Osd)
                                val dir = if (event.key == Key.DirectionLeft) -1 else 1
                                val base = scrubMs ?: progress.positionMs
                                val step = SeekbarMath.seekStepMs(event.nativeKeyEvent.repeatCount)
                                scrubMs = (base + dir * step).coerceIn(0L, progress.durationMs.coerceAtLeast(1L))
                            }
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .focusRequester(videoFocus)
            .focusable(enabled = focusVideo),
    ) {
        val dockedPanel = overlay == PlayerOverlay.Description ||
            overlay == PlayerOverlay.Comments || overlay == PlayerOverlay.LiveChat
        val detailPanelWidth = minOf(460.dp, maxWidth * 0.37f)
        val mediaModifier = Modifier.fillMaxSize().then(
            if (dockedPanel) Modifier.padding(end = detailPanelWidth + 16.dp) else Modifier,
        )

        // Low-cost Ambient Glow behind video when enabled (default OFF on low-RAM devices)
        AmbientGlowLayer(
            enabled = settings.ambientGlow && !app.codecCaps.isLowRamDevice,
            accentColor = colors.accent,
        )

        // Hardware-backed SurfaceView inside AspectRatioFrameLayout (NEVER TextureView!)
        if (!pState.audioOnly) {
            AndroidView(
                factory = { ctx ->
                    val frame = AspectRatioFrameLayout(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER,
                        )
                        setAspectRatio(videoAspectRatio)
                        setResizeMode(resizeMode)
                    }
                    val surfaceView = SurfaceView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        holder.setKeepScreenOn(true)
                        app.playerManager.attachSurfaceView(this)
                    }
                    frame.addView(surfaceView)
                    frame
                },
                update = { frame ->
                    frame.setAspectRatio(videoAspectRatio)
                    frame.setResizeMode(resizeMode)
                },
                onRelease = { frame ->
                    val sv = frame.getChildAt(0) as? SurfaceView
                    if (sv != null) app.playerManager.detachSurfaceView(sv)
                },
                modifier = mediaModifier,
            )
        } else {
            // Music / Audio-only visualization stage
            Box(mediaModifier.background(if (colors.isOled) Color.Black else Color(0xFF0A0A0A)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("Audio only mode"), color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Text(current?.title.orEmpty(), color = colors.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(current?.channelName.orEmpty(), color = colors.textSecondary, fontSize = 17.sp)
                }
            }
        }

        // Media3 SubtitleView styled for 10-foot viewing
        AndroidView(
            factory = { ctx ->
                SubtitleView(ctx).apply {
                    setApplyEmbeddedStyles(false)
                    setApplyEmbeddedFontSizes(false)
                    setStyle(
                        CaptionStyleHelper.buildStyle(
                            backgroundColor = if (settings.captionBackground) android.graphics.Color.argb(196, 0, 0, 0) else android.graphics.Color.TRANSPARENT,
                        ),
                    )
                    val preset = when {
                        settings.captionScale < 0.9f -> 0
                        settings.captionScale > 1.35f -> 3
                        settings.captionScale > 1.1f -> 2
                        else -> 1
                    }
                    setFractionalTextSize(CaptionStyleHelper.textSizeFraction(preset))
                }
            },
            update = { view ->
                view.setCues(activeCues?.cues.orEmpty())
            },
            modifier = mediaModifier
                .padding(bottom = if (overlay == PlayerOverlay.Osd) 160.dp else 44.dp),
        )

        // EndScreen interactive cards during final 20 seconds when controls are hidden
        val remainingMs = (progress.durationMs - progress.positionMs).coerceAtLeast(0L)
        if (settings.showEndScreens && overlay == PlayerOverlay.None && details != null && !details.isLive && remainingMs in 1..20_000L) {
            val endCards = remember(details.endScreen) {
                details.endScreen.mapIndexed { idx, item -> item.toCardUi(idx) }
            }
            EndScreenOverlay(
                cards = endCards,
                onSelect = { card ->
                    val raw = details.endScreen.getOrNull(endCards.indexOf(card)) ?: return@EndScreenOverlay
                    when (val t = raw.target) {
                        is EndScreenTarget.Video -> app.playerManager.playVideo(VideoItem(id = t.id, title = raw.title))
                        is EndScreenTarget.Playlist -> onOpenPlaylist("https://www.youtube.com/playlist?list=${t.id}", raw.title)
                        is EndScreenTarget.Channel -> onOpenChannel("https://www.youtube.com/channel/${t.id}", raw.title)
                    }
                },
            )
        }

        // Loading / Error indicator
        if (pState.loading || pState.buffering) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("Loading…"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            }
        }
        pState.error?.let { err ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(err, color = Color.White, fontSize = 17.sp)
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = { app.playerManager.retryCurrent() })
                        .background(colors.accent)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                ) {
                    Text(tr("Retry"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Build OSD UI state
        val viewsStr = if ((details?.viewCount ?: -1L) >= 0L) TvFormat.compactCount(details!!.viewCount, strings.isVietnamese) else ""
        val subtitleLine = TvFormat.joinMeta(
            current?.channelName,
            viewsStr,
            details?.uploadedText,
            pState.streamSourceBadge(),
        )
        val osdState = WatchOsdUiState(
            visible = overlay == PlayerOverlay.Osd,
            title = current?.title ?: details?.title.orEmpty(),
            subtitle = subtitleLine,
            channelName = current?.channelName.orEmpty(),
            channelAvatarUrl = current?.channelAvatar,
            isLive = details?.isLive == true,
            isPlaying = pState.isPlaying,
            buffering = pState.buffering,
            subscribed = pState.subscribed,
            liked = pState.liked,
            likeLabel = if ((details?.likeCount ?: -1L) >= 0L) TvFormat.compactCount(details!!.likeCount, strings.isVietnamese) else "",
            dislikeLabel = if (settings.rydEnabled && pState.dislikeInfo != null) TvFormat.compactCount(pState.dislikeInfo!!.dislikes, strings.isVietnamese) else "",
            captionsEnabled = pState.selectedCaptionId != null,
            hasNext = pState.hasNext,
            hasPrevious = pState.hasPrevious,
            positionMs = progress.positionMs,
            bufferedMs = progress.bufferedMs,
            durationMs = progress.durationMs,
            scrubMs = scrubMs,
            speedBoostActive = pState.speedBoostActive,
            chapters = details?.chapters?.map { SeekbarChapterUi(it.startSec * 1000L, it.title) }.orEmpty(),
            segments = pState.segments.map { SeekbarSegmentUi(it.startMs, it.endMs, it.category.key, it.isHighlight) },
            heatmap = details?.heatmap?.map { SeekbarHeatmapPointUi(it.startMs, it.intensity) }.orEmpty(),
            storyboards = details?.storyboards?.map { sb ->
                SeekbarStoryboardUi(
                    urls = if (sb.urls.isNotEmpty()) sb.urls else (0 until 10).mapNotNull { sb.pageUrl(it) },
                    frameWidth = sb.frameWidth,
                    frameHeight = sb.frameHeight,
                    framesPerPageX = sb.framesPerPageX,
                    framesPerPageY = sb.framesPerPageY,
                    frameDurationMs = sb.durationPerFrameMs.toLong(),
                    totalCount = sb.totalCount,
                )
            }.orEmpty(),
            showHeatmap = settings.seekbarHeatmap,
            showStoryboard = settings.seekbarThumbnails,
            statusBadge = when {
                settings.incognito -> tr("Incognito")
                pState.mutedForSponsor -> tr("Mute")
                else -> null
            },
            hdrBadge = pState.playingHdr.takeIf { it.isNotBlank() && it != "SDR" },
        )

        WatchOsdOverlay(
            state = osdState,
            labels = WatchOsdLabels(
                description = tr("Description"),
                subscribe = tr("Subscribe"),
                subscribed = tr("Subscribed"),
                previous = tr("Previous"),
                play = tr("Play"),
                pause = tr("Pause"),
                next = tr("Next"),
                like = tr("Like"),
                dislike = tr("Dislike"),
                comments = tr("Comments"),
                save = tr("Save"),
                captions = tr("Captions"),
                settings = tr("Settings"),
                live = tr("LIVE"),
                speedBoost = tr("2× speed"),
                liveChat = tr("Live chat"),
            ),
            seekbarFocused = seekbarFocused,
            onSeekbarFocusChanged = { seekbarFocused = it },
            onInteraction = { app.playerManager.markUserInteraction() },
            onScrubStep = { dir, rep ->
                val base = scrubMs ?: progress.positionMs
                val step = SeekbarMath.seekStepMs(rep)
                scrubMs = (base + dir * step).coerceIn(0L, progress.durationMs.coerceAtLeast(1L))
            },
            onScrubCommit = {
                scrubMs?.let { app.playerManager.seekTo(it) }
                scrubMs = null
            },
            onOpenChannel = {
                val url = details?.channelUrl.orEmpty()
                if (url.isNotBlank()) onOpenChannel(url, details?.channelName.orEmpty())
            },
            onOpenDescription = { onSetOverlay(PlayerOverlay.Description) },
            onToggleSubscribe = { app.playerManager.toggleSubscribe() },
            onPrevious = { app.playerManager.skipPrevious() },
            onTogglePlayPause = { app.playerManager.togglePlayPause() },
            onNext = { app.playerManager.skipNext() },
            onToggleLike = { app.playerManager.toggleLike() },
            onDislikeInfo = {
                if (pState.dislikeInfo != null) onSetOverlay(PlayerOverlay.Description)
            },
            onOpenCommentsOrChat = {
                onSetOverlay(if (details?.isLive == true) PlayerOverlay.LiveChat else PlayerOverlay.Comments)
            },
            onOpenSave = { onSetOverlay(PlayerOverlay.SaveToPlaylist) },
            onOpenCaptions = { onSetOverlay(PlayerOverlay.Captions) },
            onOpenSettings = { onSetOverlay(PlayerOverlay.Settings) },
        )

        // SponsorBlock Unskip toast
        AnimatedVisibility(
            visible = skipToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 36.dp, end = 48.dp),
        ) {
            skipToast?.let { ev ->
                SponsorSkipToast(
                    message = tr("Skipped {0}", ev.segment.category.displayName),
                    unskipLabel = tr("Undo"),
                    bandColor = Color(ev.segment.category.colorRgb),
                    onUnskip = {
                        app.playerManager.undoSkip(ev)
                        skipToast = null
                    },
                )
            }
        }

        // SponsorBlock manual Skip prompt pill
        AnimatedVisibility(
            visible = pState.skipPrompt != null && skipToast == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 176.dp, end = 48.dp),
        ) {
            pState.skipPrompt?.let { seg ->
                SponsorAskPill(
                    label = tr("Skip {0} now?", seg.category.displayName),
                    skipText = tr("Skip {0}", seg.category.displayName),
                    dismissText = tr("Close"),
                    bandColor = Color(seg.category.colorRgb),
                    onSkip = { app.playerManager.skipPromptedSegment() },
                    onDismiss = { app.playerManager.dismissSkipPrompt() },
                )
            }
        }

        // Up Next 5s countdown card
        val upNext = pState.upNext
        if (pState.autoplayCountdownSec > 0 && upNext != null) {
            UpNextCountdownCard(
                video = upNext.toCardUi(strings),
                countdownLabel = "${tr("Up next")} · ${pState.autoplayCountdownSec}s",
                playNowLabel = tr("Play"),
                cancelLabel = tr("Cancel"),
                onPlayNow = { app.playerManager.skipNext() },
                onCancel = { app.playerManager.cancelAutoplay() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 48.dp, end = 48.dp),
            )
        }

        // Stats for Nerds overlay (A24: accurately labeled as Java heap, never total app RAM)
        if (showStats) {
            val statsRows = listOf(
                tr("Video ID") to (current?.id ?: tr("N/A")),
                tr("Resolution") to if (pState.playingHeight > 0) "${pState.playingHeight}p · ${pState.playingHdr}" else tr("N/A"),
                tr("Video codec") to pState.playingCodec.ifBlank { tr("N/A") },
                tr("Hardware decoding") to app.codecCaps.summaryBadges.joinToString(" ").ifBlank { tr("off (software)") },
                tr("Bitrate") to if (pState.playingBitrateBps > 0) TvFormat.bitrateMbps(pState.playingBitrateBps) else tr("N/A"),
                tr("Dropped frames") to "${pState.droppedFrames}",
                tr("Buffer health") to "${(progress.bufferedMs - progress.positionMs).coerceAtLeast(0L) / 1000L}s",
                tr("Playback client") to (details?.streamSource?.ifBlank { tr("N/A") } ?: tr("N/A")),
                tr("Java heap") to "${app.playerManager.usedRamMb()} / ${app.playerManager.totalDeviceRamMb()} MB",
            )
            StatsForNerdsOverlay(
                rows = statsRows,
                title = tr("Stats for nerds"),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 128.dp, start = 48.dp),
            )
        }

        // Unified Description + Chapters + Metadata panel
        TvSidePanel(
            visible = overlay == PlayerOverlay.Description,
            width = detailPanelWidth,
            title = tr("Description"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            headerExtra = {
                TvPanelTabRow(
                    tabs = listOf(tr("Description"), tr("Chapters"), tr("Stats for nerds")),
                    selectedIndex = descTabIndex,
                    onSelect = { descTabIndex = it },
                )
            },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            when (descTabIndex) {
                0 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(details?.title.orEmpty(), color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        details?.description?.ifBlank { tr("No description available") } ?: tr("No description available"),
                        color = colors.textSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                1 -> {
                    val chaps = details?.chapters.orEmpty()
                    if (chaps.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(tr("No chapters available"), color = colors.textSecondary, fontSize = 15.sp)
                        }
                    } else {
                        val activeIdx = SeekbarMath.nearestChapterIndex(chaps.map { it.startSec * 1000L }, progress.positionMs)
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(chaps, key = { i, c -> "${c.startSec}_$i" }) { i, ch ->
                                ChapterItemRow(
                                    title = ch.title,
                                    startSec = ch.startSec,
                                    thumbnailUrl = ch.thumbnail,
                                    active = i == activeIdx,
                                    onClick = {
                                        app.playerManager.seekTo(ch.startSec * 1000L)
                                        onSetOverlay(PlayerOverlay.Osd)
                                    },
                                )
                            }
                        }
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${tr("Channel")}: ${details?.channelName.orEmpty()}", color = colors.textPrimary, fontSize = 14.sp)
                    Text("${tr("Video ID")}: ${details?.id.orEmpty()}", color = colors.textSecondary, fontSize = 14.sp)
                    Text("${tr("Playback client")}: ${details?.streamSource.orEmpty()}", color = colors.textSecondary, fontSize = 14.sp)
                    Text("${tr("HDR")}: ${pState.playingHdr.ifBlank { "SDR" }}", color = colors.textSecondary, fontSize = 14.sp)
                }
            }
        }

        // Comments side panel (Top / Timed / Newest)
        TvSidePanel(
            visible = overlay == PlayerOverlay.Comments,
            width = detailPanelWidth,
            title = tr("Comments"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            headerExtra = {
                TvPanelTabRow(
                    tabs = listOf(tr("Top"), tr("Timed"), tr("Newest")),
                    selectedIndex = commentsTabIndex,
                    onSelect = { commentsTabIndex = it },
                )
            },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            CommentsListPanel(
                comments = commentsList.map { it.toRowUi() },
                emptyText = tr("No comments yet"),
                loadMoreLabel = commentsNext?.let { tr("Show more comments") },
                onLoadMore = commentsNext?.let { nextToken ->
                    {
                        scope.launch {
                            val page = runCatching { app.core.innerTube.comments(nextToken, app.core.account.tvAuth()) }.getOrNull()
                            if (page != null) {
                                commentsList = commentsList + page.comments
                                commentsNext = page.continuation
                            }
                        }
                    }
                },
            )
        }

        // Read-only Live Chat side panel
        TvSidePanel(
            visible = overlay == PlayerOverlay.LiveChat,
            width = detailPanelWidth,
            title = tr("Live chat"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            headerExtra = {
                Text(tr("Live chat is read-only"), color = colors.textSecondary, fontSize = 13.sp)
            },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            LiveChatList(
                messages = liveChatMessages.map { it.toRowUi() },
                emptyText = tr("No chat messages yet"),
            )
        }

        // Captions picker side panel
        TvSidePanel(
            visible = overlay == PlayerOverlay.Captions,
            title = tr("Captions"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "cc_off") {
                    TvChoiceRow(
                        label = tr("Captions off"),
                        selected = pState.selectedCaptionId == null,
                        onClick = {
                            app.playerManager.selectCaption(null)
                            onSetOverlay(PlayerOverlay.Osd)
                        },
                    )
                }
                items(pState.captions, key = { it.id }) { track ->
                    TvChoiceRow(
                        label = track.label,
                        subtitle = track.language,
                        selected = track.id == pState.selectedCaptionId,
                        onClick = {
                            app.playerManager.selectCaption(track.id)
                            onSetOverlay(PlayerOverlay.Osd)
                        },
                    )
                }
            }
        }

        // Save to Playlist side panel
        TvSidePanel(
            visible = overlay == PlayerOverlay.SaveToPlaylist,
            title = tr("Save to playlist…"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(playlistSummaries, key = { it.id }) { summary ->
                    val label = when (summary.id) {
                        AppDatabase.WATCH_LATER -> tr("Watch later")
                        AppDatabase.LIKED -> tr("Liked videos")
                        AppDatabase.FAVORITES -> tr("Favorites")
                        else -> summary.name
                    }
                    TvChoiceRow(
                        label = label,
                        subtitle = "${summary.count} ${tr("Videos")}",
                        onClick = {
                            app.playerManager.toggleVideoInPlaylist(summary.id)
                            onSetOverlay(PlayerOverlay.Osd)
                        },
                    )
                }
            }
        }

        // Settings gear side panel (Quality, Speed, Audio track, Aspect ratio, Ambient Glow, Audio-only, Stats, Loop, Sleep)
        TvSidePanel(
            visible = overlay == PlayerOverlay.Settings,
            title = tr("Playback settings"),
            closeContentDescription = tr("Close"),
            onClose = { onSetOverlay(PlayerOverlay.Osd) },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "hdr_qual_title") {
                    Text(tr("Quality"), color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                item(key = "q_auto") {
                    TvChoiceRow(
                        label = tr("Auto"),
                        selected = pState.selectedQualityHeight == 0 && pState.selectedQualityKey == null,
                        onClick = { app.playerManager.applyQuality(0) },
                    )
                }
                items(pState.qualities, key = { "q_${it.key}" }) { q ->
                    TvChoiceRow(
                        label = q.label,
                        selected = pState.selectedQualityKey == q.key,
                        onClick = { app.playerManager.applyQualityOption(q) },
                    )
                }

                item(key = "spd_title") {
                    Spacer(Modifier.height(6.dp))
                    Text(tr("Speed"), color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                items(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), key = { "sp_$it" }) { spd ->
                    TvChoiceRow(
                        label = TvFormat.speedLabel(spd),
                        selected = pState.speed == spd,
                        onClick = { app.playerManager.setSpeed(spd) },
                    )
                }

                if (pState.audioTracks.size > 1) {
                    item(key = "aud_title") {
                        Spacer(Modifier.height(6.dp))
                        Text(tr("Audio track"), color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    items(pState.audioTracks, key = { "a_${it.id}" }) { trk ->
                        TvChoiceRow(
                            label = trk.label,
                            subtitle = trk.language,
                            selected = trk.id == pState.selectedAudioId,
                            onClick = { app.playerManager.selectAudio(trk.id) },
                        )
                    }
                }

                item(key = "aspect_row") {
                    Spacer(Modifier.height(6.dp))
                    val nextAspect = when (pState.aspectMode) {
                        AspectMode.FIT -> AspectMode.FILL
                        AspectMode.FILL -> AspectMode.ZOOM
                        AspectMode.ZOOM -> AspectMode.FIT
                    }
                    TvChoiceRow(
                        label = tr("Fill the window"),
                        subtitle = pState.aspectMode.name,
                        onClick = { app.playerManager.setAspectMode(nextAspect) },
                    )
                }
                item(key = "toggle_ambient") {
                    TvToggleRow(
                        label = tr("Ambient mode"),
                        checked = settings.ambientGlow,
                        onToggle = {
                            scope.launch { app.core.settings.set(com.mytube.tv.core.prefs.SettingKeys.ambientGlow, !settings.ambientGlow) }
                        },
                    )
                }
                item(key = "toggle_audio_only") {
                    TvToggleRow(
                        label = tr("Audio only mode"),
                        checked = pState.audioOnly,
                        onToggle = { app.playerManager.setAudioOnly(!pState.audioOnly) },
                    )
                }
                item(key = "toggle_loop") {
                    TvToggleRow(
                        label = tr("Loop"),
                        checked = pState.loop,
                        onToggle = { app.playerManager.setLoop(!pState.loop) },
                    )
                }
                item(key = "toggle_stats") {
                    TvToggleRow(
                        label = tr("Stats for nerds"),
                        checked = showStats,
                        onToggle = { showStats = !showStats },
                    )
                }
                item(key = "sleep_title") {
                    Spacer(Modifier.height(6.dp))
                    Text(tr("Sleep timer"), color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                items(listOf(0, 15, 30, 60, -1), key = { "sl_$it" }) { mins ->
                    val label = when (mins) {
                        0 -> tr("Off")
                        -1 -> tr("End of Short")
                        else -> "$mins min"
                    }
                    TvChoiceRow(
                        label = label,
                        selected = (mins == 0 && pState.sleepAtMs == 0L && !pState.sleepAtEnd) ||
                            (mins == -1 && pState.sleepAtEnd),
                        onClick = { app.playerManager.setSleepTimer(mins) },
                    )
                }
            }
        }

        // True OLED Black pixel-shifting screensaver
        OledScreensaverOverlay(
            visible = screensaverVisible,
            title = current?.title.orEmpty(),
            subtitle = current?.channelName.orEmpty(),
            artworkUrl = current?.thumbnail,
            timeText = TvFormat.position(progress.positionMs),
            hintText = tr("Press any key to wake"),
            onDismiss = {
                screensaverVisible = false
                app.playerManager.markUserInteraction()
            },
        )
    }
}

private fun com.mytube.tv.player.PlayerUiState.streamSourceBadge(): String? {
    val h = if (playingHeight > 0) "${playingHeight}p" else ""
    return TvFormat.joinMeta(h.ifBlank { null }, details?.streamSource?.ifBlank { null }).ifBlank { null }
}
