package com.auxi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun QuietEmptyState(title: String, description: String, modifier: Modifier = Modifier) {
    val colors = auxiColors()
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = colors.onSurface, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center)
    }
}
