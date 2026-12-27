package com.mytube.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mytube.tv.ui.theme.MyTubeTheme

@Immutable
data class LiveChatRowUi(
    val id: String,
    val author: String,
    val message: String,
    val avatarUrl: String? = null,
    val badgeRole: String? = null, // "owner" | "moderator" | "member" | null
    val amountText: String? = null,
)

/** Read-only Live Chat list with YouTube role colors (Owner gold, Moderator blue, Member green). */
@Composable
fun LiveChatList(
    messages: List<LiveChatRowUi>,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    if (messages.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(emptyText, color = colors.textSecondary, fontSize = 15.sp)
        }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(messages, key = { idx, item -> "${item.id}_$idx" }) { _, msg ->
            val roleColor = when (msg.badgeRole?.lowercase()) {
                "owner" -> Color(0xFFFFD600)
                "moderator" -> Color(0xFF5E84F1)
                "member" -> Color(0xFF2BA640)
                else -> colors.textSecondary
            }
            val isSuper = !msg.amountText.isNullOrBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSuper) Color(0xFF2A2108) else Color.Transparent)
                    .then(
                        if (isSuper) Modifier.border(1.dp, Color(0xFFFFC107).copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        else Modifier,
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                TvAvatar(url = msg.avatarUrl, size = 28.dp, name = msg.author)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val line = buildAnnotatedString {
                        withStyle(SpanStyle(color = roleColor, fontWeight = FontWeight.SemiBold)) {
                            append(msg.author)
                        }
                        if (isSuper) {
                            append("  ")
                            withStyle(SpanStyle(color = Color(0xFFFFD600), fontWeight = FontWeight.Bold)) {
                                append(msg.amountText!!)
                            }
                        }
                        append("  ")
                        withStyle(SpanStyle(color = colors.textPrimary)) {
                            append(msg.message)
                        }
                    }
                    Text(line, fontSize = 14.sp, lineHeight = 19.sp)
                }
            }
        }
    }
}
