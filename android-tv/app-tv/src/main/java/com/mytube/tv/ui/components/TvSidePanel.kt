package com.mytube.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.ui.theme.MyTubeTheme

/**
 * Right-anchored solid/opaque panel matching YouTube on TV 2025/2026 (460.dp wide):
 * keeps the underlying SurfaceView playing without recreating or resizing it,
 * requests focus into the panel on open, and restores [returnFocusRequester] on close (A04).
 */
@Composable
fun TvSidePanel(
    visible: Boolean,
    title: String,
    closeContentDescription: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 460.dp,
    returnFocusRequester: FocusRequester? = null,
    headerExtra: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MyTubeTheme.colors
    val panelBg = if (colors.isOled) Color(0xFA0A0A0A) else Color(0xFA161616)
    val closeFocus = remember { FocusRequester() }
    var wasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (visible && !wasVisible) {
            runCatching { closeFocus.requestFocus() }
        } else if (!visible && wasVisible) {
            returnFocusRequester?.let { runCatching { it.requestFocus() } }
        }
        wasVisible = visible
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(200)) { it } + fadeIn(tween(180)),
        exit = slideOutHorizontally(tween(160)) { it } + fadeOut(tween(140)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(width)
                .fillMaxHeight()
                .background(panelBg)
                .border(1.dp, Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 24.dp, vertical = 27.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .focusRequester(closeFocus)
                        .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = onClose)
                        .background(Color.White.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, closeContentDescription, Modifier.size(20.dp), tint = colors.textPrimary)
                }
            }
            if (headerExtra != null) {
                Box(Modifier.padding(top = 12.dp)) { headerExtra() }
            }
            Box(
                Modifier
                    .padding(vertical = 12.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.divider),
            )
            content()
        }
    }
}

/** Compact pill tab bar used inside unified Description/Chapters/Metadata and Comments panels. */
@Composable
fun TvPanelTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .tvFocusablePill(shape = RoundedCornerShape(20.dp), onClick = { onSelect(index) })
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (selected) colors.chipSelectedBg else colors.chipBg)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.chipSelectedFg else colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
