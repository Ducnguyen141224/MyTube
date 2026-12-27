package com.mytube.tv.player

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.view.SurfaceView
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.HistoryEntry
import com.mytube.tv.core.di.CoreContainer
import com.mytube.tv.core.model.DislikeInfo
import com.mytube.tv.core.model.SegmentAction
import com.mytube.tv.core.model.SponsorCategory
import com.mytube.tv.core.model.SponsorSegment
import com.mytube.tv.core.model.VideoDetails
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.player.DashManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.min

enum class AspectMode(val id: String) {
    FIT("fit"),
    FILL("fill"),
    ZOOM("zoom"),
}

@Immutable
data class QualityOption(
    val height: Int,
    val fps: Int,
    val label: String,
    val isHdr: Boolean = false,
) {
    val key: String get() = "${height}_${if (fps > 30) "hfr" else "std"}_${if (isHdr) "hdr" else "sdr"}"
}

@Immutable
data class TrackOption(
    val id: String,
    val label: String,
    val language: String?,
)

@Immutable
data class PlayerUiState(
    val current: VideoItem? = null,
    val details: VideoDetails? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val speed: Float = 1f,
    val speedBoostActive: Boolean = false,
    val loop: Boolean = false,
    val audioOnly: Boolean = false,
    val aspectMode: AspectMode = AspectMode.FIT,
    val isShortsSession: Boolean = false,
    val mutedForSponsor: Boolean = false,
    val subscribed: Boolean = false,
    val liked: Boolean = false,
    val dislikeInfo: DislikeInfo? = null,
    val queue: List<VideoItem> = emptyList(),
    val queueIndex: Int = 0,
    val qualities: List<QualityOption> = emptyList(),
    val selectedQualityHeight: Int = 0,
    val selectedQualityKey: String? = null,
    val playingHeight: Int = 0,
    val playingCodec: String = "",
    val playingHdr: String = "",
    val playingBitrateBps: Long = 0L,
    val droppedFrames: Long = 0L,
    val audioTracks: List<TrackOption> = emptyList(),
    val selectedAudioId: String? = null,
    val captions: List<TrackOption> = emptyList(),
    val selectedCaptionId: String? = null,
    val segments: List<SponsorSegment> = emptyList(),
    val skipPrompt: SponsorSegment? = null,
    val sleepAtMs: Long = 0L,
    val sleepAtEnd: Boolean = false,
    val autoplayCountdownSec: Int = 0,
    val lastInteractionMs: Long = System.currentTimeMillis(),
) {
    val hasNext: Boolean
        get() = queueIndex < queue.lastIndex || (details?.related?.any { it is VideoItem } == true)

    val hasPrevious: Boolean
        get() = queueIndex > 0

    val upNext: VideoItem?
        get() = queue.getOrNull(queueIndex + 1)
            ?: details?.related?.filterIsInstance<VideoItem>()?.firstOrNull { !it.isLive }
}

@Immutable
data class PlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
)

sealed interface TvPlayerEvent {
    data class Skipped(val segment: SponsorSegment, val fromMs: Long) : TvPlayerEvent
    data class Muted(val segment: SponsorSegment) : TvPlayerEvent
    data class SleepTriggered(val reason: String) : TvPlayerEvent
    data class ErrorNotice(val message: String) : TvPlayerEvent
}

/**
 * Single shared ExoPlayer controller across Watch, Shorts, Music, and Live.
 * Always attaches to a [SurfaceView] (never TextureView!) for 4K60 HDR hardware decoding
 * and minimal RAM usage on 1–2 GB Android TV boxes.
 */
