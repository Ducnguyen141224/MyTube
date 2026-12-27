package com.mytube.tv.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.mytube.tv.ui.theme.TvTokens
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Low-cost ambient glow rendered via a single radial gradient Canvas behind the player/music art.
 * Disabled by default on low-RAM devices so 1–2 GB TV boxes stay locked at 60 fps.
 */
@Composable
fun AmbientGlowLayer(
    enabled: Boolean,
    accentColor: Color,
    secondaryColor: Color = Color(0xFF1F2A44),
    alpha: Float = 0.28f,
    modifier: Modifier = Modifier,
) {
    if (!enabled) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val center = Offset(size.width * 0.5f, size.height * 0.45f)
        val radius = maxOf(size.width, size.height) * 0.65f
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = alpha),
                    secondaryColor.copy(alpha = alpha * 0.45f),
                    Color.Transparent,
                ),
                center = center,
                radius = radius,
            ),
        )
    }
}

/**
 * True OLED Black pixel-shifting screensaver shown after 2 min of idle or Music/Audio-only playback
 * to prevent burn-in on LG/Sony/Samsung OLED panels. Any key press dismisses immediately.
 */
@Composable
fun OledScreensaverOverlay(
    visible: Boolean,
    title: String,
    subtitle: String,
    artworkUrl: String?,
    timeText: String,
    hintText: String,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val transition = rememberInfiniteTransition(label = "oledShift")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 120_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "oledPhase",
    )
    // Slow Lissajous drift (±42 px X, ±24 px Y) keeps OLED subpixels evenly worn
    val shiftX = (sin(phase) * 42f).roundToInt()
    val shiftY = (cos(phase * 1.5f) * 24f).roundToInt()
    val dimArtwork = remember(artworkUrl) { artworkUrl }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusable()
            .clickable(onClick = onDismiss)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.offset { IntOffset(shiftX, shiftY) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!dimArtwork.isNullOrBlank()) {
                AsyncImage(
                    model = dimArtwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(168.dp)
                        .clip(RoundedCornerShape(18.dp)),
                    alpha = 0.55f,
                )
                Spacer(Modifier.height(24.dp))
            }
            if (timeText.isNotBlank()) {
                Text(
                    text = timeText,
                    color = Color.White.copy(alpha = 0.36f),
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Light,
                )
                Spacer(Modifier.height(12.dp))
            }
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    color = TvTokens.TextPrimary.copy(alpha = 0.62f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    color = TvTokens.TextSecondary.copy(alpha = 0.45f),
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hintText.isNotBlank()) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = hintText,
                    color = Color.White.copy(alpha = 0.25f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}
