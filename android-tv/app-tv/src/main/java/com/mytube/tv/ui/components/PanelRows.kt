package com.mytube.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.util.TvFormat
import kotlin.math.roundToInt

@Immutable
data class EndScreenCardUi(
    val id: String,
    val title: String,
    val imageUrl: String?,
    val style: String, // "VIDEO" | "PLAYLIST" | "CHANNEL"
    val left: Float,
    val top: Float,
    val width: Float,
    val aspectRatio: Float,
)

/** YouTube EndScreen interactive overlay cards positioned safely over the final 20 seconds. */
@Composable
fun EndScreenOverlay(
    cards: List<EndScreenCardUi>,
    onSelect: (EndScreenCardUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fullW = with(density) { maxWidth.toPx() }
        val fullH = with(density) { maxHeight.toPx() }
        cards.take(4).forEach { card ->
            val cardW = (fullW * card.width.coerceIn(0.14f, 0.30f))
            val ratio = card.aspectRatio.takeIf { it > 0.2f } ?: (16f / 9f)
            val cardH = cardW / ratio
            val x = (fullW * card.left.coerceIn(0.05f, 0.72f)).roundToInt()
            val y = (fullH * card.top.coerceIn(0.12f, 0.68f)).roundToInt()
            val isChannel = card.style.equals("CHANNEL", ignoreCase = true)
            val cardShape = if (isChannel) CircleShape else RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .offset { IntOffset(x, y) }
                    .size(
                        width = with(density) { cardW.toDp() },
                        height = with(density) { cardH.toDp() },
                    )
                    .tvFocusableCard(shape = cardShape, focusedScale = 1.08f, onClick = { onSelect(card) })
                    .background(Color(0xDD141414)),
            ) {
                if (!card.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = card.imageUrl,
                        contentDescription = card.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!isChannel) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.74f))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = card.title,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Immutable
data class CommentRowUi(
    val id: String,
    val author: String,
    val avatarUrl: String?,
    val text: String,
    val publishedText: String,
    val likesText: String,
    val replyCountText: String,
    val pinned: Boolean = false,
    val isCreator: Boolean = false,
)

/** Clean D-pad scrollable comment cards for the right-side Watch/Shorts panel. */
@Composable
fun CommentsListPanel(
    comments: List<CommentRowUi>,
    emptyText: String,
    loadMoreLabel: String?,
    onLoadMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    if (comments.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = colors.textSecondary, fontSize = 15.sp)
        }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(comments, key = { it.id }) { comment ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceElevated.copy(alpha = 0.55f))
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                TvAvatar(url = comment.avatarUrl, size = 34.dp, name = comment.author)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (comment.pinned) {
                            Icon(Icons.Filled.PushPin, null, Modifier.size(13.dp), tint = colors.textSecondary)
                        }
                        Text(
                            text = comment.author,
                            color = if (comment.isCreator) colors.accent else colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (comment.publishedText.isNotBlank()) {
                            Text(comment.publishedText, color = colors.textTertiary, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = comment.text,
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    if (comment.likesText.isNotBlank() || comment.replyCountText.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (comment.likesText.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.ThumbUp, null, Modifier.size(13.dp), tint = colors.textSecondary)
                                    Spacer(Modifier.width(4.dp))
                                    Text(comment.likesText, color = colors.textSecondary, fontSize = 12.sp)
                                }
                            }
                            if (comment.replyCountText.isNotBlank()) {
                                Text(comment.replyCountText, color = Color(0xFF3EA6FF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
        if (loadMoreLabel != null && onLoadMore != null) {
            item(key = "load_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusablePill(shape = RoundedCornerShape(12.dp), onClick = onLoadMore)
                        .background(colors.chipBg)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(loadMoreLabel, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Focusable row for Chapters inside the unified Description/Chapters/Metadata panel. */
@Composable
fun ChapterItemRow(
    title: String,
    startSec: Long,
    thumbnailUrl: String?,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusablePill(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f, onClick = onClick)
            .background(if (active) colors.accent.copy(alpha = 0.22f) else colors.surfaceElevated.copy(alpha = 0.65f))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(96.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.skeleton),
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = TvFormat.duration(startSec),
                color = if (active) colors.accent else Color(0xFF3EA6FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** Simple focusable choice row with checkmark for Player Settings / Captions / Audio / Quality menus. */
@Composable
fun TvChoiceRow(
    label: String,
    subtitle: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusablePill(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f, onClick = onClick)
            .background(if (selected) Color.White.copy(alpha = 0.14f) else colors.surfaceElevated.copy(alpha = 0.5f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = colors.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = colors.accent)
        }
    }
}

/** Crisp toggle row for TV Settings & Player Settings panels. */
@Composable
fun TvToggleRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusablePill(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f, onClick = onToggle)
            .background(colors.surfaceElevated.copy(alpha = 0.65f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = colors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(if (checked) colors.accent else Color.White.copy(alpha = 0.22f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(13.dp)),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .padding(3.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}
