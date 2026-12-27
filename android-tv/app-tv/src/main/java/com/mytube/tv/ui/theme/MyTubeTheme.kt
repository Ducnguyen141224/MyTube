package com.mytube.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Shapes
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** Exact YouTube on TV (Cobalt 2025/2026) palette & layout tokens. */
object TvTokens {
    // Core surfaces
    val BackgroundDark = Color(0xFF0F0F0F)
    val BackgroundOled = Color(0xFF000000)
    val SurfaceElevated = Color(0xFF212121)
    val SurfaceElevatedOled = Color(0xFF141414)
    val SurfaceHigher = Color(0xFF282828)
    val SurfaceHighest = Color(0xFF343434)
    val TextPrimary = Color(0xFFF1F1F1)
    val TextSecondary = Color(0xFFAAAAAA)
    val TextTertiary = Color(0xFF717171)
    val LiveRed = Color(0xFFCC0000)
    val Scrim = Color(0xCC000000)

    // 7 selectable accents (default YouTube Red #FF0033)
    val Accents: List<Pair<String, Long>> = listOf(
        "red" to 0xFFFF0033L,
        "pink" to 0xFFF0307EL,
        "purple" to 0xFFAB47BCL,
        "blue" to 0xFF3EA6FFL,
        "teal" to 0xFF00BFA5L,
        "green" to 0xFF2BA640L,
        "amber" to 0xFFFFA000L,
    )

    // Safe overscan padding on 1080p baseline
    val OverscanHorizontal: Dp = 48.dp
    val OverscanVertical: Dp = 27.dp

    // Collapsible left navigation rail geometry
    val RailCollapsedWidth: Dp = 72.dp
    val RailExpandedWidth: Dp = 248.dp

    // Card & focus geometry
    val CardFocusScale: Float = 1.06f
    val FocusBorderWidth: Dp = 2.dp
    val CardCornerRadius: Dp = 14.dp
    val ShelfSpacing: Dp = 24.dp
    val CardGap: Dp = 18.dp
}

@Immutable
data class MyTubeExtraColors(
    val isOled: Boolean,
    val background: Color,
    val surfaceElevated: Color,
    val surfaceHigher: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val onAccent: Color,
    val chipBg: Color,
    val chipSelectedBg: Color,
    val chipSelectedFg: Color,
    val divider: Color,
    val skeleton: Color,
    val badgeBg: Color,
    val live: Color,
    val subscribeBg: Color,
    val subscribeFg: Color,
    val focusBorder: Color,
    val incognitoBadge: Color,
    val oledEnabled: Boolean,
)

val LocalMyTubeColors = staticCompositionLocalOf {
    MyTubeExtraColors(
        isOled = false,
        background = TvTokens.BackgroundDark,
        surfaceElevated = TvTokens.SurfaceElevated,
        surfaceHigher = TvTokens.SurfaceHigher,
        textPrimary = TvTokens.TextPrimary,
        textSecondary = TvTokens.TextSecondary,
        textTertiary = TvTokens.TextTertiary,
        accent = Color(0xFFFF0033),
        onAccent = Color.White,
        chipBg = Color.White.copy(alpha = 0.12f),
        chipSelectedBg = Color(0xFFF1F1F1),
        chipSelectedFg = Color(0xFF0F0F0F),
        divider = Color.White.copy(alpha = 0.12f),
        skeleton = Color.White.copy(alpha = 0.08f),
        badgeBg = Color.Black.copy(alpha = 0.84f),
        live = TvTokens.LiveRed,
        subscribeBg = Color(0xFFF1F1F1),
        subscribeFg = Color(0xFF0F0F0F),
        focusBorder = Color.White,
        incognitoBadge = Color(0xFF3EA6FF),
        oledEnabled = false,
    )
}

object MyTubeTheme {
    val colors: MyTubeExtraColors
        @Composable get() = LocalMyTubeColors.current
}

/** 10-foot viewing typography scale optimized for 1080p/4K TV screens viewed at 3 meters. */
val MyTubeTypography = Typography(
    displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

val MyTubeShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun onColorFor(color: Color): Color =
    if (color.luminance() > 0.55f) Color(0xFF0F0F0F) else Color.White

private fun buildColorScheme(accent: Color, oledBlack: Boolean): ColorScheme {
    val bg = if (oledBlack) TvTokens.BackgroundOled else TvTokens.BackgroundDark
    val surface = if (oledBlack) TvTokens.SurfaceElevatedOled else TvTokens.SurfaceElevated
    val surfaceHigh = if (oledBlack) Color(0xFF1F1F1F) else TvTokens.SurfaceHigher
    return darkColorScheme(
        primary = accent,
        onPrimary = onColorFor(accent),
        primaryContainer = accent.copy(alpha = 0.24f),
        onPrimaryContainer = TvTokens.TextPrimary,
        secondary = Color(0xFF3EA6FF),
        onSecondary = Color(0xFF0F0F0F),
        secondaryContainer = surfaceHigh,
        onSecondaryContainer = TvTokens.TextPrimary,
        tertiary = accent,
        background = bg,
        onBackground = TvTokens.TextPrimary,
        surface = surface,
        onSurface = TvTokens.TextPrimary,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = TvTokens.TextSecondary,
        border = Color.White.copy(alpha = 0.14f),
        borderVariant = Color.White.copy(alpha = 0.08f),
        error = Color(0xFFFF6B6B),
        scrim = Color.Black,
    )
}

@Composable
fun MyTubeTvTheme(
    accentArgb: Long = 0xFFFF0033L,
    oledBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val accent = Color(accentArgb)
    val bg = if (oledBlack) TvTokens.BackgroundOled else TvTokens.BackgroundDark
    val surface = if (oledBlack) TvTokens.SurfaceElevatedOled else TvTokens.SurfaceElevated
    val surfaceHigh = if (oledBlack) Color(0xFF1F1F1F) else TvTokens.SurfaceHigher
    val extra = MyTubeExtraColors(
        isOled = oledBlack,
        background = bg,
        surfaceElevated = surface,
        surfaceHigher = surfaceHigh,
        textPrimary = TvTokens.TextPrimary,
        textSecondary = TvTokens.TextSecondary,
        textTertiary = TvTokens.TextTertiary,
        accent = accent,
        onAccent = onColorFor(accent),
        chipBg = Color.White.copy(alpha = 0.12f),
        chipSelectedBg = Color(0xFFF1F1F1),
        chipSelectedFg = Color(0xFF0F0F0F),
        divider = Color.White.copy(alpha = 0.12f),
        skeleton = Color.White.copy(alpha = 0.08f),
        badgeBg = Color.Black.copy(alpha = 0.84f),
        live = TvTokens.LiveRed,
        subscribeBg = Color(0xFFF1F1F1),
        subscribeFg = Color(0xFF0F0F0F),
        focusBorder = Color.White,
        incognitoBadge = Color(0xFF3EA6FF),
        oledEnabled = oledBlack,
    )
    CompositionLocalProvider(LocalMyTubeColors provides extra) {
        MaterialTheme(
            colorScheme = buildColorScheme(accent, oledBlack),
            typography = MyTubeTypography,
            shapes = MyTubeShapes,
            content = content,
        )
    }
}
