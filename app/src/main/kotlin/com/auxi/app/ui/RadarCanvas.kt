package com.auxi.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auxi.app.TransferVisualStage
import kotlin.math.roundToInt

/**
 * Central radar composition:
 * - IDLE: Shows the 3 concentric orbital rings + central directional core.
 * - TRANSFERRING / COMPLETE: Orbital rings are hidden per design; shows only the clean
 *   progress/completion ring around the 96dp core.
 */
@Composable
internal fun AuxiRadarComposition(
    navFraction: Float,
    arrowRotationDeg: Float,
    stage: TransferVisualStage,
    loading: Boolean,
    palette: TransferVisualPalette,
    reducedMotion: Boolean,
    compact: Boolean,
    short: Boolean,
    progressFraction: Float,
    modifier: Modifier = Modifier
) {
    val colors = auxiColors()
    val motionDuration = if (reducedMotion) 0 else 280
    val transferBlend = animateFloatAsState(
        if (stage == TransferVisualStage.IDLE) 0f else 1f,
        tween(motionDuration, easing = FastOutSlowInEasing), label = "transfer color"
    )
    val arrowTurn = animateFloatAsState(
        if (stage == TransferVisualStage.IDLE) 0f else -45f,
        tween(motionDuration, easing = FastOutSlowInEasing), label = "transfer arrow rotation"
    )
    val coreColor = lerp(lerp(colors.primary, colors.secondary, navFraction.coerceIn(0f, 1f)), palette.base, transferBlend.value)
    val ringHighlight = lerp(colors.onPrimaryContainer, colors.onSecondaryContainer, navFraction.coerceIn(0f, 1f))
    val animatedProgress = animateFloatAsState(
        progressFraction.coerceIn(0f, 1f), tween(if (reducedMotion) 0 else 180), label = "radar progress"
    )
    Box(
        modifier = modifier
            .widthIn(max = if (stage == TransferVisualStage.IDLE) 160.dp else 240.dp)
            .fillMaxWidth()
            .aspectRatio(1f),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val rInner = size.minDimension * .36f

            when (stage) {
                TransferVisualStage.IDLE -> {
                    if (loading) {
                        drawCircle(
                            color = coreColor.copy(alpha = .35f),
                            radius = (if (short) 26.dp else if (compact) 38.dp else 52.dp).toPx(),
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
                TransferVisualStage.TAP_OUTBOUND_WAVE,
                TransferVisualStage.TAP_INBOUND_WAVE -> Unit
                TransferVisualStage.TRANSFERRING -> {
                    // Fluid floating aura + clean progress ring around core — NO orbital rings during active transfer
                    val strokePx = 4.dp.toPx()
                    val floatingCenter = center
                    drawCircle(
                        color = colors.outlineVariant,
                        radius = rInner,
                        center = floatingCenter,
                        style = Stroke(width = strokePx)
                    )
                    drawArc(
                        color = ringHighlight,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress.value,
                        useCenter = false,
                        topLeft = Offset(floatingCenter.x - rInner, floatingCenter.y - rInner),
                        size = Size(rInner * 2f, rInner * 2f),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
                TransferVisualStage.COMPLETE -> {
                    val strokePx = 4.dp.toPx()
                    drawCircle(
                        color = colors.tertiary,
                        radius = rInner,
                        center = center,
                        style = Stroke(width = strokePx)
                    )
                }
            }
        }

        // Sculpted 96dp core
        Box(
            modifier = Modifier
                .size(if (short) 40.dp else if (compact) 64.dp else 88.dp)
                .clip(CircleShape)
                .background(coreColor),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = stage == TransferVisualStage.COMPLETE,
                animationSpec = tween(motionDuration), label = "transfer completion icon"
            ) { complete ->
                Canvas(Modifier.size(if (short) 20.dp else if (compact) 28.dp else 36.dp).graphicsLayer {
                    rotationZ = if (complete) 0f else arrowRotationDeg + arrowTurn.value
                }) {
                    if (complete) drawCheckIcon(Color.White) else drawNorthEastArrow(Color.White)
                }
            }
        }
    }
}

internal fun DrawScope.drawNorthEastArrow(color: Color) {
    val stroke = 2.6.dp.toPx()
    val p = size.width * 0.22f
    val max = size.width - p
    drawLine(color, Offset(p, max), Offset(max, p), strokeWidth = stroke, cap = StrokeCap.Round)
    val head = Path().apply {
        moveTo(size.width * 0.38f, p)
        lineTo(max, p)
        lineTo(max, size.height * 0.62f)
    }
    drawPath(head, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawSouthWestArrow(color: Color) {
    val stroke = 2.6.dp.toPx()
    val p = size.width * 0.22f
    val max = size.width - p
    drawLine(color, Offset(max, p), Offset(p, max), strokeWidth = stroke, cap = StrokeCap.Round)
    val head = Path().apply {
        moveTo(p, size.height * 0.38f)
        lineTo(p, max)
        lineTo(size.width * 0.62f, max)
    }
    drawPath(head, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawCheckIcon(color: Color) {
    val stroke = 3.dp.toPx()
    val path = Path().apply {
        moveTo(size.width * 0.22f, size.height * 0.52f)
        lineTo(size.width * 0.42f, size.height * 0.72f)
        lineTo(size.width * 0.78f, size.height * 0.30f)
    }
    drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
