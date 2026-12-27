package com.mytube.tv.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.mytube.tv.player.StoryboardCache
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.util.TvFormat
import kotlin.math.roundToInt

@Immutable
data class SeekbarChapterUi(
    val startMs: Long,
    val title: String,
)

@Immutable
data class SeekbarSegmentUi(
    val startMs: Long,
    val endMs: Long,
    val categoryId: String,
    val isHighlight: Boolean = false,
)

@Immutable
data class SeekbarHeatmapPointUi(
    val startMs: Long,
    val intensity: Double,
)

@Immutable
data class SeekbarStoryboardUi(
    val urls: List<String>,
    val frameWidth: Int,
    val frameHeight: Int,
    val framesPerPageX: Int,
    val framesPerPageY: Int,
    val frameDurationMs: Long,
    val totalCount: Int,
)

/**
 * YouTube on TV 2025/2026 seekbar:
 * - Seekbar-first D-pad focus (Left/Right immediately seeks -10s/+10s, hold accelerates!)
 * - Chapter gap cuts
 * - All 11 SponsorBlock category color bands
 * - Most Replayed heatmap curve rendered directly above the track
 * - Storyboard preview bubble backed by bounded 16 MB [StoryboardCache]
 */
@Composable
fun TvSeekbar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    scrubMs: Long?,
    chapters: List<SeekbarChapterUi>,
    segments: List<SeekbarSegmentUi>,
    heatmap: List<SeekbarHeatmapPointUi>,
    storyboards: List<SeekbarStoryboardUi>,
    focusRequester: FocusRequester,
    isFocused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onScrubStep: (direction: Int, repeatCount: Int) -> Unit,
    onScrubCommit: () -> Unit,
    onMoveDownToControls: () -> Unit,
    onConfirmPlayPause: () -> Unit,
    showHeatmap: Boolean = true,
    showStoryboard: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    val safeDur = durationMs.coerceAtLeast(1L)
    val shownMs = (scrubMs ?: positionMs).coerceIn(0L, safeDur)
    val shownFraction = shownMs.toFloat() / safeDur.toFloat()
    val bufferedFraction = (bufferedMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)

    val trackHeight by animateDpAsState(
        targetValue = when {
            scrubMs != null -> 8.dp
            isFocused -> 6.dp
            else -> 4.dp
        },
        animationSpec = tween(120),
        label = "seekTrackH",
    )
    val thumbRadius by animateDpAsState(
        targetValue = when {
            scrubMs != null -> 11.dp
            isFocused -> 9.dp
            else -> 0.dp
        },
        animationSpec = tween(120),
        label = "seekThumbR",
    )
    val heatmapAlpha by animateFloatAsState(
        targetValue = if (showHeatmap && (isFocused || scrubMs != null)) 0.85f else 0.35f,
        animationSpec = tween(150),
        label = "heatAlpha",
    )

    val chapterFractions = remember(chapters, safeDur) {
        chapters.map { it.startMs.toFloat() / safeDur.toFloat() }
    }
    val sponsorBands = remember(segments, safeDur) {
        SeekbarMath.projectSponsorBands(
            segments = segments.map { Triple(it.startMs, it.endMs, it.categoryId) },
            durationMs = safeDur,
        )
    }
    val normalizedHeatmap = remember(heatmap, safeDur) {
        SeekbarMath.normalizeHeatmap(
            rawPoints = heatmap.map { it.startMs to it.intensity },
            durationMs = safeDur,
            maxSamples = 100,
        )
    }
    val bestStoryboard = remember(storyboards) {
        val idx = SeekbarMath.pickStoryboardIndex(storyboards.map { it.frameWidth }, targetWidth = 240)
        storyboards.getOrNull(idx)
    }
    val activeChapter = remember(chapters, shownMs) {
        val idx = SeekbarMath.nearestChapterIndex(chapters.map { it.startMs }, shownMs)
        chapters.getOrNull(idx)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .focusable()
            .onKeyEvent { event ->
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (event.type == KeyEventType.KeyDown) onScrubStep(-1, event.nativeKeyEvent.repeatCount)
                        else if (event.type == KeyEventType.KeyUp) onScrubCommit()
                        true
                    }
                    Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) onScrubStep(1, event.nativeKeyEvent.repeatCount)
                        else if (event.type == KeyEventType.KeyUp) onScrubCommit()
                        true
                    }
                    Key.DirectionDown -> {
                        if (event.type == KeyEventType.KeyDown) onMoveDownToControls()
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            if (scrubMs != null) onScrubCommit() else onConfirmPlayPause()
                        }
                        true
                    }
                    else -> false
                }
            },
    ) {
        val totalWidthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
        val previewMaxWidthPx = with(LocalDensity.current) { 216.dp.toPx() }
        val previewX = (shownFraction * totalWidthPx - previewMaxWidthPx / 2f)
            .coerceIn(0f, (totalWidthPx - previewMaxWidthPx).coerceAtLeast(0f))
            .roundToInt()

        Column(Modifier.fillMaxWidth()) {
            // Storyboard preview floating bubble above the seekbar while focused/scrubbing
            if (scrubMs != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (showStoryboard && bestStoryboard != null) 168.dp else 56.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .offset { IntOffset(previewX, 0) }
                            .widthIn(max = 216.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (showStoryboard && bestStoryboard != null) {
                            StoryboardThumbnail(
                                board = bestStoryboard,
                                positionMs = shownMs,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(2.dp, Color.White, RoundedCornerShape(10.dp)),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        if (activeChapter != null) {
                            Text(
                                text = activeChapter.title,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = TvFormat.position(shownMs),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.72f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            // Most Replayed heatmap curve + main seekbar track
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                val w = size.width
                val trackH = trackHeight.toPx()
                val trackCenterY = size.height - 16.dp.toPx()
                val trackTopY = trackCenterY - trackH / 2f
                val gapFraction = 2.5.dp.toPx() / w.coerceAtLeast(1f)

                // Heatmap curve above track
                if (showHeatmap && normalizedHeatmap.size >= 2) {
                    val heatHeight = 20.dp.toPx()
                    val baseY = trackTopY - 3.dp.toPx()
                    val fillPath = Path().apply {
                        moveTo(normalizedHeatmap.first().x * w, baseY)
                        normalizedHeatmap.forEach { pt ->
                            lineTo(pt.x * w, baseY - pt.intensity * heatHeight)
                        }
                        lineTo(normalizedHeatmap.last().x * w, baseY)
                        close()
                    }
                    drawPath(fillPath, color = Color.White.copy(alpha = 0.18f * heatmapAlpha), style = Fill)

                    val strokePath = Path().apply {
                        moveTo(normalizedHeatmap.first().x * w, baseY - normalizedHeatmap.first().intensity * heatHeight)
                        normalizedHeatmap.drop(1).forEach { pt ->
                            lineTo(pt.x * w, baseY - pt.intensity * heatHeight)
                        }
                    }
                    drawPath(strokePath, color = Color.White.copy(alpha = 0.55f * heatmapAlpha), style = Stroke(width = 1.5.dp.toPx()))
                }

                fun drawSlicedBar(from: Float, to: Float, color: Color) {
                    val slices = SeekbarMath.sliceAroundChapters(from, to, chapterFractions, gapFraction)
                    for (slice in slices) {
                        val sx = slice.startFraction * w
                        val ex = slice.endFraction * w
                        if (ex > sx) {
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(sx, trackTopY),
                                size = Size(ex - sx, trackH),
                                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                            )
                        }
                    }
                }

                // Background, buffered, and played ranges
                drawSlicedBar(0f, 1f, Color.White.copy(alpha = if (isFocused) 0.34f else 0.24f))
                drawSlicedBar(0f, bufferedFraction, Color.White.copy(alpha = 0.52f))
                drawSlicedBar(0f, shownFraction, colors.accent)

                // All 11 SponsorBlock color bands
                for (band in sponsorBands) {
                    val bandColor = Color(band.colorArgb)
                    if (band.isPoint) {
                        val cx = band.startFraction * w
                        drawRoundRect(
                            color = bandColor,
                            topLeft = Offset(cx - 2.5.dp.toPx(), trackTopY - 2.dp.toPx()),
                            size = Size(5.dp.toPx(), trackH + 4.dp.toPx()),
                            cornerRadius = CornerRadius(2.5.dp.toPx()),
                        )
                    } else {
                        val sx = band.startFraction * w
                        val ex = band.endFraction * w
                        drawRect(
                            color = bandColor.copy(alpha = 0.92f),
                            topLeft = Offset(sx, trackTopY),
                            size = Size((ex - sx).coerceAtLeast(3f), trackH),
                        )
                    }
                }

                // Crisp focus ring + thumb knob
                val r = thumbRadius.toPx()
                if (r > 0f) {
                    val cx = (shownFraction * w).coerceIn(r, (w - r).coerceAtLeast(r))
                    if (isFocused) {
                        drawCircle(
                            color = Color.White,
                            radius = r + 3.dp.toPx(),
                            center = Offset(cx, trackCenterY),
                        )
                    }
                    drawCircle(
                        color = colors.accent,
                        radius = r,
                        center = Offset(cx, trackCenterY),
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryboardThumbnail(
    board: SeekbarStoryboardUi,
    positionMs: Long,
    modifier: Modifier = Modifier,
) {
    val perPage = (board.framesPerPageX * board.framesPerPageY).coerceAtLeast(1)
    val index = SeekbarMath.storyboardFrameIndex(positionMs, board.frameDurationMs, board.totalCount)
    val page = (index / perPage).coerceIn(0, (board.urls.lastIndex).coerceAtLeast(0))
    val inPage = index % perPage
    val url = board.urls.getOrNull(page)
    val context = LocalContext.current

    val sheet by produceState<ImageBitmap?>(initialValue = url?.let { StoryboardCache.sheets.get(it) }, url) {
        if (url == null) {
            value = null
            return@produceState
        }
        val cached = StoryboardCache.sheets.get(url)
        if (cached != null) {
            value = cached
            return@produceState
        }
        val req = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false)
            .build()
        val result = runCatching { SingletonImageLoader.get(context).execute(req) }.getOrNull()
        if (result is SuccessResult) {
            val bmp = result.image.toBitmap().asImageBitmap()
            StoryboardCache.sheets.put(url, bmp)
            value = bmp
        }
    }

    val width = 192.dp
    val height = width * (board.frameHeight.coerceAtLeast(1).toFloat() / board.frameWidth.coerceAtLeast(1).toFloat())
    Canvas(modifier.size(width, height).background(Color.Black)) {
        val img = sheet ?: return@Canvas
        val cols = board.framesPerPageX.coerceAtLeast(1)
        val rows = board.framesPerPageY.coerceAtLeast(1)
        val col = inPage % cols
        val row = inPage / cols
        val fw = (img.width / cols).coerceAtLeast(1)
        val fh = (img.height / rows).coerceAtLeast(1)
        drawImage(
            image = img,
            srcOffset = IntOffset(col * fw, row * fh),
            srcSize = IntSize(fw, fh),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        )
    }
}
