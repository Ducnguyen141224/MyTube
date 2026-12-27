package com.mytube.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.mytube.tv.MyTubeApp
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.BlockedChannel
import com.mytube.tv.core.model.ResolvedLink
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.tr
import com.mytube.tv.ui.components.RailNavLabels
import com.mytube.tv.ui.components.TvChoiceRow
import com.mytube.tv.ui.components.TvNavigationRail
import com.mytube.tv.ui.components.TvSidePanel
import com.mytube.tv.ui.navigation.BackOutcome
import com.mytube.tv.ui.navigation.BackStackReducer
import com.mytube.tv.ui.navigation.FocusMemory
import com.mytube.tv.ui.navigation.NavigationState
import com.mytube.tv.ui.navigation.PlayerOverlay
import com.mytube.tv.ui.navigation.TvRoute
import com.mytube.tv.ui.screens.AccountScreen
import com.mytube.tv.ui.screens.ChannelScreen
import com.mytube.tv.ui.screens.HistoryScreen
import com.mytube.tv.ui.screens.HomeScreen
import com.mytube.tv.ui.screens.LanCastScreen
import com.mytube.tv.ui.screens.LibraryScreen
import com.mytube.tv.ui.screens.LocalPlaylistScreen
import com.mytube.tv.ui.screens.MusicScreen
import com.mytube.tv.ui.screens.PlaylistScreen
import com.mytube.tv.ui.screens.SearchScreen
import com.mytube.tv.ui.screens.SettingsScreen
import com.mytube.tv.ui.screens.ShortsScreen
import com.mytube.tv.ui.screens.SubscriptionsScreen
import com.mytube.tv.ui.screens.WatchScreen
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun MyTubeTvRoot(
    app: MyTubeApp,
    deepLinks: Flow<ResolvedLink>,
    openPlayerInitially: Boolean,
    onOpenPlayerConsumed: () -> Unit,
    onExitApp: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    val scope = rememberCoroutineScope()
    val settings by app.core.settings.settings.collectAsState()
    val account by app.core.account.account.collectAsState()
    val updaterDialogVisible by app.core.appUpdater.showDialog.collectAsState()
    val updaterState by app.core.appUpdater.state.collectAsState()
    val strings = com.mytube.tv.i18n.LocalTvStrings.current
    val focusMemory = remember { FocusMemory() }
    val railFocusRequester = remember { FocusRequester() }

    var navState by remember { mutableStateOf(NavigationState()) }
    var menuVideo by remember { mutableStateOf<VideoItem?>(null) }

    fun navigate(route: TvRoute) {
        navState = BackStackReducer.navigate(navState, route)
    }

    fun playAndWatch(video: VideoItem, queue: List<VideoItem>? = null, startSec: Long = 0L, audioOnly: Boolean? = null) {
        app.playerManager.playVideo(video, queue = queue, startSec = startSec, isShorts = false, audioOnlyOverride = audioOnly)
        navState = BackStackReducer.navigate(navState, TvRoute.Watch)
    }

    // Resume open player if launched from notification
    LaunchedEffect(openPlayerInitially) {
        if (openPlayerInitially && app.playerManager.state.value.current != null) {
            navState = BackStackReducer.navigate(navState, TvRoute.Watch)
            onOpenPlayerConsumed()
        }
    }

    // Handle YouTube deep links
    LaunchedEffect(Unit) {
        deepLinks.collect { link ->
            when (link) {
                is ResolvedLink.Video -> playAndWatch(VideoItem(id = link.id, title = ""), startSec = link.startSec)
                is ResolvedLink.Channel -> navigate(TvRoute.Channel(link.url))
                is ResolvedLink.Playlist -> navigate(TvRoute.Playlist(link.url))
            }
        }
    }

    // Auto-open LAN Cast incoming YouTube video links
    LaunchedEffect(Unit) {
        app.core.lanCast.incoming.collect { req ->
            playAndWatch(VideoItem(id = req.videoId, title = ""), startSec = req.startSec)
        }
    }

    // Throttled startup update check (at most once every 6 hours)
    LaunchedEffect(settings.checkUpdates, settings.updateRepo) {
        if (settings.checkUpdates && settings.updateRepo.isNotBlank()) {
            app.core.appUpdater.checkForUpdate(manual = false)
        }
    }

    // Auto-dismiss double-Back exit toast after 2 seconds
    LaunchedEffect(navState.showExitToast) {
        if (navState.showExitToast) {
            delay(BackStackReducer.EXIT_WINDOW_MS)
            navState = navState.copy(showExitToast = false)
        }
    }

    // Deterministic Android TV Back stack handler
    BackHandler {
        if (menuVideo != null) {
            menuVideo = null
            return@BackHandler
        }
        when (val outcome = BackStackReducer.onBack(navState, System.currentTimeMillis())) {
            is BackOutcome.Updated -> {
                val closedPlayer = navState.activePlayerOpen && !outcome.state.activePlayerOpen
                navState = outcome.state
                if (closedPlayer && !app.playerManager.state.value.audioOnly) {
                    app.playerManager.stopPlayback()
                }
            }
            BackOutcome.ExitApp -> onExitApp()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        if (navState.activePlayerOpen) {
            WatchScreen(
                app = app,
                overlay = navState.playerOverlay,
                onSetOverlay = { overlay -> navState = navState.copy(playerOverlay = overlay) },
                onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                onOpenPlaylist = { url, title -> navigate(TvRoute.Playlist(url, title)) },
            )
        } else {
            // Content always reserves collapsed rail width (72.dp) so expanded rail (248.dp) overlaps cleanly with ZERO reflow!
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = TvTokens.RailCollapsedWidth),
            ) {
                when (val route = navState.currentRoute) {
                    is TvRoute.Home -> HomeScreen(
                        app = app,
                        focusMemory = focusMemory,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                        onOpenShort = { v, _ -> navigate(TvRoute.Shorts(v.id)) },
                        onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                        onOpenPlaylist = { url, title -> navigate(TvRoute.Playlist(url, title)) },
                        onOpenMenu = { menuVideo = it },
                    )
                    is TvRoute.Search -> SearchScreen(
                        app = app,
                        initialQuery = route.initialQuery,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                        onOpenShort = { v, _ -> navigate(TvRoute.Shorts(v.id)) },
                        onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                        onOpenPlaylist = { url, title -> navigate(TvRoute.Playlist(url, title)) },
                    )
                    is TvRoute.Subscriptions -> SubscriptionsScreen(
                        app = app,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                        onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                    )
                    is TvRoute.Shorts -> ShortsScreen(
                        app = app,
                        startVideoId = route.startVideoId,
                        onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                    )
                    is TvRoute.Music -> MusicScreen(
                        app = app,
                        onPlayAudio = { v, q -> playAndWatch(v, q, audioOnly = true) },
                    )
                    is TvRoute.Library -> LibraryScreen(
                        app = app,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                        onOpenLocalPlaylist = { id, title -> navigate(TvRoute.LocalPlaylist(id, title)) },
                        onOpenRemotePlaylist = { url, title -> navigate(TvRoute.Playlist(url, title)) },
                        onOpenHistory = { navigate(TvRoute.History) },
                        onOpenLanCast = { navigate(TvRoute.LanCast) },
                    )
                    is TvRoute.History -> HistoryScreen(
                        app = app,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                    )
                    is TvRoute.Channel -> ChannelScreen(
                        app = app,
                        channelUrl = route.url,
                        initialName = route.name,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                        onOpenShort = { v, _ -> navigate(TvRoute.Shorts(v.id)) },
                        onOpenChannel = { url, name -> navigate(TvRoute.Channel(url, name)) },
                        onOpenPlaylist = { url, title -> navigate(TvRoute.Playlist(url, title)) },
                    )
                    is TvRoute.Playlist -> PlaylistScreen(
                        app = app,
                        playlistUrl = route.url,
                        initialTitle = route.title,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                    )
                    is TvRoute.LocalPlaylist -> LocalPlaylistScreen(
                        app = app,
                        playlistId = route.playlistId,
                        initialTitle = route.title,
                        onPlayVideo = { v, q -> playAndWatch(v, q) },
                    )
                    is TvRoute.Account -> AccountScreen(
                        app = app,
                        onSignedInDone = { navigate(TvRoute.Home) },
                    )
                    is TvRoute.LanCast -> LanCastScreen(app = app)
                    is TvRoute.Settings -> SettingsScreen(
                        app = app,
                        initialCategory = route.initialCategory,
                        onOpenLanCast = { navigate(TvRoute.LanCast) },
                    )
                    is TvRoute.Watch -> Unit
                }
            }

            // Collapsible translucent scrim + Left Navigation Rail overlaying content cleanly
            AnimatedVisibility(
                visible = navState.railExpanded,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                )
            }

            TvNavigationRail(
                currentRoute = navState.currentRoute,
                expanded = navState.railExpanded,
                incognito = settings.incognito,
                accountName = account?.name,
                accountAvatarUrl = account?.avatar,
                labels = RailNavLabels(
                    account = tr("Account"),
                    search = tr("Search"),
                    home = tr("Home"),
                    subscriptions = tr("Subscriptions"),
                    shorts = tr("Shorts"),
                    music = tr("Music"),
                    library = tr("Library"),
                    settings = tr("Settings"),
                    incognito = tr("Incognito"),
                    lanCast = tr("LAN Cast"),
                ),
                railFocusRequester = railFocusRequester,
                onExpandChange = { expanded -> navState = navState.copy(railExpanded = expanded) },
                onNavigate = ::navigate,
            )

            // Context menu side panel on long-press OK on any video card
            TvSidePanel(
                visible = menuVideo != null,
                title = menuVideo?.title.orEmpty(),
                closeContentDescription = tr("Close"),
                onClose = { menuVideo = null },
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                val target = menuVideo ?: return@TvSidePanel
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChoiceRow(
                        label = tr("Save to Watch later"),
                        onClick = {
                            scope.launch { app.core.db.playlists().add(AppDatabase.WATCH_LATER, target) }
                            menuVideo = null
                        },
                    )
                    TvChoiceRow(
                        label = tr("Channel"),
                        subtitle = target.channelName,
                        onClick = {
                            menuVideo = null
                            if (target.channelUrl.isNotBlank()) navigate(TvRoute.Channel(target.channelUrl, target.channelName))
                        },
                    )
                    TvChoiceRow(
                        label = tr("Block channel (hide everywhere)"),
                        onClick = {
                            scope.launch {
                                if (target.channelUrl.isNotBlank()) {
                                    app.core.db.misc().block(BlockedChannel(target.channelUrl, target.channelName))
                                }
                            }
                            menuVideo = null
                        },
                    )
                }
            }
        }

        // Global remote-friendly In-App Update dialog (U01)
        if (updaterDialogVisible) {
            val rel = (updaterState as? com.mytube.tv.core.update.UpdateState.Available)?.release
            if (rel != null) {
                com.mytube.tv.ui.components.TvConfirmDialog(
                    title = tr("Update available: {0}", rel.version),
                    message = buildString {
                        if (rel.notes.isNotBlank()) append(rel.notes.take(360)).append("\n\n")
                        append(strings.get("Android TV will open the system confirmation dialog to install this update"))
                    },
                    confirmLabel = tr("Update now"),
                    cancelLabel = tr("Cancel"),
                    destructive = false,
                    onConfirm = {
                        app.core.appUpdater.dismissDialog()
                        app.core.appUpdater.downloadAndInstall(rel)
                        navigate(TvRoute.Settings("updates"))
                    },
                    onDismiss = { app.core.appUpdater.dismissDialog() },
                )
            }
        }

        // Double-Back exit confirmation toast
        AnimatedVisibility(
            visible = navState.showExitToast,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xEE212121))
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(
                    text = tr("Press Back again to exit"),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
