package com.auxi.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auxi.app.AuxiThemeMode
import com.auxi.app.DisplayNameValidator
import com.auxi.app.HistoryEntry
import com.auxi.app.nfc.NfcAvailability
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryOverlay(
    entries: List<HistoryEntry>,
    onOpenFile: (HistoryEntry) -> Unit,
    onClose: () -> Unit
) {
    val colors = auxiColors()
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd · HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Transfer history",
                color = colors.onSurface,
                fontFamily = AuxiTypography.Display,
                fontWeight = FontWeight.Medium,
                fontSize = 22.sp
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceContainer)
                    .border(1.dp, colors.outlineVariant, CircleShape)
                    .clickable(onClick = onClose)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Done",
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 14.sp
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                QuietEmptyState("No transfers yet", "Your sent and received files will appear here.",
                    Modifier.fillMaxWidth())
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.id }) { entry ->
                    val isSent = entry.direction.equals("SENT", ignoreCase = true)
                    val directionColor = when {
                        entry.status == "FAILED" -> colors.error
                        entry.status == "CANCELLED" -> colors.onSurfaceVariant
                        isSent -> colors.primary
                        else -> colors.secondary
                    }
                    var menuExpanded by remember(entry.id) { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.surfaceContainer)
                            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                            .clickable { onOpenFile(entry) }
                            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(directionColor.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.size(16.dp)) {
                                if (isSent) drawNorthEastArrow(directionColor) else drawSouthWestArrow(directionColor)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                color = colors.onSurface,
                                fontFamily = AuxiTypography.Display,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${if (isSent) "Sent" else "Received"} · ${formatSize(entry.size)}",
                                color = colors.onSurfaceVariant,
                                fontFamily = AuxiTypography.Mono,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { menuExpanded = true }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "File details"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Canvas(modifier = Modifier.size(width = 4.dp, height = 16.dp)) {
                                    val cx = size.width / 2f
                                    listOf(2.dp.toPx(), size.height / 2f, size.height - 2.dp.toPx()).forEach { cy ->
                                        drawCircle(colors.onSurfaceVariant, radius = 1.5.dp.toPx(), center = Offset(cx, cy))
                                    }
                                }
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = colors.surfaceContainerHigh
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = dateFormat.format(Date(entry.timeMillis)),
                                            color = colors.onSurface,
                                            fontFamily = AuxiTypography.Mono,
                                            fontSize = 12.sp
                                        )
                                    },
                                    onClick = { menuExpanded = false }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsOverlay(
    publicName: String,
    themeMode: AuxiThemeMode,
    customColor1: Color,
    customColor2: Color,
    nfcAvailability: NfcAvailability,
    hasHce: Boolean,
    customSaveLabel: String?,
    onSelectTheme: (AuxiThemeMode) -> Unit,
    onUpdateCustomColors: (Color, Color) -> Unit,
    onEditName: () -> Unit,
    onChooseSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    onClose: () -> Unit
) {
    val colors = auxiColors()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Settings",
                color = colors.onSurface,
                fontFamily = AuxiTypography.Display,
                fontWeight = FontWeight.Medium,
                fontSize = 22.sp
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceContainer)
                    .border(1.dp, colors.outlineVariant, CircleShape)
                    .clickable(onClick = onClose)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Done",
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 14.sp
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        SettingsRow(
            title = "Display name",
            subtitle = publicName,
            actionLabel = "Rename",
            onAction = onEditName
        )

        // Theme section: exactly 2 choices (Default, Custom)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Theme",
                color = colors.onSurface,
                fontFamily = AuxiTypography.Display,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AuxiThemeMode.entries.forEach { mode ->
                    val selected = mode == themeMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (selected) colors.primary else colors.surfaceContainerHigh)
                            .border(
                                1.dp,
                                if (selected) colors.primary else colors.outlineVariant,
                                CircleShape
                            )
                            .clickable { onSelectTheme(mode) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            color = if (selected) colors.onPrimary else colors.onSurface,
                            fontFamily = AuxiTypography.Display,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            if (themeMode == AuxiThemeMode.CUSTOM) {
                CustomTwoColorWheelPicker(
                    color1 = customColor1,
                    color2 = customColor2,
                    onColorsChanged = onUpdateCustomColors
                )
            }
        }

        val nfcStatus = when (nfcAvailability) {
            NfcAvailability.READY -> if (hasHce) "Ready for tap pairing" else "Reader only (no HCE)"
            NfcAvailability.DISABLED -> "NFC is turned off"
            NfcAvailability.UNAVAILABLE -> "No NFC hardware on this phone"
        }
        SettingsRow(
            title = "NFC tap-to-pair",
            subtitle = nfcStatus,
            actionLabel = if (nfcAvailability == NfcAvailability.DISABLED) "Enable" else null,
            onAction = onOpenNfcSettings
        )

        SettingsRow(
            title = "Receive destination",
            subtitle = customSaveLabel ?: "Downloads/AUXI",
            actionLabel = if (customSaveLabel != null) "Reset" else "Change",
            onAction = if (customSaveLabel != null) onResetSaveFolder else onChooseSaveFolder
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit
) {
    val colors = auxiColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.onSurface,
                fontFamily = AuxiTypography.Display,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp
            )
            Text(
                text = subtitle,
                color = colors.onSurfaceVariant,
                fontFamily = AuxiTypography.Mono,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (actionLabel != null) {
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh)
                    .border(1.dp, colors.outlineVariant, CircleShape)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = actionLabel,
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun EditDeviceNameDialog(
    currentName: String,
    isFirstLaunch: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    val colors = auxiColors()
    var text by remember(currentName) { mutableStateOf(if (isFirstLaunch) "" else currentName) }
    val validation = DisplayNameValidator.validate(text)

    AlertDialog(
        onDismissRequest = { if (!isFirstLaunch) onDismiss() },
        containerColor = colors.surfaceContainer,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurface,
        title = {
            Text(
                text = if (isFirstLaunch) "Choose your name" else "Display name",
                fontFamily = AuxiTypography.Display,
                fontWeight = FontWeight.Medium,
                fontSize = 18.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = DisplayNameValidator.sanitizeForInput(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontFamily = AuxiTypography.Mono, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.onSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceContainerHigh)
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (validation.isValid || text.isEmpty()) "Visible to nearby AUXI phones" else validation.error.orEmpty(),
                        color = if (validation.isValid || text.isEmpty()) colors.onSurfaceVariant else colors.error,
                        fontFamily = AuxiTypography.Display,
                        fontSize = 11.sp
                    )
                    Text(
                        text = "${validation.nonWhitespaceCount}/${DisplayNameValidator.MAX_NON_WHITESPACE_CHARS}",
                        color = colors.onSurfaceVariant,
                        fontFamily = AuxiTypography.Mono,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = validation.isValid,
                onClick = { if (validation.isValid) onSave(validation.normalized) }
            ) {
                Text(
                    text = if (isFirstLaunch) "Continue" else "Save",
                    color = if (validation.isValid) colors.primary else colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Display
                )
            }
        },
        dismissButton = if (isFirstLaunch) null else {
            {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = colors.onSurfaceVariant, fontFamily = AuxiTypography.Display)
                }
            }
        }
    )
}

