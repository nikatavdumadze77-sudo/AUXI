@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.auxi.app.ui

import androidx.compose.animation.AnimatedVisibility as Visibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.auxi.app.AuxiPeer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun orbitalPosition(index: Int, count: Int, radiusX: Float, radiusY: Float, rotation: Float = 0f): Pair<Float, Float> {
    val angle = -PI / 2 + 2 * PI * index / count.coerceAtLeast(1) + rotation * PI / 180
    return radiusX * cos(angle).toFloat() to radiusY * sin(angle).toFloat()
}

@Composable
internal fun OrbitalDevices(
    peers: List<AuxiPeer>, canConnect: Boolean, onConnect: (AuxiPeer) -> Unit,
    reducedMotion: Boolean = false, compact: Boolean = false, short: Boolean = false,
    center: @Composable () -> Unit = {}
) {
    val colors = auxiColors()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var panelPeer by remember { mutableStateOf<AuxiPeer?>(null) }
    var page by remember { mutableIntStateOf(0) }
    val unique = peers.distinctBy { it.id }
    val rotation = remember { Animatable(0f) }
    val panelOpacity = animateFloatAsState(
        if (selectedId == null) 0f else 1f,
        tween(if (reducedMotion) 0 else 220), label = "device panel visibility"
    )
    LaunchedEffect(unique.map { it.id }, selectedId) {
        if (selectedId != null && unique.none { it.id == selectedId }) selectedId = null
    }
    if (unique.isEmpty()) {
        center()
        return
    }

    SharedTransitionLayout {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(if (short) 96.dp else if (compact) 152.dp else 224.dp),
            contentAlignment = Alignment.Center
        ) {
            val perPage = if (maxWidth < 220.dp) 2 else if (maxWidth < 280.dp) 4 else 6
            val horizontal = short || (compact && unique.size > perPage)
            val pages = if (horizontal) 1 else (unique.size + perPage - 1) / perPage
            val currentPage = page.coerceIn(0, pages - 1)
            val visible = if (horizontal) unique else unique.drop(currentPage * perPage).take(perPage)
            LaunchedEffect(selectedId, reducedMotion, horizontal) {
                if (selectedId == null && !reducedMotion && !horizontal) {
                    while (true) {
                        rotation.animateTo(rotation.value + 360f, tween(55000, easing = LinearEasing))
                        rotation.snapTo(rotation.value % 360f)
                    }
                }
            }
            val centerShift = if (pages > 1) (-24).dp else 0.dp
            val density = LocalDensity.current
            val radius = with(density) {
                val availableHeight = (if (compact) 152.dp else 224.dp) - if (pages > 1) 48.dp else 0.dp
                minOf((maxWidth - 56.dp) / 2, (availableHeight - 48.dp) / 2, 88.dp)
                    .coerceAtLeast(0.dp).toPx()
            }
            if (horizontal) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), enabled = selectedId == null),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(if (short) 72.dp else 112.dp).graphicsLayer { alpha = 1f - panelOpacity.value },
                        contentAlignment = Alignment.Center) { center() }
                    visible.forEach { peer ->
                        key(peer.id) {
                            PeerDevice(peer, selectedId == null, colors, reducedMotion) {
                                panelPeer = peer
                                selectedId = peer.id
                            }
                        }
                    }
                }
            } else {
                Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - panelOpacity.value }) {
                    drawCircle(colors.outlineVariant.copy(alpha = .65f),
                        radius = radius, center = Offset(size.width / 2, size.height / 2 + centerShift.toPx()),
                        style = Stroke(1.dp.toPx()))
                }
                Box(Modifier.fillMaxSize().offset(y = centerShift).graphicsLayer { alpha = 1f - panelOpacity.value },
                    contentAlignment = Alignment.Center) { center() }

                visible.forEachIndexed { index, peer ->
                    key(peer.id) {
                        Box(Modifier.offset(y = centerShift).graphicsLayer {
                            val (x, y) = orbitalPosition(index, visible.size, radius, radius, rotation.value)
                            translationX = x
                            translationY = y
                        }.size(48.dp), contentAlignment = Alignment.Center) {
                            PeerDevice(peer, selectedId == null, colors, reducedMotion) {
                                panelPeer = peer
                                selectedId = peer.id
                            }
                        }
                    }
                }
            }

            Visibility(
                visible = selectedId != null,
                enter = fadeIn(tween(if (reducedMotion) 0 else 200)),
                exit = fadeOut(tween(if (reducedMotion) 0 else 140))
            ) {
                val visibility = this
                panelPeer?.let { savedPeer ->
                    val peer = unique.firstOrNull { it.id == savedPeer.id } ?: savedPeer
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            .sharedBounds(rememberSharedContentState("peer:" + peer.id),
                                animatedVisibilityScope = visibility,
                                boundsTransform = { _, _ ->
                                    if (reducedMotion) snap() else spring(dampingRatio = 1f, stiffness = 480f)
                                })
                            .clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainerHigh)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(peer.displayName.ifBlank { "Unknown device" }, color = colors.onSurface,
                            maxLines = 1, style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { selectedId = null }) { Text("Close", color = colors.onSurfaceVariant) }
                            if (canConnect) Button(onClick = { selectedId = null; onConnect(peer) }) { Text("Connect") }
                        }
                    }
                }
            }

            if (pages > 1 && selectedId == null) {
                Row(Modifier.align(Alignment.BottomCenter), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { page = (currentPage - 1).coerceAtLeast(0) }) { Text("‹") }
                    Text((currentPage + 1).toString() + " / " + pages, color = colors.onSurfaceVariant)
                    TextButton(onClick = { page = (currentPage + 1).coerceAtMost(pages - 1) }) { Text("›") }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PeerDevice(
    peer: AuxiPeer, visible: Boolean, colors: AuxiColors, reducedMotion: Boolean, onClick: () -> Unit
) {
    Visibility(
        visible = visible,
        enter = fadeIn(tween(if (reducedMotion) 0 else 180)),
        exit = fadeOut(tween(if (reducedMotion) 0 else 120))
    ) {
        Box(
            Modifier.sharedBounds(rememberSharedContentState("peer:${peer.id}"),
                animatedVisibilityScope = this,
                boundsTransform = { _, _ -> if (reducedMotion) snap() else spring(dampingRatio = 1f, stiffness = 480f) })
                .size(44.dp).clip(RoundedCornerShape(15.dp))
                .background(colors.surfaceContainerHigh)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(15.dp))
                .clickable(enabled = visible, onClick = onClick)
                .semantics { role = Role.Button; contentDescription = peer.displayName.ifBlank { "AUXI device" } },
            contentAlignment = Alignment.Center
        ) { DeviceIcon(colors.onSurfaceVariant) }
    }
}

@Composable
private fun DeviceIcon(color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        drawRoundRect(color, Offset(w * .25f, h * .10f), Size(w * .50f, h * .80f),
            CornerRadius(3.dp.toPx()), style = Stroke(stroke))
        drawLine(color, Offset(w * .43f, h * .77f), Offset(w * .57f, h * .77f), stroke, StrokeCap.Round)
    }
}
