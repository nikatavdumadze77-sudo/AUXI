@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.auxi.app.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size as AndroidSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auxi.app.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

enum class PickerCategory(val label: String) {
    MEDIA("Media"),
    AUDIO("Audio"),
    DOCUMENTS("Docs"),
    APPS("Apps")
}

data class PickerMediaItem(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    val dateModified: Long,
    val isVideo: Boolean,
    val durationMs: Long
)

data class PickerAppItem(
    val packageName: String,
    val label: String,
    val versionName: String,
    val apkPaths: List<String>,
    val totalSize: Long,
    val isSplit: Boolean
)

@Composable
fun CustomFilePickerOverlay(
    existingSelection: List<SelectedFile>,
    onConfirmSelection: (List<SelectedFile>) -> Unit,
    onOpenSystemDocuments: () -> Unit,
    onClose: () -> Unit
) {
    val colors = auxiColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeCategory by remember { mutableStateOf(PickerCategory.MEDIA) }
    val pendingSelection = remember {
        mutableStateListOf<SelectedFile>().apply { addAll(existingSelection) }
    }
    val selectedUris by remember { derivedStateOf { pendingSelection.mapNotNull { it.uri }.toSet() } }
    val loaded = remember { mutableStateMapOf<PickerCategory, Boolean>() }
    var packagingAppPkg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<SelectedFile?>(null) }
    var appDetails by remember { mutableStateOf<PickerAppItem?>(null) }

    var hasMediaPermission by remember { mutableStateOf(hasMediaPermissions(context)) }
    var hasAudioPermission by remember { mutableStateOf(hasAudioPermissions(context)) }

    val mediaPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasMediaPermission = hasMediaPermissions(context)
        hasAudioPermission = hasAudioPermissions(context)
    }

    var mediaItems by remember { mutableStateOf<List<PickerMediaItem>>(emptyList()) }
    var audioItems by remember { mutableStateOf<List<PickerMediaItem>>(emptyList()) }
    var docItems by remember { mutableStateOf<List<PickerMediaItem>>(emptyList()) }
    var appItems by remember { mutableStateOf<List<PickerAppItem>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(false) }
    val mediaGridState = rememberLazyGridState()
    val appsListState = rememberLazyListState()

    LaunchedEffect(activeCategory, hasMediaPermission, hasAudioPermission) {
        when (activeCategory) {
            PickerCategory.MEDIA -> {
                if (hasMediaPermission && loaded[activeCategory] != true) {
                    mediaItems = withContext(Dispatchers.IO) { queryMediaItems(context) }
                    loaded[activeCategory] = true
                }
            }
            PickerCategory.AUDIO -> {
                if (hasAudioPermission && loaded[activeCategory] != true) {
                    audioItems = withContext(Dispatchers.IO) { queryAudioItems(context) }
                    loaded[activeCategory] = true
                }
            }
            PickerCategory.DOCUMENTS -> {
                if (loaded[activeCategory] != true) {
                    docItems = withContext(Dispatchers.IO) { queryDocumentItems(context) }
                    loaded[activeCategory] = true
                }
            }
            PickerCategory.APPS -> {
                if (loaded[activeCategory] != true) {
                    loadingApps = true
                    try {
                        appItems = withContext(Dispatchers.IO) { queryLaunchableApps(context) }
                        loaded[activeCategory] = true
                    } finally { loadingApps = false }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(top = 18.dp, bottom = 14.dp)
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Select files",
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
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Close",
                    color = colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Category Pill Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, CircleShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            PickerCategory.entries.forEach { cat ->
                val selected = cat == activeCategory
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (selected) colors.primary else Color.Transparent)
                        .clickable { activeCategory = cat }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cat.label,
                        color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                        fontFamily = AuxiTypography.Display,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Main Content Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (activeCategory) {
                PickerCategory.MEDIA -> {
                    if (!hasMediaPermission) {
                        PermissionPromptBox(
                            message = "Allow photo & video access to browse your gallery.",
                            buttonLabel = "Allow media",
                            onAction = { mediaPermLauncher.launch(requiredMediaPermissions()) }
                        )
                    } else if (mediaItems.isEmpty()) {
                        EmptyCategoryBox("No photos or videos found")
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            state = mediaGridState,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(mediaItems, key = { it.uri.toString() }) { item ->
                                val isSelected = item.uri in selectedUris
                                MediaGridTile(
                                    item = item,
                                    selected = isSelected,
                                    gridState = mediaGridState,
                                    onPreview = { preview = SelectedFile(item.uri, item.name, item.mimeType, item.size) },
                                    onToggle = {
                                        if (isSelected) {
                                            if (existingSelection.none { it.uri == item.uri })
                                                pendingSelection.removeAll { it.uri == item.uri }
                                        } else {
                                            pendingSelection.add(
                                                SelectedFile(item.uri, item.name, item.mimeType, item.size)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                PickerCategory.AUDIO -> {
                    if (!hasAudioPermission) {
                        PermissionPromptBox(
                            message = "Allow audio access to browse music and recordings.",
                            buttonLabel = "Allow audio",
                            onAction = { mediaPermLauncher.launch(requiredAudioPermissions()) }
                        )
                    } else if (audioItems.isEmpty()) {
                        EmptyCategoryBox("No audio files found")
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(audioItems, key = { it.uri.toString() }) { item ->
                                val isSelected = item.uri in selectedUris
                                PickerFileRow(
                                    title = item.name,
                                    subtitle = "${formatSize(item.size)} · ${formatDuration(item.durationMs)}",
                                    mimeType = item.mimeType,
                                    selected = isSelected,
                                    onPreview = { preview = SelectedFile(item.uri, item.name, item.mimeType, item.size) },
                                    onToggle = {
                                        if (isSelected) {
                                            if (existingSelection.none { it.uri == item.uri })
                                                pendingSelection.removeAll { it.uri == item.uri }
                                        } else {
                                            pendingSelection.add(
                                                SelectedFile(item.uri, item.name, item.mimeType, item.size)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                PickerCategory.DOCUMENTS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(colors.surfaceContainerHigh)
                                .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                                .clickable(onClick = onOpenSystemDocuments)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Browse device folders",
                                color = colors.onSurface,
                                fontFamily = AuxiTypography.Display,
                                fontSize = 14.sp
                            )
                            Text(
                                text = "Open",
                                color = colors.primary,
                                fontFamily = AuxiTypography.Display,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }

                        if (docItems.isEmpty()) {
                            EmptyCategoryBox("No recent documents indexed; use Browse device folders above")
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                items(docItems, key = { it.uri.toString() }) { item ->
                                    val isSelected = item.uri in selectedUris
                                    PickerFileRow(
                                        title = item.name,
                                        subtitle = formatSize(item.size),
                                        mimeType = item.mimeType,
                                        selected = isSelected,
                                        onPreview = { preview = SelectedFile(item.uri, item.name, item.mimeType, item.size) },
                                        onToggle = {
                                            if (isSelected) {
                                                if (existingSelection.none { it.uri == item.uri })
                                                    pendingSelection.removeAll { it.uri == item.uri }
                                            } else {
                                                pendingSelection.add(
                                                    SelectedFile(item.uri, item.name, item.mimeType, item.size)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                PickerCategory.APPS -> {
                    if (loadingApps || loaded[PickerCategory.APPS] != true) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(24.dp), strokeWidth = 2.dp
                            )
                        }
                    } else if (appItems.isEmpty()) {
                        EmptyCategoryBox("No exportable apps found")
                    } else {
                        LazyColumn(
                            state = appsListState,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(appItems, key = { it.packageName }) { appItem ->
                                val cleanApp = appItem.label.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                val singleUri = Uri.fromFile(File(appItem.apkPaths.first()))
                                val expectedName = if (appItem.apkPaths.size > 1) {
                                    "${cleanApp}_${appItem.packageName}_${appItem.versionName}.apks"
                                } else {
                                    "${cleanApp}_${appItem.packageName}_${appItem.versionName}.apk"
                                }
                                val isSelected = pendingSelection.any {
                                    it.uri == singleUri || it.name == expectedName
                                }
                                val isPackaging = packagingAppPkg == appItem.packageName
                                PickerAppRow(
                                    app = appItem,
                                    selected = isSelected,
                                    listState = appsListState,
                                    onPreview = { appDetails = appItem },
                                    onToggle = {
                                        if (isPackaging) return@PickerAppRow
                                        if (isSelected) {
                                            if (existingSelection.none { it.uri == singleUri || it.name == expectedName })
                                                pendingSelection.removeAll { it.uri == singleUri || it.name == expectedName }
                                        } else if (appItem.apkPaths.size == 1) {
                                            val fileObj = File(appItem.apkPaths.first())
                                            if (fileObj.canRead() && fileObj.length() > 0L) {
                                                pendingSelection.add(
                                                    SelectedFile(
                                                        uri = Uri.fromFile(fileObj),
                                                        name = expectedName,
                                                        mimeType = "application/vnd.android.package-archive",
                                                        size = fileObj.length(),
                                                        previewPackageName = appItem.packageName
                                                    )
                                                )
                                            }
                                        } else {
                                            packagingAppPkg = appItem.packageName
                                            scope.launch {
                                                val bundled = withContext(Dispatchers.IO) {
                                                    packageSplitAppBundle(context, appItem, expectedName)
                                                }
                                                packagingAppPkg = null
                                                if (bundled != null && pendingSelection.none { it.name == bundled.name }) {
                                                    pendingSelection.add(bundled.copy(previewPackageName = appItem.packageName))
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Selection Summary + Done Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, CircleShape)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val totalBytes = pendingSelection.sumOf { it.size.coerceAtLeast(0L) }
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (pendingSelection.isEmpty()) "Nothing selected"
                        else "${pendingSelection.size} selected",
                    color = colors.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                if (pendingSelection.isNotEmpty()) {
                    Text(formatSize(totalBytes), color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (pendingSelection.isNotEmpty()) colors.primary else colors.surfaceContainerHigh)
                    .clickable { onConfirmSelection(pendingSelection.toList()) }
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "Done",
                    color = if (pendingSelection.isNotEmpty()) colors.onPrimary else colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Display,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp
                )
            }
        }
    }
    preview?.let { file -> FilePreviewDialog(file, onDismiss = { preview = null }) }
    appDetails?.let { app ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { appDetails = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Application")
                    if (app.versionName.isNotBlank()) Text("Version ${app.versionName}")
                    Text(formatSize(app.totalSize))
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { appDetails = null }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun MediaGridTile(
    item: PickerMediaItem,
    selected: Boolean,
    gridState: LazyGridState,
    onPreview: () -> Unit,
    onToggle: () -> Unit
) {
    val colors = auxiColors()
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(initialValue = null, item.uri, item.dateModified, gridState) {
        snapshotFlow { gridState.isScrollInProgress }.first { scrolling -> !scrolling }
        value = cachedThumbnail("grid:192:${item.uri}:${item.dateModified}") {
            loadThumbnailBitmap(context, item.uri, item.isVideo)
        }?.asImageBitmap()
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainer)
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp)
            )
            .combinedClickable(onClick = onToggle, onLongClick = onPreview)
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (item.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = formatDuration(item.durationMs),
                    color = Color.White,
                    fontFamily = AuxiTypography.Mono,
                    fontSize = 10.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) colors.primary else Color.Black.copy(alpha = 0.45f))
                .border(1.5.dp, if (selected) colors.primary else Color.White.copy(alpha = 0.8f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    drawCheckIcon(Color.White)
                }
            }
        }
    }
}

@Composable
private fun PickerFileRow(
    title: String,
    subtitle: String,
    mimeType: String,
    selected: Boolean,
    onPreview: () -> Unit,
    onToggle: () -> Unit
) {
    val colors = auxiColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.surfaceContainerHigh else colors.surfaceContainer)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onToggle, onLongClick = onPreview)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Canvas(modifier = Modifier.size(20.dp)) {
                drawPickerTypeIcon(mimeType, colors.onSurfaceVariant)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Mono,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        SelectionDot(selected = selected)
    }
}

@Composable
private fun PickerAppRow(
    app: PickerAppItem,
    selected: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onPreview: () -> Unit,
    onToggle: () -> Unit
) {
    val colors = auxiColors()
    val context = LocalContext.current
    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
        snapshotFlow { listState.isScrollInProgress }.first { scrolling -> !scrolling }
        value = cachedThumbnail("app-icon:${app.packageName}:${app.versionName}") {
            try {
                val drawable = context.packageManager.getApplicationIcon(app.packageName)
                val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bmp
            } catch (_: Exception) {
                null
            }
        }?.asImageBitmap()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.surfaceContainerHigh else colors.surfaceContainer)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onToggle, onLongClick = onPreview)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap!!,
                    contentDescription = app.label,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceContainerHigh)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    color = colors.onSurface,
                    fontFamily = AuxiTypography.Display,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val splitTag = if (app.isSplit) " · ${app.apkPaths.size} APKs" else ""
                Text(
                    text = "${formatSize(app.totalSize)}$splitTag",
                    color = colors.onSurfaceVariant,
                    fontFamily = AuxiTypography.Mono,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        SelectionDot(selected = selected)
    }
}

@Composable
private fun SelectionDot(selected: Boolean) {
    val colors = auxiColors()
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primary else Color.Transparent)
            .border(1.5.dp, if (selected) colors.primary else colors.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Canvas(modifier = Modifier.size(12.dp)) {
                drawCheckIcon(Color.White)
            }
        }
    }
}

@Composable
private fun PermissionPromptBox(message: String, buttonLabel: String, onAction: () -> Unit) {
    val colors = auxiColors()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        QuietEmptyState("Access needed", message, Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        androidx.compose.material3.Button(onClick = onAction) { Text(buttonLabel) }
    }
}

@Composable
private fun EmptyCategoryBox(message: String) {
    val colors = auxiColors()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        QuietEmptyState("Nothing to show", message, Modifier.fillMaxWidth())
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPickerTypeIcon(mimeType: String, color: Color) {
    val stroke = 1.6.dp.toPx()
    val w = size.width
    val h = size.height
    if (mimeType.startsWith("audio/")) {
        drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.34f, h * 0.72f), style = Stroke(width = stroke))
        drawLine(color, Offset(w * 0.48f, h * 0.72f), Offset(w * 0.48f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.48f, h * 0.22f), Offset(w * 0.76f, h * 0.32f), strokeWidth = stroke, cap = StrokeCap.Round)
    } else {
        val doc = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.60f, h * 0.12f)
            lineTo(w * 0.78f, h * 0.30f)
            lineTo(w * 0.78f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(doc, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
    }
}

private fun hasMediaPermissions(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    } else {
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}

private fun hasAudioPermissions(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
    } else {
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}

private fun requiredMediaPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33) {
    arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
} else {
    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun requiredAudioPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33) {
    arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
} else {
    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun loadThumbnailBitmap(context: Context, uri: Uri, isVideo: Boolean): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(uri, AndroidSize(192, 192), null)
        } else {
            val id = ContentUris.parseId(uri)
            @Suppress("DEPRECATION")
            if (isVideo) {
                MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            } else {
                MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun queryMediaItems(context: Context): List<PickerMediaItem> {
    val result = mutableListOf<PickerMediaItem>()
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.MIME_TYPE,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        MediaStore.Video.VideoColumns.DURATION
    )
    val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
    val args = arrayOf(
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
    )
    try {
        context.contentResolver.query(
            collection,
            projection,
            selection,
            args,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val durCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
            while (cursor.moveToNext() && result.size < 300) {
                val id = cursor.getLong(idCol)
                val mediaType = cursor.getInt(typeCol)
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val baseUri = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val size = if (cursor.isNull(sizeCol)) -1L else cursor.getLong(sizeCol)
                if (size < 0L) continue
                result += PickerMediaItem(
                    uri = ContentUris.withAppendedId(baseUri, id),
                    name = cursor.getString(nameCol) ?: "media",
                    mimeType = cursor.getString(mimeCol) ?: if (isVideo) "video/*" else "image/*",
                    size = size,
                    dateModified = cursor.getLong(dateCol),
                    isVideo = isVideo,
                    durationMs = if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else 0L
                )
            }
        }
    } catch (_: Exception) {
    }
    return result
}

private fun queryAudioItems(context: Context): List<PickerMediaItem> {
    val result = mutableListOf<PickerMediaItem>()
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.MIME_TYPE,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.DURATION
    )
    try {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
            while (cursor.moveToNext() && result.size < 200) {
                val size = if (cursor.isNull(sizeCol)) -1L else cursor.getLong(sizeCol)
                if (size < 0L) continue
                result += PickerMediaItem(
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol)),
                    name = cursor.getString(nameCol) ?: "audio",
                    mimeType = cursor.getString(mimeCol) ?: "audio/*",
                    size = size,
                    dateModified = cursor.getLong(dateCol),
                    isVideo = false,
                    durationMs = if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else 0L
                )
            }
        }
    } catch (_: Exception) {
    }
    return result
}

private fun queryDocumentItems(context: Context): List<PickerMediaItem> {
    val result = mutableListOf<PickerMediaItem>()
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.MIME_TYPE,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.DATE_MODIFIED
    )
    val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
    val args = arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE.toString())
    try {
        context.contentResolver.query(
            collection,
            projection,
            selection,
            args,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            while (cursor.moveToNext() && result.size < 150) {
                val size = if (cursor.isNull(sizeCol)) -1L else cursor.getLong(sizeCol)
                val name = cursor.getString(nameCol) ?: continue
                if (size < 0L) continue
                result += PickerMediaItem(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol)),
                    name = name,
                    mimeType = cursor.getString(mimeCol) ?: "application/octet-stream",
                    size = size,
                    dateModified = cursor.getLong(dateCol),
                    isVideo = false,
                    durationMs = 0L
                )
            }
        }
    } catch (_: Exception) {
    }
    return result
}

internal fun queryLaunchableApps(context: Context): List<PickerAppItem> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    }
    val seen = mutableSetOf<String>()
    val items = mutableListOf<PickerAppItem>()
    for (ri in resolved) {
        val pkg = ri.activityInfo?.packageName ?: continue
        if (!seen.add(pkg) || pkg == context.packageName) continue
        try {
            val appInfo = if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            val paths = buildList {
                appInfo.sourceDir?.let(::add)
                appInfo.splitSourceDirs?.forEach(::add)
            }
            if (paths.isEmpty() || paths.any { !File(it).canRead() || File(it).length() <= 0L }) continue
            val totalSize = paths.sumOf { File(it).length() }
            val pkgInfo = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
            }
            items += PickerAppItem(
                packageName = pkg,
                label = pm.getApplicationLabel(appInfo).toString(),
                versionName = pkgInfo.versionName ?: "1.0",
                apkPaths = paths,
                totalSize = totalSize,
                isSplit = paths.size > 1
            )
        } catch (_: Exception) {
        }
    }
    return items.sortedBy { it.label.lowercase(Locale.ROOT) }
}

internal fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.ROOT, "%d:%02d", mins, secs)
}

private fun packageSplitAppBundle(
    context: Context,
    appItem: PickerAppItem,
    bundleName: String
): SelectedFile? {
    return try {
        val outDir = File(context.cacheDir, "auxi_apps").apply { mkdirs() }
        val outFile = File(outDir, bundleName)
        val sources = appItem.apkPaths.map(::File)
        if (sources.isEmpty() || sources.any { !it.canRead() || it.length() <= 0L }) return null
        val entryNames = sources.mapIndexed { index, file -> if (index == 0) "base.apk" else file.name }
        if (entryNames.distinct().size != entryNames.size) return null
        val validCached = outFile.exists() && try {
            ZipFile(outFile).use { zip ->
                zip.size() == sources.size && sources.indices.all { index ->
                    zip.getEntry(entryNames[index])?.size == sources[index].length()
                }
            }
        } catch (_: Exception) { false }
        if (validCached) {
            return SelectedFile(
                uri = Uri.fromFile(outFile),
                name = bundleName,
                mimeType = "application/zip",
                size = outFile.length()
            )
        }
        val tmpFile = File(outDir, "$bundleName.tmp")
        val buffer = ByteArray(64 * 1024)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile), 64 * 1024)).use { zos ->
            zos.setLevel(0)
            sources.forEachIndexed { idx, src ->
                zos.putNextEntry(ZipEntry(entryNames[idx]))
                BufferedInputStream(FileInputStream(src), 64 * 1024).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
            }
        }
        if (outFile.exists()) outFile.delete()
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }
        SelectedFile(
            uri = Uri.fromFile(outFile),
            name = bundleName,
            mimeType = "application/zip",
            size = outFile.length()
        )
    } catch (_: Exception) {
        null
    }
}
