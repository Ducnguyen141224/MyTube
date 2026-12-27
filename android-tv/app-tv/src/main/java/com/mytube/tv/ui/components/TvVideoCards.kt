package com.mytube.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import com.mytube.tv.util.TvFormat
import kotlin.math.abs

/** Lightweight immutable card model for zero-allocation Compose rendering. */
@Immutable
data class TvCardVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val channelUrl: String,
    val channelAvatar: String?,
    val thumbnailUrl: String,
    val durationSec: Long,
    val metaText: String,
    val isLive: Boolean = false,
    val isUpcoming: Boolean = false,
    val isShort: Boolean = false,
    val resumeProgress: Float = 0f,
    val liveBadgeText: String = "",
    val upcomingBadgeText: String = "",
    val shortsBadgeText: String = "Shorts",
    val verified: Boolean = false,
)

@Immutable
data class TvCardChannel(
    val url: String,
    val name: String,
    val avatarUrl: String?,
    val metaText: String,
    val verified: Boolean = false,
)

@Immutable
data class TvCardPlaylist(
    val url: String,
    val title: String,
    val uploader: String,
    val thumbnailUrl: String?,
    val count: Long,
    val metaText: String,
)

private val AVATAR_PALETTE = listOf(
    Color(0xFFC62828),
    Color(0xFFAD1457),
    Color(0xFF6A1B9A),
    Color(0xFF283593),
    Color(0xFF1565C0),
    Color(0xFF00695C),
    Color(0xFF2E7D32),
    Color(0xFFEF6C00),
    Color(0xFF4E342E),
    Color(0xFF37474F),
)

internal fun avatarColorFor(seed: String): Color {
    if (seed.isBlank()) return Color(0xFF3A3A3A)
    var h = 0
    for (ch in seed) h = 31 * h + ch.code
    return AVATAR_PALETTE[abs(h) % AVATAR_PALETTE.size]
}

internal fun channelInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

/**
 * Crisp circular channel avatar with deterministic colored initials placeholder
 * so no card, shelf, or channel chip ever renders a dead empty grey circle.
 */
