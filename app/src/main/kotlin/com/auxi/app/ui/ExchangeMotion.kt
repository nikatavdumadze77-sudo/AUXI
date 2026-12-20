package com.auxi.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.auxi.app.TransferVisualStage
import kotlin.math.PI
import kotlin.math.sin

/** Presentation only. Coordinates are measured from the visible core and the screen root. */
@Composable
internal fun ExchangeMotion(
    stage: TransferVisualStage,
    sending: Boolean,
    nfcActive: Boolean,
    outbound: () -> Float,
    inbound: () -> Float,
    coreInRoot: Offset,
    color: Color,
    reducedMotion: Boolean
) {
    val wave = showNfcBeam(stage, nfcActive)
    val transfer = stage == TransferVisualStage.TRANSFERRING
    if (reducedMotion || (!wave && !transfer)) return
    var origin by remember { mutableStateOf(Offset.Zero) }
    val phase = if (transfer) {
        rememberInfiniteTransition(label = "file movement").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1250, easing = LinearEasing)), label = "file phase"
        )
    } else rememberUpdatedState(0f)
    val waveBrush = androidx.compose.runtime.remember(color) {
        Brush.horizontalGradient(listOf(
            Color.Transparent, color.copy(alpha = .28f), color.copy(alpha = .28f), Color.Transparent
        ))
    }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        if (wave) {
            val t = (if (stage == TransferVisualStage.TAP_OUTBOUND_WAVE) outbound() else inbound()).coerceIn(0f, 1f)
            val y = size.height * (1f - t)
            val bend = 18.dp.toPx() * sin(PI * t).toFloat()
            val path = Path().apply {
                moveTo(0f, y)
                quadraticTo(size.width * .5f, y - bend, size.width, y)
            }
            val band = Path().apply {
                moveTo(0f, y)
                quadraticTo(size.width * .5f, y - bend, size.width, y)
                lineTo(size.width, y + 5.dp.toPx())
                quadraticTo(size.width * .5f, y - bend + 5.dp.toPx(), 0f, y + 5.dp.toPx())
                close()
            }
            drawPath(band, waveBrush, alpha = .16f)
            drawPath(path, waveBrush, style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
        }
        if (transfer && coreInRoot != Offset.Zero) {
            val core = coreInRoot - origin
            val edge = -8.dp.toPx()
            val start = core.y - 48.dp.toPx()
            repeat(3) { index ->
                val t = (phase.value + index / 3f) % 1f
                val travel = t * t * (3f - 2f * t)
                val y = if (sending) start + (edge - start) * travel else edge + (start - edge) * travel
                val x = core.x + sin(PI * t).toFloat() * (index - 1) * 10.dp.toPx()
                val alpha = (sin(PI * t).toFloat() * .72f).coerceIn(0f, 1f)
                val point = Offset(x, y)
                val radius = (5f - index * .65f).dp.toPx()
                drawCircle(lerp(color, Color.White, .38f).copy(alpha = alpha), radius, point)
                drawCircle(color.copy(alpha = alpha * .7f), radius, point,
                    style = Stroke(1.dp.toPx()))
            }
        }
    }
}
