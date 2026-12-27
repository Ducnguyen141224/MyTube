package com.mytube.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mytube.tv.ui.theme.TvTokens

/**
 * GPU transform-only TV focus modifier:
 * - Zero layout re-measure/thrashing (uses graphicsLayer scaleX/scaleY + zIndex)
 * - Crisp 2.dp white border + soft shadow elevation on focus
 * - Handles D-pad Enter/Center tap & optional long-press (menu)
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tvFocusableCard(
    shape: Shape = RoundedCornerShape(TvTokens.CardCornerRadius),
    focusedScale: Float = TvTokens.CardFocusScale,
    borderWidth: Dp = TvTokens.FocusBorderWidth,
    borderColor: Color = Color.White,
    elevationDp: Dp = 14.dp,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = 160),
        label = "tvCardScale",
    )
    this
        .zIndex(if (focused) 2f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = if (focused) elevationDp.toPx() else 0f
            this.shape = shape
            clip = false
        }
        .border(
            width = borderWidth,
            color = if (focused) borderColor else Color.Transparent,
            shape = shape,
        )
        .clip(shape)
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
}

/** Lightweight transform-only pill/button focus state matching YouTube on TV crisp highlights. */
@Composable
fun Modifier.tvFocusablePill(
    shape: Shape = RoundedCornerShape(24.dp),
    focusedScale: Float = 1.05f,
    borderWidth: Dp = 2.dp,
    borderColor: Color = Color.White,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "tvPillScale",
    )
    return this
        .zIndex(if (focused) 2f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .border(
            width = borderWidth,
            color = if (focused) borderColor else Color.Transparent,
            shape = shape,
        )
        .clip(shape)
        .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
}

/** Handles D-pad Left/Right repeat acceleration directly without stealing vertical focus moves. */
fun Modifier.onDpadHorizontalRepeat(
    onStep: (direction: Int, repeatCount: Int) -> Unit,
    onRelease: () -> Unit = {},
): Modifier = this.onKeyEvent { event ->
    val dir = when (event.key) {
        Key.DirectionLeft -> -1
        Key.DirectionRight -> 1
        else -> return@onKeyEvent false
    }
    when (event.type) {
        KeyEventType.KeyDown -> {
            onStep(dir, event.nativeKeyEvent.repeatCount)
            true
        }
        KeyEventType.KeyUp -> {
            onRelease()
            true
        }
        else -> false
    }
}

/** Utility modifier to make non-clickable containers focusable for screen-level key capture. */
fun Modifier.tvKeySurface(): Modifier = this.focusable()