internal fun formatSize(bytes: Long): String {
    if (bytes < 0L) return "Unknown"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.ROOT, "%.1f GB", gb)
}

internal fun formatSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return "0 KB/s"
    val kb = bytesPerSecond / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.0f KB/s", kb)
    val mb = kb / 1024.0
    return String.format(Locale.ROOT, "%.1f MB/s", mb)
}

@Composable
private fun CustomTwoColorWheelPicker(
    color1: Color,
    color2: Color,
    onColorsChanged: (Color, Color) -> Unit
) {
    val colors = auxiColors()
    var activeSlot by remember { mutableStateOf(0) } // 0 = Color 1 (Send), 1 = Color 2 (Receive)
    val activeColor = if (activeSlot == 0) color1 else color2

    val hsv = remember(activeColor) {
        val arr = FloatArray(3)
        android.graphics.Color.colorToHSV(activeColor.toArgb(), arr)
        arr
    }
    val hue = hsv[0]
    val sat = hsv[1]
    val brightness = hsv[2].coerceIn(0.45f, 1f)

    fun updateFromPoint(offset: Offset, sizePx: Float) {
        val r = sizePx / 2f
        val dx = offset.x - r
        val dy = offset.y - r
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val s = (dist / r).coerceIn(0.15f, 1f)
        var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (angle < 0f) angle += 360f
        val nextInt = android.graphics.Color.HSVToColor(floatArrayOf(angle, s, brightness))
        val nextColor = Color(nextInt)
        if (activeSlot == 0) onColorsChanged(nextColor, color2) else onColorsChanged(color1, nextColor)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Two circular swatches with directional relationship indicator
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(color1)
                        .border(
                            width = if (activeSlot == 0) 2.5.dp else 1.dp,
                            color = if (activeSlot == 0) colors.onSurface else colors.outlineVariant,
                            shape = CircleShape
                        )
                        .clickable { activeSlot = 0 },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        drawNorthEastArrow(Color.White)
                    }
                }
                Text(
                    text = "Color 1 · Send",
                    color = if (activeSlot == 0) colors.onSurface else colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Mono,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.width(18.dp))

            // Directional swap indicator showing relationship between Color 1 and Color 2
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh)
                    .border(1.dp, colors.outlineVariant, CircleShape)
                    .clickable { onColorsChanged(color2, color1) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "⇄",
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 15.sp
                )
            }

            Spacer(Modifier.width(18.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(color2)
                        .border(
                            width = if (activeSlot == 1) 2.5.dp else 1.dp,
                            color = if (activeSlot == 1) colors.onSurface else colors.outlineVariant,
                            shape = CircleShape
                        )
                        .clickable { activeSlot = 1 },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        drawSouthWestArrow(Color.White)
                    }
                }
                Text(
                    text = "Color 2 · Receive",
                    color = if (activeSlot == 1) colors.onSurface else colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Mono,
                    fontSize = 10.sp
                )
            }
        }

        // Interactive HSV Color Wheel
        Canvas(
            modifier = Modifier
                .size(172.dp)
                .clip(CircleShape)
                .pointerInput(activeSlot, brightness) {
                    detectTapGestures { offset -> updateFromPoint(offset, size.width.toFloat()) }
                }
                .pointerInput(activeSlot, brightness) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        updateFromPoint(change.position, size.width.toFloat())
                    }
                }
        ) {
            val radius = size.width / 2f
            val center = Offset(radius, radius)
            val hueColors = listOf(
                Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red
            )
            drawCircle(brush = Brush.sweepGradient(hueColors, center = center), radius = radius, center = center)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.85f), Color.Transparent),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )

            // Active color selector knob
            val rad = Math.toRadians(hue.toDouble())
            val knobDist = sat * (radius - 10.dp.toPx())
            val kx = center.x + (knobDist * cos(rad)).toFloat()
            val ky = center.y + (knobDist * sin(rad)).toFloat()
            drawCircle(color = activeColor, radius = 9.dp.toPx(), center = Offset(kx, ky))
            drawCircle(
                color = Color.White,
                radius = 9.dp.toPx(),
                center = Offset(kx, ky),
                style = Stroke(width = 2.2.dp.toPx())
            )
        }

        // Live preview pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, CircleShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(color1)
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(16.dp)) { drawNorthEastArrow(Color.White) }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(color2)
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(16.dp)) { drawSouthWestArrow(Color.White) }
            }
        }
    }
}
