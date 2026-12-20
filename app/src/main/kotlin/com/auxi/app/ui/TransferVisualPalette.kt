package com.auxi.app.ui

import android.graphics.Color as AndroidColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

internal data class TransferVisualPalette(val base: Color, val highlight: Color, val wake: Color, val accent: Color)

@Composable
internal fun transferVisualPalette(isSend: Boolean, colors: AuxiColors = auxiColors()): TransferVisualPalette {
    val base = if (isSend) colors.primary else lerp(colors.primary, colors.secondary, .25f)
    return remember(base) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(base.toArgb(), hsv)
        fun shifted(degrees: Float, saturation: Float, value: Float): Color =
            Color.hsv((hsv[0] + degrees + 360f) % 360f,
                (hsv[1] * saturation).coerceIn(0f, 1f), (hsv[2] * value).coerceIn(0f, 1f))
        TransferVisualPalette(base, lerp(base, Color.White, .55f),
            shifted(-18f, .88f, 1.15f), shifted(22f, .92f, 1.1f))
    }
}
