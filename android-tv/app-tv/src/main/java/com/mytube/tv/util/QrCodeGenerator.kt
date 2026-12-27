package com.mytube.tv.util

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.floor

/** Pure immutable QR matrix representation, safe for unit testing without Android graphics APIs. */
data class QrMatrix(
    val size: Int,
    private val modules: BooleanArray,
) {
    init {
        require(size > 0 && modules.size == size * size) {
            "Invalid QR matrix dimensions: size=$size, modules=${modules.size}"
        }
    }

    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        return size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

/** Lightweight QR encoder backed by zxing-core only (zero camera/MLKit bloat). */
object QrCodeGenerator {
    fun encode(content: String, margin: Int = 0): QrMatrix {
        require(content.isNotBlank()) { "QR content must not be blank" }
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to margin,
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val width = matrix.width
        val height = matrix.height
        val size = maxOf(width, height)
        val modules = BooleanArray(size * size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                modules[y * size + x] = matrix.get(x, y)
            }
        }
        return QrMatrix(size, modules)
    }
}

/** Renders a crisp vector QR code directly onto a Compose Canvas (zero bitmap allocations). */
@Composable
fun QrCodeCanvas(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 188.dp,
    quietZone: Dp = 12.dp,
    cornerRadius: Dp = 16.dp,
    foreground: Color = Color(0xFF0F0F0F),
    background: Color = Color.White,
) {
    val qr = remember(content) { runCatching { QrCodeGenerator.encode(content, margin = 0) }.getOrNull() }
    Canvas(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(background)
            .padding(quietZone),
    ) {
        val m = qr ?: return@Canvas
        val moduleSize = this.size.minDimension / m.size.toFloat()
        for (y in 0 until m.size) {
            for (x in 0 until m.size) {
                if (m[x, y]) {
                    val left = floor(x * moduleSize)
                    val top = floor(y * moduleSize)
                    val right = floor((x + 1) * moduleSize) + 0.5f
                    val bottom = floor((y + 1) * moduleSize) + 0.5f
                    drawRect(
                        color = foreground,
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top),
                    )
                }
            }
        }
    }
}
