package com.auxi.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.auxi.app.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A small, asynchronous visual shared by the picker and the send list. */
@Composable
fun FileVisual(file: SelectedFile, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = auxiColors()
    val bitmap by produceState<Bitmap?>(null, file.uri, file.mimeType, file.previewPackageName) {
        val uri = file.uri ?: return@produceState
        value = cachedThumbnail("file:160:${file.uri}:${file.previewPackageName}") {
            try {
                when {
                    file.previewPackageName != null -> {
                        val drawable = context.packageManager.getApplicationIcon(file.previewPackageName)
                        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
                            drawable.setBounds(0, 0, 96, 96)
                            drawable.draw(android.graphics.Canvas(it))
                        }
                    }
                    file.mimeType.startsWith("image/") || file.mimeType.startsWith("video/") -> {
                        if (Build.VERSION.SDK_INT >= 29) {
                            try { context.contentResolver.loadThumbnail(uri, Size(160, 160), null) }
                            catch (_: Exception) { if (file.mimeType.startsWith("image/")) decodeImage(context, uri, 160) else videoThumbnail(context, uri) }
                        } else if (file.mimeType.startsWith("image/")) decodeImage(context, uri, 160)
                        else videoThumbnail(context, uri)
                    }
                    file.mimeType == "application/vnd.android.package-archive" && uri.scheme == "file" -> {
                        val info = context.packageManager.getPackageArchiveInfo(uri.path.orEmpty(), 0)
                        val app = info?.applicationInfo
                        if (app == null) null else {
                            app.sourceDir = uri.path
                            app.publicSourceDir = uri.path
                            val drawable = app.loadIcon(context.packageManager)
                            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
                                drawable.setBounds(0, 0, 96, 96)
                                drawable.draw(android.graphics.Canvas(it))
                            }
                        }
                    }
                    else -> null
                }
            } catch (_: Exception) { null }
        }
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else FileTypeGlyph(file.mimeType, colors.onSurfaceVariant)
        if (file.mimeType.startsWith("video/") && image != null) {
            Text("▶", color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = 0.65f)).padding(2.dp))
        }
    }
}

private fun decodeImage(context: android.content.Context, uri: android.net.Uri, maxSize: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= 28) {
        return android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val scale = maxOf(width, height).toFloat() / maxSize
            if (scale > 1f) decoder.setTargetSize((width / scale).toInt().coerceAtLeast(1), (height / scale).toInt().coerceAtLeast(1))
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) sample *= 2
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

private fun videoThumbnail(context: android.content.Context, uri: android.net.Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
        else null
    } finally { retriever.release() }
}

@Composable
fun FilePreviewDialog(file: SelectedFile, onDismiss: () -> Unit) {
    val colors = auxiColors()
    Dialog(onDismissRequest = onDismiss) {
        BoxWithConstraints {
        val mediaMaxWidth = maxWidth - 32.dp
        val mediaMaxHeight = (maxHeight - if (file.mimeType.startsWith("video/")) 210.dp else 112.dp).coerceAtLeast(1.dp)
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(colors.surfaceContainerHigh)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End) {
                Column(Modifier.weight(1f)) {
                    Text(fileDisplayName(file), color = colors.onSurface, fontFamily = AuxiTypography.Display,
                        fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${fileTypeLabel(file.mimeType)} · ${formatSize(file.size)}", color = colors.onSurfaceVariant,
                        fontFamily = AuxiTypography.Display, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerHighest)
                    .clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Text("×", color = colors.onSurface, fontSize = 26.sp)
                }
            }
            when {
                file.mimeType.startsWith("image/") -> ImagePreview(file, mediaMaxWidth, mediaMaxHeight)
                file.mimeType.startsWith("video/") || file.mimeType.startsWith("audio/") ->
                    PlaybackPreview(file, mediaMaxWidth, mediaMaxHeight)
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FileVisual(file, Modifier.size(64.dp))
                }
            }
        }
        }
    }
}

internal fun fitMedia(width: Int, height: Int, maxWidth: Dp, maxHeight: Dp): Pair<Dp, Dp> {
    val ratio = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
    val w = minOf(maxWidth.value.coerceAtLeast(0f), maxHeight.value.coerceAtLeast(0f) * ratio)
    return w.dp to (w / ratio).dp
}

