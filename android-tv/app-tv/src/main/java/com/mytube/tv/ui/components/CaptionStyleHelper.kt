package com.mytube.tv.ui.components

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat

/** Applies TV-readable subtitle styling (size multiplier, background box, edge outline). */
@UnstableApi
object CaptionStyleHelper {
    fun buildStyle(
        foregroundColor: Int = AndroidColor.WHITE,
        backgroundColor: Int = AndroidColor.argb(196, 0, 0, 0),
        edgeType: Int = CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
        edgeColor: Int = AndroidColor.BLACK,
        typeface: Typeface = Typeface.DEFAULT,
    ): CaptionStyleCompat = CaptionStyleCompat(
        foregroundColor,
        backgroundColor,
        AndroidColor.TRANSPARENT,
        edgeType,
        edgeColor,
        typeface,
    )

    fun textSizeFraction(scalePreset: Int): Float = when (scalePreset) {
        0 -> 0.042f // Small
        2 -> 0.068f // Large
        3 -> 0.082f // Extra Large
        else -> 0.0533f // Default 10-foot TV comfortable size
    }
}
