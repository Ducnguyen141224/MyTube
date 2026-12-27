package com.mytube.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.ui.navigation.TvRoute
import com.mytube.tv.ui.theme.MyTubeTheme
import com.mytube.tv.ui.theme.TvTokens

data class RailNavLabels(
    val account: String,
    val search: String,
    val home: String,
    val subscriptions: String,
    val shorts: String,
    val music: String,
    val history: String,
    val library: String,
    val settings: String,
    val incognito: String,
    val lanCast: String,
)

/**
 * Collapsible YouTube on TV 2025/2026 left navigation rail:
 * Fixed layout width (`RailExpandedWidth`) with GPU-only `graphicsLayer { scaleX; alpha }`
 * backdrop & label animation — ZERO per-frame layout remeasure/thrashing!
 * v1.0.1 adds dedicated `Watched videos` (`TvRoute.History`) between Music and Library
 * plus an update badge dot on Settings when a newer release is available.
 */
@Composable
fun TvNavigationRail(
    currentRoute: TvRoute,
    expanded: Boolean,
    incognito: Boolean,
    hasUpdate: Boolean,
    accountName: String?,
    accountAvatarUrl: String?,
    labels: RailNavLabels,
    railFocusRequester: FocusRequester,
    onExpandChange: (Boolean) -> Unit,
    onNavigate: (TvRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTubeTheme.colors
    val collapsedScale = TvTokens.RailCollapsedWidth / TvTokens.RailExpandedWidth
    val bgScale by animateFloatAsState(
        targetValue = if (expanded) 1f else collapsedScale,
        animationSpec = tween(durationMillis = 180),
        label = "railScaleX",
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "railLabelAlpha",
    )
    val railBg = if (colors.isOled) {
        if (expanded) Color(0xF5080808) else Color(0xE6000000)
    } else {
        if (expanded) Color(0xFF18141C) else Color(0xE60F0F0F)
    }

    Box(
        modifier = modifier
            .width(TvTokens.RailExpandedWidth)
            .fillMaxHeight(),
    ) {
        // GPU transform-only expanding drawer background (no layout width animation!)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = bgScale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .background(railBg),
        )

        Column(
            modifier = Modifier
                .width(if (expanded) TvTokens.RailExpandedWidth else TvTokens.RailCollapsedWidth)
                .fillMaxHeight()
                .onFocusChanged { focusState ->
                    onExpandChange(focusState.hasFocus)
                }
                .padding(vertical = TvTokens.OverscanVertical, horizontal = 10.dp),
            horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            // Brand emblem / Incognito indicator
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (expanded) 10.dp else 0.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("▶", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                if (expanded) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "MyTube",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer { alpha = labelAlpha },
                    )
                }
            }

            if (incognito) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.incognitoBadge.copy(alpha = 0.22f))
                        .border(1.dp, colors.incognitoBadge.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .padding(horizontal = if (expanded) 10.dp else 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.VisibilityOff, labels.incognito, Modifier.size(16.dp), tint = colors.incognitoBadge)
                    if (expanded) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = labels.incognito,
                            color = colors.incognitoBadge,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.graphicsLayer { alpha = labelAlpha },
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            RailAccountItem(
                expanded = expanded,
                labelAlpha = labelAlpha,
                selected = currentRoute is TvRoute.Account,
                label = accountName ?: labels.account,
                avatarUrl = accountAvatarUrl,
                onClick = { onNavigate(TvRoute.Account) },
            )

            Spacer(Modifier.height(8.dp))

            val mainItems = listOf(
                Triple(TvRoute.Search(), Icons.Filled.Search, labels.search),
                Triple(TvRoute.Home, Icons.Filled.Home, labels.home),
                Triple(TvRoute.Subscriptions, Icons.Filled.Subscriptions, labels.subscriptions),
                Triple(TvRoute.Shorts(), Icons.Filled.Whatshot, labels.shorts),
                Triple(TvRoute.Music, Icons.Filled.MusicNote, labels.music),
                Triple(TvRoute.History, Icons.Filled.History, labels.history),
                Triple(TvRoute.Library, Icons.Filled.VideoLibrary, labels.library),
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                mainItems.forEach { (route, icon, label) ->
                    val isSelected = when {
                        route is TvRoute.Home && currentRoute is TvRoute.Home -> true
                        route is TvRoute.Search && currentRoute is TvRoute.Search -> true
                        route is TvRoute.Subscriptions && currentRoute is TvRoute.Subscriptions -> true
                        route is TvRoute.Shorts && currentRoute is TvRoute.Shorts -> true
                        route is TvRoute.Music && currentRoute is TvRoute.Music -> true
                        route is TvRoute.History && currentRoute is TvRoute.History -> true
                        route is TvRoute.Library && (currentRoute is TvRoute.Library || currentRoute is TvRoute.LocalPlaylist) -> true
                        else -> false
                    }
                    RailIconItem(
                        icon = icon,
                        label = label,
                        expanded = expanded,
                        labelAlpha = labelAlpha,
                        selected = isSelected,
                        onClick = { onNavigate(route) },
                        modifier = if (
                            (route is TvRoute.Home && currentRoute !is TvRoute.Search) ||
                            (route is TvRoute.Search && currentRoute is TvRoute.Search)
                        ) Modifier.focusRequester(railFocusRequester) else Modifier,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            RailIconItem(
                icon = Icons.Filled.Settings,
                label = labels.settings,
                expanded = expanded,
                labelAlpha = labelAlpha,
                selected = currentRoute is TvRoute.Settings,
                showBadgeDot = hasUpdate,
                onClick = { onNavigate(TvRoute.Settings(if (hasUpdate) "updates" else null)) },
            )
        }
    }
}

@Composable
private fun RailAccountItem(
    expanded: Boolean,
    labelAlpha: Float,
    selected: Boolean,
    label: String,
    avatarUrl: String?,
    onClick: () -> Unit,
) {
    val colors = MyTubeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusablePill(
                shape = RoundedCornerShape(14.dp),
                focusedScale = 1.03f,
                onClick = onClick,
            )
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .padding(horizontal = if (expanded) 10.dp else 0.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        if (!avatarUrl.isNullOrBlank()) {
            TvAvatar(url = avatarUrl, size = 32.dp, name = label, modifier = Modifier.clip(CircleShape))
        } else {
            Icon(Icons.Filled.AccountCircle, label, Modifier.size(32.dp), tint = colors.textPrimary)
        }
        if (expanded) {
            Spacer(Modifier.width(14.dp))
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = labelAlpha },
            )
        }
    }
}

@Composable
private fun RailIconItem(
    icon: ImageVector,
    label: String,
    expanded: Boolean,
    labelAlpha: Float,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBadgeDot: Boolean = false,
) {
    val colors = MyTubeTheme.colors
    val bg by animateColorAsState(
        targetValue = if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(140),
        label = "railItemBg",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .tvFocusablePill(
                shape = RoundedCornerShape(14.dp),
                focusedScale = 1.03f,
                onClick = onClick,
            )
            .background(bg)
            .padding(horizontal = if (expanded) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(23.dp),
                tint = if (selected) colors.textPrimary else colors.textSecondary,
            )
            if (showBadgeDot) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.width(16.dp))
            Text(
                text = label,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = labelAlpha },
            )
        }
    }
}
