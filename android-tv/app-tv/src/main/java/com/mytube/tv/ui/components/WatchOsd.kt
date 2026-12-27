package com.mytube.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import com.mytube.tv.util.TvFormat

@Immutable
data class WatchOsdUiState(
    val visible: Boolean,
    val title: String,
    val subtitle: String,
    val channelName: String,
    val channelAvatarUrl: String?,
    val isLive: Boolean,
    val isPlaying: Boolean,
    val buffering: Boolean,
    val subscribed: Boolean,
    val liked: Boolean,
    val likeLabel: String,
    val dislikeLabel: String,
    val captionsEnabled: Boolean,
    val hasNext: Boolean,
    val hasPrevious: Boolean,
    val positionMs: Long,
    val bufferedMs: Long,
    val durationMs: Long,
    val scrubMs: Long?,
    val speedBoostActive: Boolean,
    val chapters: List<SeekbarChapterUi>,
    val segments: List<SeekbarSegmentUi>,
    val heatmap: List<SeekbarHeatmapPointUi>,
    val storyboards: List<SeekbarStoryboardUi>,
    val showHeatmap: Boolean,
    val showStoryboard: Boolean,
    val statusBadge: String? = null,
    val hdrBadge: String? = null,
)

@Immutable
data class WatchOsdLabels(
    val description: String,
    val subscribe: String,
    val subscribed: String,
    val previous: String,
    val play: String,
    val pause: String,
    val next: String,
    val like: String,
    val dislike: String,
    val comments: String,
    val save: String,
    val captions: String,
    val settings: String,
    val live: String,
    val speedBoost: String,
    val liveChat: String,
)

/**
 * Exact YouTube on TV (Cobalt 2025/2026) Watch OSD:
 * - Static non-clickable video title at top-left (+ channel/views subtitle + optional HDR/status badges)
 * - Seekbar-first D-pad focus (auto-requests focus when OSD appears so Left/Right seeks immediately!)
 * - 3-cluster bottom control bar:
 *   - Left: Channel avatar, Description (unified Description+Chapters+Metadata panel), permanent Subscribe/Notify
 *   - Center: Prev, Play/Pause, Next
 *   - Right: Like, Dislike (RYD), Comments/Live Chat, Save/Playlist, CC, Settings gear
 */
