package com.auxi.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auxi.app.TransferProgress
import com.auxi.app.TransferVisualStage
import java.util.Locale

internal data class SessionFile(
    val key: String, val name: String, val size: Long,
    val incomingIndex: Int? = null
)

internal fun formatMegabytesPerSecond(bytesPerSecond: Long): String =
    if (bytesPerSecond <= 0) "—" else String.format(Locale.getDefault(), "%.1f MB/s", bytesPerSecond / 1_000_000.0)

internal data class TransferReadout(val fraction: Float?, val remainingBytes: Long?, val percent: Int?)

internal fun transferReadout(bytes: Long, total: Long): TransferReadout {
    if (total <= 0 || bytes < 0 || bytes > total) return TransferReadout(null, null, null)
    val fraction = bytes.toDouble() / total.toDouble()
    val percent = (bytes.toDouble() * 100.0 / total.toDouble()).toInt()
        .coerceIn(0, if (bytes == total) 100 else 99)
    return TransferReadout(fraction.toFloat(), total - bytes, percent)
}

@Composable
internal fun SessionSurface(
    status: String?, detail: String?, stage: TransferVisualStage, sending: Boolean,
    progress: TransferProgress?, fileCount: Int, files: List<SessionFile>,
    onRejectFile: (Int) -> Unit, completedBytes: Long, fileListMaxHeight: Dp,
    reducedMotion: Boolean, onCancel: () -> Unit
) {
    val colors = auxiColors()
    val active = stage == TransferVisualStage.TRANSFERRING
    val complete = stage == TransferVisualStage.COMPLETE
    var expanded by remember(stage) { mutableStateOf(false) }
    val duration = if (reducedMotion) 0 else 240

    if (!active && !complete) {
        if (status != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(status, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (detail != null) Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        return
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(colors.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (complete) { if (sending) "Sent" else "Received" }
                    else if (sending) "Sending" else "Receiving",
                    color = colors.onSurface, style = MaterialTheme.typography.titleMedium
                )
                if (fileCount > 0) {
                    Text(
                        if (fileCount == 1) "1 file" else fileCount.toString() + " files",
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (files.isNotEmpty()) {
                val angle = animateFloatAsState(
                    if (expanded) 180f else 0f, tween(duration, easing = FastOutSlowInEasing),
                    label = "file list arrow"
                )
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.semantics { contentDescription = if (expanded) "Hide files" else "Show files" }
                ) {
                    Canvas(Modifier.size(20.dp).graphicsLayer { rotationZ = angle.value }) {
                        val stroke = 2.dp.toPx()
                        drawLine(colors.onSurfaceVariant, Offset(size.width * .22f, size.height * .38f),
                            Offset(size.width * .5f, size.height * .64f), stroke, StrokeCap.Round)
                        drawLine(colors.onSurfaceVariant, Offset(size.width * .5f, size.height * .64f),
                            Offset(size.width * .78f, size.height * .38f), stroke, StrokeCap.Round)
                    }
                }
            }
            if (active) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.semantics { contentDescription = "Cancel transfer" }
                ) {
                    Canvas(Modifier.size(18.dp)) {
                        val stroke = 2.dp.toPx()
                        drawLine(colors.onSurfaceVariant, Offset(size.width * .25f, size.height * .25f),
                            Offset(size.width * .75f, size.height * .75f), stroke, StrokeCap.Round)
                        drawLine(colors.onSurfaceVariant, Offset(size.width * .75f, size.height * .25f),
                            Offset(size.width * .25f, size.height * .75f), stroke, StrokeCap.Round)
                    }
                }
            }
        }

        if (active) {
            val readout = transferReadout(progress?.totalBytes ?: 0L, progress?.totalSize ?: 0L)
            readout.fraction?.let { fraction ->
                val animated = animateFloatAsState(fraction, tween(if (reducedMotion) 0 else 180), label = "progress")
                LinearProgressIndicator(
                    progress = { animated.value },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = colors.primary, trackColor = colors.surfaceContainerHighest
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val sent = progress?.totalBytes?.takeIf { it >= 0 }?.let { formatSize(it) } ?: "—"
                val total = progress?.totalSize?.takeIf { it > 0 }?.let { formatSize(it) } ?: "—"
                Text(sent + " / " + total, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                val speed = progress?.bytesPerSecond ?: 0L
                if (speed > 0) {
                    Text(formatMegabytesPerSecond(speed), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Text(formatSize(completedBytes), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }

        AnimatedVisibility(
            visible = expanded && files.isNotEmpty(),
            enter = expandVertically(tween(duration, easing = FastOutSlowInEasing)) + fadeIn(tween(duration)),
            exit = shrinkVertically(tween(duration, easing = FastOutSlowInEasing)) + fadeOut(tween(duration))
        ) {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = fileListMaxHeight),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(files, key = { it.key }) { file ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = colors.onSurface, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(formatSize(file.size), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (active) file.incomingIndex?.let { index ->
                            TextButton(onClick = { onRejectFile(index) }) { Text("Remove") }
                        }
                    }
                }
            }
        }
    }
}
