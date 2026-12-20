package com.auxi.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.auxi.app.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun distinctDisplayFiles(files: List<SelectedFile>): List<SelectedFile> =
    files.distinctBy { file ->
        file.uri?.toString() ?: Triple(file.name, file.mimeType, file.size)
    }

@Composable
internal fun fileDisplayName(file: SelectedFile): String {
    val context = LocalContext.current.applicationContext
    val pkg = file.previewPackageName ?: return file.name
    val name by produceState("Application", context, pkg) {
        value = withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                context.packageManager.getApplicationLabel(info).toString().ifBlank { "Application" }
            } catch (_: Exception) { "Application" }
        }
    }
    return name
}

internal fun fileTypeLabel(mimeType: String): String = when {
    mimeType.startsWith("image/") -> "Image"
    mimeType.startsWith("video/") -> "Video"
    mimeType.startsWith("audio/") -> "Audio"
    mimeType == "application/vnd.android.package-archive" -> "Application"
    mimeType.startsWith("text/") -> "Text document"
    mimeType == "application/pdf" -> "PDF document"
    else -> "File"
}

@Composable
internal fun FileTypeGlyph(mimeType: String, color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier) { drawFileTypeIcon(mimeType, color) }
}