@Composable
fun WatchOsdOverlay(
    state: WatchOsdUiState,
    labels: WatchOsdLabels,
    seekbarFocused: Boolean,
    onSeekbarFocusChanged: (Boolean) -> Unit,
    onInteraction: () -> Unit,
    onScrubStep: (direction: Int, repeatCount: Int) -> Unit,
    onScrubCommit: () -> Unit,
    onOpenChannel: () -> Unit,
    onOpenDescription: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onToggleLike: () -> Unit,
    onDislikeInfo: () -> Unit,
    onOpenCommentsOrChat: () -> Unit,
    onOpenSave: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    val seekbarFocus = remember { FocusRequester() }
    val playPauseFocus = remember { FocusRequester() }

    LaunchedEffect(state.visible) {
        if (state.visible) {
            runCatching { seekbarFocus.requestFocus() }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Hold-OK 2x Speed Boost Pill (visible even when OSD is hidden!)
        AnimatedVisibility(
            visible = state.speedBoostActive,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 34.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.8f))
                    .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.FastForward, null, Modifier.size(18.dp), tint = Color.White)
                Text(labels.speedBoost, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }

        AnimatedVisibility(
            visible = state.visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Top scrim + Static non-clickable title at top-left
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.78f),
                                1f to Color.Transparent,
                            ),
                        )
                        .padding(horizontal = TvTokens.OverscanHorizontal, vertical = TvTokens.OverscanVertical),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 24.dp)) {
                            // Explicitly non-clickable static header matching YouTube TV 2025/2026
                            Text(
                                text = state.title,
                                color = TvTokens.TextPrimary,
                                fontSize = 30.sp,
                                lineHeight = 36.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.subtitle.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = state.subtitle,
                                    color = TvTokens.TextSecondary,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!state.hdrBadge.isNullOrBlank()) {
                                OsdStatusPill(state.hdrBadge, Color.White.copy(alpha = 0.22f), Color.White)
                            }
                            if (!state.statusBadge.isNullOrBlank()) {
                                OsdStatusPill(state.statusBadge, colors.accent.copy(alpha = 0.85f), Color.White)
                            }
                        }
                    }
                }

                // Bottom scrim + Seekbar + 3-cluster control bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.35f to Color.Black.copy(alpha = 0.65f),
                                1f to Color.Black.copy(alpha = 0.92f),
                            ),
                        )
                        .padding(
                            start = TvTokens.OverscanHorizontal,
                            end = TvTokens.OverscanHorizontal,
                            bottom = TvTokens.OverscanVertical,
                            top = 54.dp,
                        ),
                ) {
                    // Timecode row above seekbar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.isLive) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.live)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(labels.live, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            val shownPos = state.scrubMs ?: state.positionMs
                            Text(
                                text = TvFormat.position(shownPos),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (!state.isLive) {
                            Text(
                                text = TvFormat.position(state.durationMs),
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    // Seekbar-first focus
                    TvSeekbar(
                        positionMs = state.positionMs,
                        bufferedMs = state.bufferedMs,
                        durationMs = state.durationMs,
                        scrubMs = state.scrubMs,
                        chapters = state.chapters,
                        segments = state.segments,
                        heatmap = state.heatmap,
                        storyboards = state.storyboards,
                        focusRequester = seekbarFocus,
                        isFocused = seekbarFocused,
                        onFocusChanged = {
                            onSeekbarFocusChanged(it)
                            if (it) onInteraction()
                        },
                        onScrubStep = { dir, rep ->
                            onInteraction()
                            onScrubStep(dir, rep)
                        },
                        onScrubCommit = {
                            onInteraction()
                            onScrubCommit()
                        },
                        onMoveDownToControls = {
                            onInteraction()
                            runCatching { playPauseFocus.requestFocus() }
                        },
                        onConfirmPlayPause = {
                            onInteraction()
                            onTogglePlayPause()
                        },
                        showHeatmap = state.showHeatmap,
                        showStoryboard = state.showStoryboard,
                    )

                    Spacer(Modifier.height(14.dp))

                    // 3-cluster bottom control bar (Up returns focus to seekbar!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                                    onInteraction()
                                    runCatching { seekbarFocus.requestFocus() }
                                    true
                                } else {
                                    false
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Left cluster: Channel avatar, Description, permanent Subscribe/Notify
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .tvFocusablePill(shape = CircleShape, onFocused = onInteraction, onClick = onOpenChannel),
                            ) {
                                TvAvatar(url = state.channelAvatarUrl, size = 44.dp, name = state.channelName)
                            }
                            OsdTextPill(
                                icon = Icons.Filled.Description,
                                label = labels.description,
                                onFocused = onInteraction,
                                onClick = onOpenDescription,
                            )
                            Row(
                                modifier = Modifier
                                    .tvFocusablePill(shape = RoundedCornerShape(24.dp), onFocused = onInteraction, onClick = onToggleSubscribe)
                                    .background(if (state.subscribed) Color.White.copy(alpha = 0.18f) else colors.subscribeBg)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (state.subscribed) {
                                    Icon(Icons.Filled.NotificationsActive, null, Modifier.size(18.dp), tint = Color.White)
                                    Spacer(Modifier.width(6.dp))
                                } else {
                                    Icon(Icons.Filled.NotificationsNone, null, Modifier.size(18.dp), tint = colors.subscribeFg)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = if (state.subscribed) labels.subscribed else labels.subscribe,
                                    color = if (state.subscribed) Color.White else colors.subscribeFg,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Center cluster: Prev | Play/Pause | Next
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OsdIconCircle(
                                icon = Icons.Filled.SkipPrevious,
                                contentDescription = labels.previous,
                                size = 46.dp,
                                enabled = state.hasPrevious,
                                onFocused = onInteraction,
                                onClick = onPrevious,
                            )
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .focusRequester(playPauseFocus)
                                    .tvFocusablePill(shape = CircleShape, focusedScale = 1.09f, onFocused = onInteraction, onClick = onTogglePlayPause)
                                    .background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (state.isPlaying) labels.pause else labels.play,
                                    modifier = Modifier.size(32.dp),
                                    tint = Color(0xFF0F0F0F),
                                )
                            }
                            OsdIconCircle(
                                icon = Icons.Filled.SkipNext,
                                contentDescription = labels.next,
                                size = 46.dp,
                                enabled = state.hasNext,
                                onFocused = onInteraction,
                                onClick = onNext,
                            )
                        }

                        // Right cluster: Like, Dislike (RYD), Comments/Chat, Save, CC, Settings
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Spacer(Modifier.weight(1f))
                            OsdIconPill(
                                icon = Icons.Filled.ThumbUp,
                                label = state.likeLabel,
                                active = state.liked,
                                contentDescription = labels.like,
                                onFocused = onInteraction,
                                onClick = onToggleLike,
                            )
                            OsdIconPill(
                                icon = Icons.Filled.ThumbDown,
                                label = state.dislikeLabel,
                                active = false,
                                contentDescription = labels.dislike,
                                onFocused = onInteraction,
                                onClick = onDislikeInfo,
                            )
                            OsdIconCircle(
                                icon = Icons.AutoMirrored.Filled.Comment,
                                contentDescription = if (state.isLive) labels.liveChat else labels.comments,
                                size = 42.dp,
                                onFocused = onInteraction,
                                onClick = onOpenCommentsOrChat,
                            )
                            OsdIconCircle(
                                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = labels.save,
                                size = 42.dp,
                                onFocused = onInteraction,
                                onClick = onOpenSave,
                            )
                            OsdIconCircle(
                                icon = if (state.captionsEnabled) Icons.Filled.ClosedCaption else Icons.Filled.ClosedCaptionOff,
                                contentDescription = labels.captions,
                                size = 42.dp,
                                active = state.captionsEnabled,
                                onFocused = onInteraction,
                                onClick = onOpenCaptions,
                            )
                            OsdIconCircle(
                                icon = Icons.Filled.Settings,
                                contentDescription = labels.settings,
                                size = 42.dp,
                                onFocused = onInteraction,
                                onClick = onOpenSettings,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OsdStatusPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun OsdTextPill(
    icon: ImageVector,
    label: String,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .tvFocusablePill(shape = RoundedCornerShape(24.dp), onFocused = onFocused, onClick = onClick)
            .background(Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, Modifier.size(18.dp), tint = Color.White)
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun OsdIconPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    contentDescription: String,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val accent = MyTubeTheme.colors.accent
    Row(
        modifier = Modifier
            .tvFocusablePill(shape = RoundedCornerShape(22.dp), onFocused = onFocused, onClick = onClick)
            .background(if (active) accent.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription, Modifier.size(18.dp), tint = if (active) accent else Color.White)
        if (label.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun OsdIconCircle(
    icon: ImageVector,
    contentDescription: String,
    size: androidx.compose.ui.unit.Dp,
    enabled: Boolean = true,
    active: Boolean = false,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val accent = MyTubeTheme.colors.accent
    Box(
        modifier = Modifier
            .size(size)
            .tvFocusablePill(
                shape = CircleShape,
                onFocused = onFocused,
                onClick = { if (enabled) onClick() },
            )
            .background(if (active) accent.copy(alpha = 0.35f) else Color.White.copy(alpha = if (enabled) 0.14f else 0.05f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(size * 0.52f),
            tint = when {
                !enabled -> Color.White.copy(alpha = 0.35f)
                active -> accent
                else -> Color.White
            },
        )
    }
}