@Composable
private fun ImagePreview(file: SelectedFile, maxWidth: Dp, maxHeight: Dp) {
    val context = LocalContext.current
    val colors = auxiColors()
    val image by produceState<Bitmap?>(null, file.uri) {
        val uri = file.uri ?: return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                decodeImage(context, uri, 2048)
            } catch (_: Exception) { null }
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        image?.let {
            val (width, height) = fitMedia(it.width, it.height, maxWidth, maxHeight)
            Image(it.asImageBitmap(), file.name,
                Modifier.size(width, height),
                contentScale = ContentScale.Fit)
        }
            ?: Text("Preview unavailable", color = colors.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
private fun PlaybackPreview(file: SelectedFile, maxWidth: Dp, maxHeight: Dp) {
    val context = LocalContext.current
    val colors = auxiColors()
    val video = file.mimeType.startsWith("video/")
    var videoView by remember(file.uri) { mutableStateOf<VideoView?>(null) }
    var audioPlayer by remember(file.uri) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(file.uri) { mutableStateOf(false) }
    var playing by remember(file.uri) { mutableStateOf(false) }
    var failed by remember(file.uri) { mutableStateOf(file.uri == null) }
    var duration by remember(file.uri) { mutableIntStateOf(0) }
    var position by remember(file.uri) { mutableIntStateOf(0) }
    var seeking by remember(file.uri) { mutableStateOf(false) }
    var videoWidth by remember(file.uri) { mutableIntStateOf(16) }
    var videoHeight by remember(file.uri) { mutableIntStateOf(9) }
    DisposableEffect(file.uri, video) {
        if (!video && file.uri != null) {
            try {
                audioPlayer = MediaPlayer().apply {
                    setDataSource(context, file.uri)
                    setOnPreparedListener {
                        ready = true
                        duration = it.duration.coerceAtLeast(0)
                        if (it.videoWidth > 0 && it.videoHeight > 0) {
                            videoWidth = it.videoWidth
                            videoHeight = it.videoHeight
                        }
                    }
                    setOnCompletionListener { playing = false; position = duration }
                    setOnErrorListener { _, _, _ -> failed = true; true }
                    prepareAsync()
                }
            } catch (_: Exception) { failed = true }
        }
        onDispose {
            try { videoView?.stopPlayback() } catch (_: Exception) { }
            try { audioPlayer?.release() } catch (_: Exception) { }
        }
    }
    LaunchedEffect(ready, playing, seeking) {
        while (ready && playing && !seeking) {
            position = try { if (video) videoView?.currentPosition ?: 0 else audioPlayer?.currentPosition ?: 0 } catch (_: Exception) { 0 }
            delay(200)
        }
    }
    if (failed) {
        Text("Playback unavailable for this file", color = colors.onSurfaceVariant, fontSize = 14.sp)
        return
    }
    if (video) {
        val (width, height) = fitMedia(videoWidth, videoHeight, maxWidth, maxHeight)
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    videoView = this
                    setOnPreparedListener { ready = true; duration = it.duration.coerceAtLeast(0) }
                    setOnCompletionListener { playing = false; position = duration }
                    setOnErrorListener { _, _, _ -> failed = true; true }
                    setVideoURI(file.uri)
                }
            },
            onRelease = { it.stopPlayback() },
            modifier = Modifier.size(width, height).background(Color.Black)
        )
    } else {
        FileVisual(file, Modifier.size(72.dp))
    }
    Slider(
        value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
        onValueChange = { seeking = true; position = it.toInt() },
        onValueChangeFinished = {
            try { if (video) videoView?.seekTo(position) else audioPlayer?.seekTo(position) } catch (_: Exception) { }
            seeking = false
        },
        valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
        enabled = ready
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${formatDuration(position.toLong())} / ${formatDuration(duration.toLong())}", color = colors.onSurfaceVariant, fontSize = 13.sp)
        Text(
            if (playing) "Pause" else "Play",
            color = colors.onSurface, fontSize = 16.sp,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHighest)
                .clickable(enabled = ready) {
                    try {
                        if (playing) {
                            if (video) videoView?.pause() else audioPlayer?.pause()
                        } else {
                            if (position >= duration && duration > 0) {
                                position = 0
                                if (video) videoView?.seekTo(0) else audioPlayer?.seekTo(0)
                            }
                            if (video) videoView?.start() else audioPlayer?.start()
                        }
                        playing = !playing
                    } catch (_: Exception) { failed = true }
                }.padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
}