@UnstableApi
class TvPlayerManager(
    private val context: Context,
    private val core: CoreContainer,
    private val scope: CoroutineScope,
    val codecCaps: CodecCapabilities,
) : TvMediaSessionProvider {
    private val trackSelector = DefaultTrackSelector(context)

    private val loadControl: DefaultLoadControl = if (codecCaps.isLowRamDevice) {
        // RAM-safe buffer profile for 1–2 GB TV boxes
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(8_000, 20_000, 1_000, 2_000)
            .setTargetBufferBytes(12 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    } else {
        // Smooth 4K60 HDR profile for higher-RAM boxes & TVs
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 1_000, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    }

    val player: ExoPlayer = ExoPlayer.Builder(
        context,
        DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF),
    )
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(10_000L)
        .setSeekForwardIncrementMs(10_000L)
        .build()

    private val mediaDataSourceFactory: DataSource.Factory by lazy {
        OkHttpDataSource.Factory(core.http.mediaClient)
    }

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    private val _events = MutableSharedFlow<TvPlayerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<TvPlayerEvent> = _events.asSharedFlow()

    private var loadJob: Job? = null
    private var tickJob: Job? = null
    private var autoplayJob: Job? = null
    private var loadSeq = 0
    private var skippedUuids = mutableSetOf<String>()
    private var activeMutedUuid: String? = null
    private var savedVolumeBeforeMute: Float = 1f
    private var savedSpeedBeforeBoost: Float = 1f
    private var recordedHistory = false
    private var retriedOnce = false
    private var pendingQualityApply = false
    private var lastSavedAt = 0L
    // A11: explicit user pause intent preserved across buffering/source preparation/rebuilds
    @Volatile private var userPaused = false

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying) {
                    startTicker()
                } else {
                    savePosition()
                    if (player.playbackState == Player.STATE_READY && !player.playWhenReady) {
                        core.watchReporter.progress(player.currentPosition / 1000.0, isPlaying = false)
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    core.watchReporter.seeked(newPosition.positionMs / 1000.0)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update {
                    it.copy(
                        buffering = playbackState == Player.STATE_BUFFERING,
                        ended = playbackState == Player.STATE_ENDED,
                    )
                }
                if (playbackState == Player.STATE_READY) {
                    retriedOnce = false
                    if (!recordedHistory) {
                        recordedHistory = true
                        val d = _state.value.details
                        if (d != null && shouldSaveWatchHistory()) {
                            scope.launch { recordWatchHistory(d.toVideoItem()) }
                            core.watchReporter.begin(d.id, player.currentPosition / 1000.0, d.durationSec.toDouble())
                        }
                    }
                    readVideoStats()
                }
                if (playbackState == Player.STATE_ENDED) {
                    handleEnded()
                }
                updateProgress()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    skippedUuids.clear()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                readTracks(tracks)
                readVideoStats()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    _state.update { it.copy(playingHeight = min(videoSize.width, videoSize.height)) }
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                _state.update { it.copy(speed = playbackParameters.speed) }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlayerError(error)
            }
        })
        applyTrackPreferences()
    }

    /** Explicitly binds our shared ExoPlayer to a hardware-backed [SurfaceView]. */
    fun attachSurfaceView(surfaceView: SurfaceView) {
        player.setVideoSurfaceView(surfaceView)
    }

    fun detachSurfaceView(surfaceView: SurfaceView) {
        player.clearVideoSurfaceView(surfaceView)
    }

    fun markUserInteraction() {
        _state.update { it.copy(lastInteractionMs = System.currentTimeMillis()) }
    }

    // ───────────────────────── Playback loading ─────────────────────────

    fun playVideo(
        video: VideoItem,
        queue: List<VideoItem>? = null,
        startSec: Long = 0L,
        isShorts: Boolean = false,
        audioOnlyOverride: Boolean? = null,
    ) {
        val nextQueue = queue?.takeIf { it.isNotEmpty() } ?: listOf(video)
        val idx = nextQueue.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
        _state.update {
            it.copy(
                queue = nextQueue,
                queueIndex = idx,
                isShortsSession = isShorts,
                audioOnly = audioOnlyOverride ?: core.settings.current.audioOnly,
            )
        }
        loadInternal(video, startSec.takeIf { it > 0L }?.times(1000L), isShorts)
    }

    fun playQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        _state.update { it.copy(queueIndex = index) }
        loadInternal(q[index], null, _state.value.isShortsSession)
    }

    private fun loadInternal(video: VideoItem, explicitStartMs: Long?, isShorts: Boolean) {
        markUserInteraction()
        cancelAutoplay()
        restoreSponsorMute()
        savePosition()
        if (video.id != _state.value.current?.id) {
            core.watchReporter.finish(player.currentPosition / 1000.0)
        }
        loadJob?.cancel()
        val seq = ++loadSeq
        skippedUuids.clear()
        recordedHistory = false
        pendingQualityApply = true
        retriedOnce = false
        userPaused = false

        val s = core.settings.current
        // A12: never force REPEAT_MODE_ONE on Shorts (blocks STATE_ENDED -> breaks shortsAutoAdvance!)
        val effectiveLoop = if (isShorts) false else s.loop
        _state.update {
            it.copy(
                current = video,
                details = null,
                loading = true,
                error = null,
                ended = false,
                liked = false,
                dislikeInfo = null,
                segments = emptyList(),
                skipPrompt = null,
                qualities = emptyList(),
                captions = emptyList(),
                audioTracks = emptyList(),
                playingHeight = 0,
                playingCodec = "",
                playingHdr = "",
                playingBitrateBps = 0L,
                droppedFrames = 0L,
                loop = effectiveLoop,
                selectedQualityHeight = s.qualityMaxHeight,
                selectedQualityKey = null,
                isShortsSession = isShorts,
            )
        }
        player.stop()
        player.clearMediaItems()
        _progress.value = PlaybackProgress(durationMs = video.durationSec * 1000L)

        loadJob = scope.launch {
            try {
                val details = core.loadVideoDetails(video.id)
                if (seq != loadSeq) return@launch

                val subscribed = if (details.channelUrl.isNotBlank()) {
                    runCatching { core.db.subscriptions().isSubscribed(details.channelUrl).first() }.getOrDefault(false)
                } else {
                    false
                }
                val liked = runCatching {
                    core.db.playlists().contains(AppDatabase.LIKED, details.id).first()
                }.getOrDefault(false)

                _state.update {
                    it.copy(
                        details = details,
                        current = details.toVideoItem().copy(
                            thumbnail = video.thumbnail.ifBlank { details.thumbnail },
                            channelAvatar = details.channelAvatar ?: video.channelAvatar,
                        ),
                        subscribed = subscribed,
                        liked = liked,
                    )
                }

                // Parallel community lookups (SponsorBlock + Return YouTube Dislike)
                if (s.sbEnabled && !details.isLive && !isShorts) {
                    launch { loadSponsorSegments(details.id, seq) }
                }
                if (s.rydEnabled) {
                    launch {
                        val ryd = runCatching { core.ryd.votes(details.id) }.getOrNull()
                        if (seq == loadSeq && ryd != null) {
                            _state.update { it.copy(dislikeInfo = ryd) }
                        }
                    }
                }

                val startMs = explicitStartMs?.takeIf { it > 0L }
                    ?: if (s.resumePlayback && !details.isLive && !isShorts && shouldSaveWatchHistory()) {
                        val entry = runCatching { core.db.history().get(details.id) }.getOrNull()
                        val pos = entry?.positionMs ?: 0L
                        val maxMs = details.durationSec * 1000L
                        if (pos > 5_000L && (maxMs == 0L || pos < maxMs - 15_000L)) pos else 0L
                    } else {
                        0L
                    }

                prepareSource(details, startMs, _state.value.audioOnly)
                player.setPlaybackSpeed(s.defaultSpeed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq == loadSeq) {
                    _state.update { it.copy(loading = false, error = e.message ?: "Playback failed") }
                }
            }
        }
    }

    private fun prepareSource(details: VideoDetails, startMs: Long, audioOnly: Boolean) {
        val source = buildMediaSource(details, audioOnly)
        player.setMediaSource(source, startMs)
        applyRepeatMode()
        player.prepare()
        // A11: preserve user pause intent while buffering or rebuilding source
        player.playWhenReady = !userPaused
        _state.update { it.copy(loading = false) }
    }

    private fun buildMediaSource(d: VideoDetails, audioOnly: Boolean): MediaSource {
        val meta = MediaMetadata.Builder()
            .setTitle(d.title)
            .setArtist(d.channelName)
            .setDisplayTitle(d.title)
            .setArtworkUri(Uri.parse(d.thumbnail.ifBlank { VideoItem.thumbnailFor(d.id) }))
            .build()

        val subtitleConfigs = d.captions.mapIndexed { idx, track ->
            val vttUrl = core.proxy.localCaptionUrl(track.url, track.autoGenerated)
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(vttUrl))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(track.language)
                .setLabel(track.label)
                .setRoleFlags(if (track.autoGenerated) C.ROLE_FLAG_CAPTION else C.ROLE_FLAG_SUBTITLE)
                .setSelectionFlags(if (idx == d.defaultCaptionIndex && core.settings.current.captionsByDefault) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val baseItem = MediaItem.Builder()
            .setMediaId(d.id)
            .setMediaMetadata(meta)
            .setSubtitleConfigurations(subtitleConfigs)

        if (d.isLive) {
            val hls = d.hlsUrl
            if (!hls.isNullOrBlank()) {
                val proxied = core.proxy.localHlsUrl(hls, maxHeight = core.settings.current.qualityMaxHeight)
                val item = baseItem.setUri(proxied)
                    .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(8_000L).build())
                    .build()
                return HlsMediaSource.Factory(mediaDataSourceFactory).createMediaSource(item)
            }
            val dash = d.dashUrl ?: throw IllegalStateException("Live stream has no playable source")
            return DashMediaSource.Factory(mediaDataSourceFactory)
                .createMediaSource(baseItem.setUri(dash).build())
        }

        // Prefer adaptive DASH MPD (HDR PQ/HLG/BT.2020 + fixed audio track dedup) routed via loopback proxy
        val videoStreams = if (audioOnly) emptyList() else d.videoStreams.filter { it.hasIndex }.map { s ->
            s.copy(url = core.proxy.localStreamUrl(s.url, s.contentLength.takeIf { it > 0 }, s.mimeType.ifBlank { "video/mp4" }))
        }
        val audioStreams = d.audioStreams.filter { it.hasIndex }.map { s ->
            s.copy(url = core.proxy.localStreamUrl(s.url, s.contentLength.takeIf { it > 0 }, s.mimeType.ifBlank { "audio/mp4" }))
        }
        if (audioStreams.isNotEmpty() && (audioOnly || videoStreams.isNotEmpty())) {
            val mpdXml = DashManifest.build(
                durationSec = d.durationSec,
                video = videoStreams,
                audio = audioStreams,
                captions = d.captions.map { it.copy(url = core.proxy.localCaptionUrl(it.url, it.autoGenerated)) },
            )
            val uri = Uri.parse("https://www.youtube.com/watch?v=${d.id}")
            val manifest = DashManifestParser().parse(uri, ByteArrayInputStream(mpdXml.toByteArray(Charsets.UTF_8)))
            val item = baseItem.setUri(uri).setMimeType(MimeTypes.APPLICATION_MPD).build()
            return DashMediaSource.Factory(mediaDataSourceFactory).createMediaSource(manifest, item)
        }

        // HLS (VisionOS 4K / iOS fallback) rewritten through LocalStreamProxy
        d.hlsUrl?.takeIf { it.isNotBlank() }?.let { hls ->
            val maxH = if (audioOnly) 144 else core.settings.current.qualityMaxHeight
            val proxied = core.proxy.localHlsUrl(hls, maxHeight = maxH)
            return HlsMediaSource.Factory(mediaDataSourceFactory).createMediaSource(baseItem.setUri(proxied).build())
        }

        // Progressive muxed stream fallback (e.g. Android 360p)
        val bestMuxed = d.muxedStreams.maxByOrNull { it.height }
        if (bestMuxed != null) {
            val proxied = core.proxy.localStreamUrl(bestMuxed.url, bestMuxed.contentLength.takeIf { it > 0 }, bestMuxed.mimeType.ifBlank { "video/mp4" })
            return ProgressiveMediaSource.Factory(mediaDataSourceFactory).createMediaSource(baseItem.setUri(proxied).build())
        }

        d.dashUrl?.takeIf { it.isNotBlank() }?.let { dash ->
            return DashMediaSource.Factory(mediaDataSourceFactory).createMediaSource(baseItem.setUri(dash).build())
        }
        throw IllegalStateException("No playable stream found")
    }

    private suspend fun loadSponsorSegments(videoId: String, seq: Int) {
        val s = core.settings.current
        val enabledCategories = SponsorCategory.entries.filter { s.sbAction(it) != SegmentAction.OFF }
        val segs = runCatching { core.sponsorBlock.segments(videoId, s.sbServer, enabledCategories) }.getOrDefault(emptyList())
        val minMs = (s.sbMinDurationSec * 1000f).toLong()
        val visible = segs.filter { seg ->
            s.sbAction(seg.category) != SegmentAction.OFF && (seg.isHighlight || seg.durationMs >= minMs)
        }
        if (seq == loadSeq) {
            _state.update { it.copy(segments = visible) }
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val d = _state.value.details
        if (d != null && !retriedOnce) {
            retriedOnce = true
            val pos = player.currentPosition.coerceAtLeast(0L)
            val seq = loadSeq
            scope.launch {
                try {
                    val fresh = core.loadVideoDetails(d.id, forceRefresh = true)
                    if (seq != loadSeq) return@launch
                    _state.update { it.copy(details = fresh) }
                    prepareSource(fresh, pos, _state.value.audioOnly)
                } catch (e: Exception) {
                    if (seq == loadSeq) {
                        _state.update { it.copy(error = e.message ?: error.errorCodeName, loading = false) }
                    }
                }
            }
            return
        }
        _state.update { it.copy(error = error.localizedMessage ?: error.errorCodeName, loading = false) }
    }

    fun retryCurrent() {
        val current = _state.value.current ?: return
        loadInternal(current, player.currentPosition.coerceAtLeast(0L), _state.value.isShortsSession)
    }

    // ───────────────────────── Transport controls ─────────────────────────

    fun togglePlayPause() {
        markUserInteraction()
        if (player.playbackState == Player.STATE_ENDED) {
            userPaused = false
            seekTo(0L)
            player.play()
            return
        }
        if (player.playWhenReady && (player.isPlaying || player.playbackState == Player.STATE_BUFFERING)) {
            pausePlayback()
        } else {
            resumePlayback()
        }
    }

    fun pausePlayback() {
        userPaused = true
        player.pause()
    }

    fun resumePlayback() {
        userPaused = false
        if (player.playbackState == Player.STATE_IDLE && _state.value.details != null) {
            player.prepare()
        }
        player.play()
    }

    /** Called by MainActivity.onStop() to pause video playback cleanly without resuming automatically later. */
    fun pauseForLifecycle() {
        if (player.playWhenReady) {
            userPaused = true
            player.pause()
        }
    }

    fun seekTo(ms: Long) {
        markUserInteraction()
        cancelAutoplay()
        if (ms <= 0L) skippedUuids.clear()
        player.seekTo(ms.coerceAtLeast(0L))
        updateProgress()
        _state.update { it.copy(skipPrompt = null) }
    }

    fun seekBy(deltaMs: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + deltaMs).coerceIn(0L, dur))
    }

    /** Hold OK for 2x speed boost; releasing restores prior speed immediately. */
    fun setSpeedBoost(active: Boolean) {
        if (active == _state.value.speedBoostActive) return
        if (active) {
            savedSpeedBeforeBoost = _state.value.speed
            player.setPlaybackSpeed(core.settings.current.holdSpeed.coerceIn(1.5f, 4f))
        } else {
            player.setPlaybackSpeed(savedSpeedBeforeBoost)
        }
        _state.update { it.copy(speedBoostActive = active) }
    }

    fun setSpeed(speed: Float) {
        savedSpeedBeforeBoost = speed
        player.setPlaybackSpeed(speed.coerceIn(0.25f, 4f))
        _state.update { it.copy(speed = speed, speedBoostActive = false) }
    }

    fun setLoop(loop: Boolean) {
        _state.update { it.copy(loop = loop) }
        applyRepeatMode()
    }

    fun setAspectMode(mode: AspectMode) {
        _state.update { it.copy(aspectMode = mode) }
    }

    fun setAudioOnly(audioOnly: Boolean) {
        val d = _state.value.details ?: run {
            _state.update { it.copy(audioOnly = audioOnly) }
            return
        }
        if (d.isLive) return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val playing = player.playWhenReady
        _state.update { it.copy(audioOnly = audioOnly) }
        pendingQualityApply = true
        prepareSource(d, pos, audioOnly)
        player.playWhenReady = playing
    }

    fun setSleepTimer(minutes: Int) {
        _state.update {
            it.copy(
                sleepAtMs = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L,
                sleepAtEnd = minutes == -1,
            )
        }
        applyRepeatMode()
        if (minutes != 0) startTicker()
    }

    private fun applyRepeatMode() {
        val s = _state.value
        player.repeatMode = if (s.loop && !s.sleepAtEnd) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun stopPlayback() {
        cancelAutoplay()
        restoreSponsorMute()
        savePosition()
        core.watchReporter.finish(player.currentPosition / 1000.0)
        loadJob?.cancel()
        loadSeq++
        player.stop()
        player.clearMediaItems()
        _state.value = PlayerUiState()
        _progress.value = PlaybackProgress()
    }

    // ───────────────────────── Queue & MediaSession bridge ─────────────────────────

    override fun getSharedPlayer(): Player = player
    override fun hasNext(): Boolean = _state.value.hasNext
    override fun hasPrevious(): Boolean = _state.value.hasPrevious

    override fun skipNext() {
        val s = _state.value
        if (s.queueIndex < s.queue.lastIndex) {
            playQueueIndex(s.queueIndex + 1)
            return
        }
        val nextVid = s.upNext ?: return
        _state.update { it.copy(queue = it.queue + nextVid, queueIndex = it.queue.size) }
        loadInternal(nextVid, null, s.isShortsSession)
    }

    override fun skipPrevious() {
        if (player.currentPosition > 3_000L || _state.value.queueIndex == 0) {
            seekTo(0L)
            return
        }
        playQueueIndex(_state.value.queueIndex - 1)
    }

    fun cancelAutoplay() {
        autoplayJob?.cancel()
        autoplayJob = null
        if (_state.value.autoplayCountdownSec != 0) {
            _state.update { it.copy(autoplayCountdownSec = 0) }
        }
    }

    private fun handleEnded() {
        savePosition(finished = true)
        core.watchReporter.finish(player.duration.coerceAtLeast(0L) / 1000.0)
        val s = _state.value
        if (s.sleepAtEnd) {
            _state.update { it.copy(sleepAtEnd = false) }
            applyRepeatMode()
            return
        }
        if (s.loop) return
        // A12: Shorts only auto-advance when shortsAutoAdvance is explicitly enabled
        if (s.isShortsSession) {
            if (core.settings.current.shortsAutoAdvance && s.queueIndex < s.queue.lastIndex) {
                skipNext()
            }
            return
        }
        if (s.queueIndex < s.queue.lastIndex) {
            skipNext()
            return
        }
        if (!core.settings.current.autoplayNext || s.upNext == null) return
        autoplayJob?.cancel()
        autoplayJob = scope.launch {
            for (left in 5 downTo 1) {
                _state.update { it.copy(autoplayCountdownSec = left) }
                delay(1_000L)
            }
            _state.update { it.copy(autoplayCountdownSec = 0) }
            skipNext()
        }
    }

    // ───────────────────────── Tracks & Fixed Audio Dedup ─────────────────────────

    fun applyTrackPreferences() {
        val s = core.settings.current
        val preferredMimes = when (s.preferredCodec.id) {
            "av1" -> arrayOf(MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264)
            "vp9" -> arrayOf(MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264)
            "h264" -> arrayOf(MimeTypes.VIDEO_H264)
            else -> codecCaps.preferredCodecOrder.mapNotNull {
                when (it) {
                    "av1" -> MimeTypes.VIDEO_AV1
                    "vp9" -> MimeTypes.VIDEO_VP9
                    "hevc" -> MimeTypes.VIDEO_H265
                    "h264" -> MimeTypes.VIDEO_H264
                    else -> null
                }
            }.toTypedArray()
        }
        val capLang = s.captionLanguage.ifBlank { s.language }
        trackSelector.setParameters(
            trackSelector.buildUponParameters()
                .setPreferredVideoMimeTypes(*preferredMimes)
                .setPreferredAudioRoleFlags(if (s.forceOriginalAudio) C.ROLE_FLAG_MAIN else 0)
                .setPreferredTextLanguage(capLang)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !s.captionsByDefault && _state.value.selectedCaptionId == null)
                .setExceedRendererCapabilitiesIfNecessary(false),
        )
    }

    private fun readTracks(tracks: Tracks) {
        // A13: preserve distinct variants by (height, HFR fps>30, HDR) instead of collapsing by height only
        val qualities = linkedMapOf<String, QualityOption>()
        // Keep ALL distinct track groups keyed by mediaTrackGroup.id (FIXES StreamTube distinctBy{label} bug!)
        val audio = mutableListOf<TrackOption>()
        val seenAudioIds = mutableSetOf<String>()
        val text = mutableListOf<TrackOption>()
        var selectedAudio: String? = null
        var selectedText: String? = null

        for (g in tracks.groups) {
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                when (g.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val q = min(f.width, f.height)
                        if (q > 0) {
                            val fps = f.frameRate.takeIf { it > 0f }?.toInt() ?: 30
                            val hdr = isHdrFormat(f)
                            val label = buildString {
                                append("${q}p")
                                if (fps > 30) append("$fps")
                                if (hdr) append(" HDR")
                            }
                            val opt = QualityOption(q, fps, label, hdr)
                            val prev = qualities[opt.key]
                            if (prev == null || f.bitrate > 0 && prev.fps < fps) {
                                qualities[opt.key] = opt
                            }
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        val id = g.mediaTrackGroup.id
                        if (seenAudioIds.add(id)) {
                            audio += TrackOption(id, formatAudioLabel(f), f.language)
                        }
                        if (g.isSelected) selectedAudio = id
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val id = "${g.mediaTrackGroup.id}:$i"
                        text += TrackOption(id, f.label ?: f.language ?: "CC", f.language)
                        if (g.isTrackSelected(i)) selectedText = id
                    }
                }
            }
        }

        _state.update {
            it.copy(
                qualities = qualities.values.sortedWith(
                    compareByDescending<QualityOption> { q -> q.height }
                        .thenByDescending { q -> q.isHdr }
                        .thenByDescending { q -> q.fps },
                ),
                audioTracks = audio,
                selectedAudioId = selectedAudio,
                captions = text,
                selectedCaptionId = selectedText,
            )
        }
        if (pendingQualityApply && qualities.isNotEmpty()) {
            pendingQualityApply = false
            val curKey = _state.value.selectedQualityKey
            val matched = curKey?.let { qualities[it] }
            if (matched != null) {
                applyQualityOption(matched)
            } else {
                applyQuality(_state.value.selectedQualityHeight)
            }
        }
    }

    private fun isHdrFormat(f: Format): Boolean {
        val transfer = f.colorInfo?.colorTransfer ?: return false
        return transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG
    }

    private fun formatAudioLabel(f: Format): String {
        val base = f.label ?: f.language?.let { Locale.forLanguageTag(it).getDisplayName(Locale.getDefault()) } ?: "Default"
        val roleSuffix = when {
            f.roleFlags and C.ROLE_FLAG_MAIN != 0 -> " (original)"
            f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 -> " (descriptive)"
            else -> ""
        }
        return "$base$roleSuffix"
    }

    /** A13: matches exact height + HFR fps + HDR flag so badges match the selected decoder track. */
    fun applyQualityOption(option: QualityOption) {
        _state.update { it.copy(selectedQualityHeight = option.height, selectedQualityKey = option.key) }
        val params = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        val candidates = player.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { g ->
                (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> Triple(g, i, g.getTrackFormat(i)) }
            }
        val exact = candidates.filter { (_, _, f) ->
            min(f.width, f.height) == option.height &&
                ((f.frameRate.takeIf { it > 0f }?.toInt() ?: 30) > 30) == (option.fps > 30) &&
                isHdrFormat(f) == option.isHdr
        }.maxByOrNull { it.third.bitrate }
            ?: candidates.filter { min(it.third.width, it.third.height) <= option.height }
                .maxByOrNull { min(it.third.width, it.third.height) }
        if (exact != null) {
            params.addOverride(TrackSelectionOverride(exact.first.mediaTrackGroup, exact.second))
        }
        trackSelector.setParameters(params)
    }

    fun applyQuality(maxHeight: Int) {
        _state.update { it.copy(selectedQualityHeight = maxHeight, selectedQualityKey = null) }
        val params = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (maxHeight > 0) {
            val candidates = player.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_VIDEO }
                .flatMap { g ->
                    (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> Triple(g, i, g.getTrackFormat(i)) }
                }
            val pick = candidates.filter { min(it.third.width, it.third.height) <= maxHeight }
                .maxByOrNull { min(it.third.width, it.third.height) }
                ?: candidates.minByOrNull { min(it.third.width, it.third.height) }
            if (pick != null) {
                params.addOverride(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
            }
        }
        trackSelector.setParameters(params)
    }

    fun selectAudio(id: String) {
        val g = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.mediaTrackGroup.id == id } ?: return
        trackSelector.setParameters(
            trackSelector.buildUponParameters()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(TrackSelectionOverride(g.mediaTrackGroup, 0)),
        )
    }

    fun selectCaption(id: String?) {
        val params = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (id == null) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            _state.update { it.copy(selectedCaptionId = null) }
        } else {
            val groupId = id.substringBeforeLast(':')
            val idx = id.substringAfterLast(':').toIntOrNull() ?: 0
            val g = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.mediaTrackGroup.id == groupId }
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            if (g != null) {
                params.addOverride(TrackSelectionOverride(g.mediaTrackGroup, idx.coerceIn(0, g.length - 1)))
            }
        }
        trackSelector.setParameters(params)
    }

    // ───────────────────────── SponsorBlock (11 categories + Mute/Ask/Skip) ─────────────────────────

    fun skipPromptedSegment() {
        val seg = _state.value.skipPrompt ?: return
        skippedUuids += seg.uuid
        if (seg.isHighlight) {
            seekTo(seg.startMs)
        } else {
            val from = player.currentPosition.coerceAtLeast(0L)
            seekTo(seg.endMs)
            _events.tryEmit(TvPlayerEvent.Skipped(seg, from))
        }
        _state.update { it.copy(skipPrompt = null) }
    }

    fun dismissSkipPrompt() {
        _state.value.skipPrompt?.let { skippedUuids += it.uuid }
        _state.update { it.copy(skipPrompt = null) }
    }

    fun undoSkip(event: TvPlayerEvent.Skipped) {
        player.seekTo(event.fromMs)
    }

    fun upvoteSegment(uuid: String) {
        val s = core.settings.current
        if (s.sbUserId.isBlank()) return
        scope.launch { runCatching { core.sponsorBlock.vote(uuid, s.sbUserId, upvote = true, server = s.sbServer) } }
    }

    private fun checkSponsorSegments(posMs: Long) {
        val s = core.settings.current
        if (!s.sbEnabled) {
            restoreSponsorMute()
            return
        }
        var prompt: SponsorSegment? = null
        var insideMuteSegment: SponsorSegment? = null

        for (seg in _state.value.segments) {
            val action = s.sbAction(seg.category)
            if (seg.isHighlight) {
                if (action != SegmentAction.OFF && posMs < 15_000L && seg.uuid !in skippedUuids && seg.startMs > posMs + 5_000L) {
                    prompt = seg
                }
                continue
            }
            if (posMs < seg.startMs || posMs >= seg.endMs - 250L) continue
            when (action) {
                SegmentAction.SKIP -> {
                    if (seg.uuid !in skippedUuids) {
                        skippedUuids += seg.uuid
                        val dur = player.duration
                        val target = if (dur != C.TIME_UNSET && seg.endMs >= dur - 500L) dur else seg.endMs
                        player.seekTo(target)
                        if (s.sbShowToast) _events.tryEmit(TvPlayerEvent.Skipped(seg, posMs))
                        scope.launch { runCatching { core.sponsorBlock.reportViewed(seg.uuid, s.sbServer) } }
                        return
                    }
                }
                SegmentAction.MUTE -> {
                    insideMuteSegment = seg
                }
                SegmentAction.ASK -> {
                    if (seg.uuid !in skippedUuids) prompt = seg
                }
                SegmentAction.SHOW, SegmentAction.OFF -> Unit
            }
        }

        if (insideMuteSegment != null) {
            if (activeMutedUuid != insideMuteSegment.uuid) {
                if (activeMutedUuid == null) savedVolumeBeforeMute = player.volume
                activeMutedUuid = insideMuteSegment.uuid
                player.volume = 0f
                _state.update { it.copy(mutedForSponsor = true) }
                if (s.sbShowToast) _events.tryEmit(TvPlayerEvent.Muted(insideMuteSegment))
            }
        } else {
            restoreSponsorMute()
        }

        if (prompt != _state.value.skipPrompt) {
            _state.update { it.copy(skipPrompt = prompt) }
        }
    }

    private fun restoreSponsorMute() {
        if (activeMutedUuid != null) {
            player.volume = savedVolumeBeforeMute
            activeMutedUuid = null
            _state.update { it.copy(mutedForSponsor = false) }
        }
    }

    // ───────────────────────── Engagement (Subscribe / Like) ─────────────────────────

    fun toggleSubscribe() {
        val d = _state.value.details ?: return
        if (d.channelUrl.isBlank()) return
        val next = !_state.value.subscribed
        _state.update { it.copy(subscribed = next) }
        scope.launch {
            if (next) {
                core.db.subscriptions().upsert(
                    com.mytube.tv.core.db.Subscription(
                        channelUrl = d.channelUrl,
                        channelId = d.channelId,
                        name = d.channelName,
                        avatar = d.channelAvatar,
                    ),
                )
            } else {
                core.db.subscriptions().delete(d.channelUrl)
            }
            if (core.account.signedIn && d.channelId.isNotBlank()) {
                runCatching { core.account.setSubscribed(d.channelId, next) }
            }
        }
    }

    fun toggleLike() {
        val d = _state.value.details ?: return
        val next = !_state.value.liked
        _state.update { it.copy(liked = next) }
        scope.launch {
            if (next) {
                core.db.playlists().add(AppDatabase.LIKED, d.toVideoItem())
            } else {
                core.db.playlists().removeVideo(AppDatabase.LIKED, d.id)
            }
            if (core.account.signedIn) {
                runCatching { core.account.rate(d.id, if (next) "like" else "removelike") }
            }
        }
    }

    fun toggleVideoInPlaylist(playlistId: Long) {
        val d = _state.value.details ?: return
        scope.launch {
            val present = core.db.playlists().contains(playlistId, d.id).first()
            if (present) core.db.playlists().removeVideo(playlistId, d.id)
            else core.db.playlists().add(playlistId, d.toVideoItem())
        }
    }

    // ───────────────────────── Ticker / Stats / Persistence ─────────────────────────

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                updateProgress()
                val st = _state.value
                if (player.isPlaying) {
                    checkSponsorSegments(player.currentPosition.coerceAtLeast(0L))
                    core.watchReporter.progress(player.currentPosition / 1000.0, isPlaying = true)
                    if (System.currentTimeMillis() - lastSavedAt > 5_000L) savePosition()
                    readVideoStats()
                }
                if (st.sleepAtMs in 1..System.currentTimeMillis()) {
                    player.pause()
                    _state.update { it.copy(sleepAtMs = 0L) }
                    _events.tryEmit(TvPlayerEvent.SleepTriggered("sleep"))
                }
                if (!player.isPlaying && st.sleepAtMs == 0L) break
                delay(250L)
            }
        }
    }

    private fun updateProgress() {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: ((_state.value.details?.durationSec ?: 0L) * 1000L)
        _progress.value = PlaybackProgress(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = dur,
            bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
        )
    }

    private fun readVideoStats() {
        val vf = player.videoFormat ?: return
        val counters = player.videoDecoderCounters
        val hdrLabel = when (vf.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> "SDR"
        }
        val dropped = (counters?.droppedBufferCount ?: 0).toLong()
        _state.update {
            it.copy(
                playingCodec = vf.codecs ?: vf.sampleMimeType.orEmpty(),
                playingHdr = hdrLabel,
                playingBitrateBps = vf.bitrate.coerceAtLeast(0).toLong(),
                droppedFrames = dropped,
            )
        }
    }

    fun usedRamMb(): Int {
        val rt = Runtime.getRuntime()
        return ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
    }

    fun totalDeviceRamMb(): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return (info.totalMem / (1024L * 1024L)).toInt()
    }

    private fun shouldSaveWatchHistory(): Boolean =
        core.settings.current.saveWatchHistory && !core.settings.current.incognito

    private suspend fun recordWatchHistory(video: VideoItem) {
        if (!shouldSaveWatchHistory()) return
        val existing = core.db.history().get(video.id)
        core.db.history().upsert(
            HistoryEntry(
                videoId = video.id,
                title = video.title,
                channelName = video.channelName,
                channelUrl = video.channelUrl,
                thumbnail = video.thumbnail,
                durationSec = video.durationSec,
                watchedAt = System.currentTimeMillis(),
                positionMs = existing?.positionMs ?: 0L,
                watchCount = (existing?.watchCount ?: 0) + 1,
                isShort = video.isShort,
            ),
        )
    }

    private fun savePosition(finished: Boolean = false) {
        if (!shouldSaveWatchHistory()) return
        val d = _state.value.details ?: return
        if (d.isLive) return
        val pos = if (finished) 0L else player.currentPosition.coerceAtLeast(0L)
        if (pos <= 0L && !finished) return
        lastSavedAt = System.currentTimeMillis()
        scope.launch { core.db.history().setPosition(d.id, pos) }
    }

    fun release() {
        stopPlayback()
        player.release()
    }
}