@Composable
fun TvAvatar(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    name: String = "",
) {
    var loadFailed by remember(url) { mutableStateOf(false) }
    val showFallback = url.isNullOrBlank() || loadFailed
    val bgColor = remember(name) { avatarColorFor(name) }
    val initials = remember(name) { channelInitials(name) }
    val fontSize = remember(size) { (size.value * 0.38f).coerceIn(10f, 34f).sp }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (showFallback) bgColor else MyTubeTheme.colors.surfaceHigher),
        contentAlignment = Alignment.Center,
    ) {
        if (name.isNotBlank()) {
            Text(
                text = initials,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        if (!url.isNullOrBlank() && !loadFailed) {
            AsyncImage(
                model = url,
                contentDescription = name.ifBlank { null },
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Authentic YouTube on TV (Cobalt 2025/2026) widescreen 16:9 card:
 * - Default width `316.dp` (crisp 3 cards across on 960dp TV viewport w/ right peek)
 * - Smooth `12.dp` rounded thumbnail with crisp `2.5.dp` white focus border on the thumbnail
 * - Subtle `#1F1F1F` focused card lift + GPU-only `graphicsLayer { scaleX; scaleY = 1.05f }`
 * - Flush `#FF0033` resume progress bar, bold 2-line title, verified check, clean metadata
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvVideoShelfCard(
    video: TvCardVideo,
    modifier: Modifier = Modifier,
    width: Dp = 316.dp,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "ytCardScale",
    )
    val thumbShape = RoundedCornerShape(12.dp)
    val cardShape = RoundedCornerShape(14.dp)
    val focusedLiftBg = if (colors.isOled) Color(0xFF1A1A1A) else Color(0xFF1F1F1F)

    Column(
        modifier = modifier
            .width(width)
            .zIndex(if (focused) 2f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = if (focused) 16.dp.toPx() else 0f
                shape = cardShape
                clip = false
            }
            .clip(cardShape)
            .background(if (focused) focusedLiftBg else Color.Transparent)
            .onFocusChanged { state ->
                focused = state.isFocused || state.hasFocus
                if (state.isFocused) onFocused?.invoke()
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(bottom = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(thumbShape)
                .background(colors.skeleton)
                .border(
                    width = if (focused) 2.5.dp else 0.dp,
                    color = if (focused) Color.White else Color.Transparent,
                    shape = thumbShape,
                ),
        ) {
            AsyncImage(
                model = video.thumbnailUrl,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            // Bottom-right duration / LIVE / upcoming badge
            val badge = when {
                video.isLive -> video.liveBadgeText
                video.isUpcoming -> video.upcomingBadgeText
                video.durationSec > 0L -> TvFormat.duration(video.durationSec)
                video.isShort -> video.shortsBadgeText
                else -> null
            }
            if (!badge.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 8.dp, vertical = if (video.resumeProgress > 0.01f) 10.dp else 8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (video.isLive) colors.live else colors.badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (video.isLive) {
                        Icon(Icons.Filled.Sensors, null, Modifier.size(12.dp), tint = Color.White)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(badge, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Flush YouTube-red resume progress bar on bottom edge
            if (video.resumeProgress > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(video.resumeProgress.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(colors.accent),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TvAvatar(url = video.channelAvatar, size = 38.dp, name = video.channelName)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    color = if (focused) Color.White else colors.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (focused) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = video.channelName,
                        color = if (focused) Color(0xFFD4D4D4) else colors.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (video.verified) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(13.dp), tint = colors.textSecondary)
                    }
                }
                if (video.metaText.isNotBlank()) {
                    Text(
                        text = video.metaText,
                        color = if (focused) Color(0xFFBDBDBD) else colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Vertical 9:16 Shorts shelf card with crisp white focus frame. */
@Composable
fun TvShortCard(
    video: TvCardVideo,
    modifier: Modifier = Modifier,
    width: Dp = 186.dp,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Box(
        modifier = modifier
            .width(width)
            .aspectRatio(9f / 16f)
            .tvFocusableCard(
                shape = RoundedCornerShape(12.dp),
                focusedScale = 1.05f,
                borderWidth = 2.5.dp,
                onFocused = onFocused,
                onClick = onClick,
            )
            .background(colors.skeleton),
    ) {
        AsyncImage(
            model = video.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${video.id}/oar2.jpg" },
            contentDescription = video.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.50f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.86f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp),
        ) {
            Text(
                text = video.title,
                color = Color.White,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (video.metaText.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = video.metaText,
                    color = Color.White.copy(alpha = 0.84f),
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Focusable TV Channel card for Search, Subscriptions, and Library. */
@Composable
fun TvChannelCard(
    channel: TvCardChannel,
    modifier: Modifier = Modifier,
    width: Dp = 264.dp,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier
            .width(width)
            .tvFocusableCard(
                shape = RoundedCornerShape(16.dp),
                focusedScale = 1.05f,
                borderWidth = 2.5.dp,
                onClick = onClick,
            )
            .background(colors.surfaceElevated)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TvAvatar(url = channel.avatarUrl, size = 76.dp, name = channel.name)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = channel.name,
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (channel.verified) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(14.dp), tint = colors.textSecondary)
            }
        }
        if (channel.metaText.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = channel.metaText,
                color = colors.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Focusable stacked TV Playlist card. */
@Composable
fun TvPlaylistCard(
    playlist: TvCardPlaylist,
    modifier: Modifier = Modifier,
    width: Dp = 304.dp,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier
            .width(width)
            .tvFocusableCard(
                shape = RoundedCornerShape(12.dp),
                focusedScale = 1.05f,
                borderWidth = 2.5.dp,
                onClick = onClick,
            )
            .background(colors.background)
            .padding(bottom = 10.dp),
    ) {
        // Stacked playlist bar header
        Box(
            Modifier
                .padding(horizontal = 14.dp)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                .background(Color.White.copy(alpha = 0.28f)),
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.skeleton),
        ) {
            if (!playlist.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = playlist.thumbnailUrl,
                    contentDescription = playlist.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.badgeBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, Modifier.size(16.dp), tint = Color.White)
                if (playlist.count >= 0L) {
                    Spacer(Modifier.width(3.dp))
                    Text("${playlist.count}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = playlist.title,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (playlist.metaText.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = playlist.metaText,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Static lightweight skeleton card (avoids endless alpha animations on low-RAM TV boxes). */
@Composable
fun TvSkeletonCard(width: Dp = 316.dp) {
    val skeleton = MyTubeTheme.colors.skeleton
    Column(Modifier.width(width)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(skeleton),
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 8.dp)) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(skeleton))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth(0.88f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(skeleton))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(0.55f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(skeleton))
            }
        }
    }
}
