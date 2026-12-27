package com.mytube.tv.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens
import com.mytube.tv.util.TvFormat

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

/** Crisp circular avatar with subtle fallback backing for low-RAM TV rendering. */
@Composable
fun TvAvatar(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MyTubeTheme.colors.surfaceHigher),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * YouTube on TV 2025/2026 horizontal 16:9 card with GPU transform-only focus scale (1.06x)
 * and crisp 2.dp white border.
 */
@Composable
fun TvVideoShelfCard(
    video: TvCardVideo,
    width: Dp = 296.dp,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier
            .width(width)
            .tvFocusableCard(
                shape = RoundedCornerShape(TvTokens.CardCornerRadius),
                onFocused = onFocused,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .background(colors.background)
            .padding(bottom = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(TvTokens.CardCornerRadius))
                .background(colors.skeleton),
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
                        .padding(8.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (video.isLive) colors.live else colors.badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (video.isLive) {
                        Icon(Icons.Filled.Sensors, null, Modifier.size(12.dp), tint = Color.White)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(badge, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Smart resume progress bar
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
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TvAvatar(video.channelAvatar, 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = video.channelName,
                        color = colors.textSecondary,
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
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Vertical 9:16 Shorts shelf card. */
@Composable
fun TvShortCard(
    video: TvCardVideo,
    width: Dp = 186.dp,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    Box(
        modifier = modifier
            .width(width)
            .aspectRatio(9f / 16f)
            .tvFocusableCard(
                shape = RoundedCornerShape(TvTokens.CardCornerRadius),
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
                        0.52f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.85f),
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
                    color = Color.White.copy(alpha = 0.82f),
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
    width: Dp = 264.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier
            .width(width)
            .tvFocusableCard(
                shape = RoundedCornerShape(16.dp),
                onClick = onClick,
            )
            .background(colors.surfaceElevated)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TvAvatar(channel.avatarUrl, 76.dp)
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
    width: Dp = 296.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier
            .width(width)
            .tvFocusableCard(
                shape = RoundedCornerShape(TvTokens.CardCornerRadius),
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
                .clip(RoundedCornerShape(TvTokens.CardCornerRadius))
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
                    .clip(RoundedCornerShape(5.dp))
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
                fontWeight = FontWeight.Medium,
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
fun TvSkeletonCard(width: Dp = 296.dp) {
    val skeleton = MyTubeTheme.colors.skeleton
    Column(Modifier.width(width)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(TvTokens.CardCornerRadius))
                .background(skeleton),
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 6.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(skeleton))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth(0.88f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(skeleton))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(0.55f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(skeleton))
            }
        }
    }
}
