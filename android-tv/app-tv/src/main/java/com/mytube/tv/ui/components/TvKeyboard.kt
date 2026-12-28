package com.mytube.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mytube.tv.ui.theme.MyTubeTheme

private val KEYBOARD_ROWS = listOf(
    listOf("a", "b", "c", "d", "e", "f", "g"),
    listOf("h", "i", "j", "k", "l", "m", "n"),
    listOf("o", "p", "q", "r", "s", "t", "u"),
    listOf("v", "w", "x", "y", "z", "0", "1"),
    listOf("2", "3", "4", "5", "6", "7", "8"),
    listOf("9", "-", "_", ".", "'", "&", "#"),
)

/**
 * Compact D-pad TV keyboard tuned for both 960x540dp small TV boxes and 1080p/4K screens (A09/A10):
 * All 6 rows + voice + action keys fit cleanly above overscan with accessible content descriptions.
 */
@Composable
fun TvSearchKeyboard(
    spaceLabel: String,
    backspaceLabel: String,
    clearLabel: String,
    searchLabel: String,
    voiceLabel: String,
    voiceAvailable: Boolean,
    onChar: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    modifier: Modifier = Modifier,
    entryFocus: FocusRequester? = null,
    leftFocus: FocusRequester? = null,
) {
    val colors = MyTubeTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (voiceAvailable) {
            Row(
                modifier = Modifier
                    .width(316.dp)
                    .tvFocusablePill(shape = RoundedCornerShape(10.dp), onClick = onVoice)
                    .semantics { contentDescription = voiceLabel }
                    .background(colors.surfaceElevated)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Mic, voiceLabel, Modifier.size(18.dp), tint = colors.accent)
                Spacer(Modifier.width(8.dp))
                Text(voiceLabel, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        KEYBOARD_ROWS.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEachIndexed { index, ch ->
                    var selected by remember { mutableStateOf(false) }
                    val entryModifier = if (ch == "a" && entryFocus != null) {
                        Modifier.focusRequester(entryFocus)
                    } else Modifier
                    val edgeModifier = if (index == 0 && leftFocus != null) {
                        Modifier.focusProperties { left = leftFocus }
                    } else Modifier
                    Box(
                        modifier = Modifier
                            .then(entryModifier)
                            .then(edgeModifier)
                            .onFocusChanged { selected = it.isFocused }
                            .width(41.dp)
                            .height(36.dp)
                            .tvFocusablePill(
                                shape = RoundedCornerShape(18.dp),
                                focusedScale = 1.07f,
                                onClick = { onChar(ch) },
                            )
                            .semantics { contentDescription = ch.uppercase() }
                            .background(if (selected) Color.White else colors.surfaceElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = ch.uppercase(),
                            color = if (selected) Color.Black else colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier
                    .width(146.dp)
                    .height(38.dp)
                    .tvFocusablePill(shape = RoundedCornerShape(7.dp), onClick = { onChar(" ") })
                    .semantics { contentDescription = spaceLabel }
                    .background(colors.surfaceElevated),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.SpaceBar, spaceLabel, Modifier.size(16.dp), tint = colors.textPrimary)
                Spacer(Modifier.width(4.dp))
                Text(spaceLabel, color = colors.textPrimary, fontSize = 12.sp)
            }
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(38.dp)
                    .tvFocusablePill(shape = RoundedCornerShape(7.dp), onClick = onBackspace)
                    .semantics { contentDescription = backspaceLabel }
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.Backspace, backspaceLabel, Modifier.size(17.dp), tint = colors.textPrimary)
            }
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(38.dp)
                    .tvFocusablePill(shape = RoundedCornerShape(7.dp), onClick = onClear)
                    .semantics { contentDescription = clearLabel }
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Clear, clearLabel, Modifier.size(17.dp), tint = colors.textPrimary)
            }
        }
        Row(
            modifier = Modifier.width(316.dp).height(38.dp)
                .tvFocusablePill(shape = RoundedCornerShape(22.dp), onClick = onSearch)
                .background(colors.chipSelectedBg),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(19.dp), tint = colors.chipSelectedFg)
            Spacer(Modifier.width(8.dp))
            Text(searchLabel, color = colors.chipSelectedFg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
