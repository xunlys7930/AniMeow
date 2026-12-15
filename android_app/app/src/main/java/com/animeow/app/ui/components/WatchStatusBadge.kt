package com.animeow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.animeow.app.ui.theme.readableAccent
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.preferences.StatusBadgeBackground
import com.animeow.app.data.preferences.TrackerSettings

internal fun statusFillDefault(settings: TrackerSettings): Float {
    val sourceAlpha = if (settings.statusBadgeBackground == StatusBadgeBackground.CUSTOM)
        Color(settings.statusBadgeCustomColor).alpha else 1f
    return sourceAlpha * settings.infoLightBackgroundOpacity
}

internal fun tintedStatusBackground(status: Color, surface: Color): Color {
    val amount = if (surface.luminance() < 0.18f) 0.24f else 0.16f
    return Color(
        surface.red + (status.red - surface.red) * amount,
        surface.green + (status.green - surface.green) * amount,
        surface.blue + (status.blue - surface.blue) * amount,
    )
}

internal fun badgeTextShadow(ink: Color, fillOpacity: Float): androidx.compose.ui.graphics.Shadow? {
    if (fillOpacity >= 0.65f) return null
    val shade = if (ink.luminance() > 0.35f) Color.Black else Color.White
    return androidx.compose.ui.graphics.Shadow(shade.copy(alpha = 0.75f * (1f - fillOpacity)),
        androidx.compose.ui.geometry.Offset(0f, 1f), blurRadius = 4f)
}

@Composable
fun WatchStatusBadge(
    status: String,
    statusColor: Color,
    settings: TrackerSettings,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    style: TextStyle = MaterialTheme.typography.labelSmall,
) {
    val custom = com.animeow.app.ui.visual.fieldStyle(com.animeow.app.ui.visual.Part.STATUS)
    val background = custom?.fill?.takeIf { it >= 0 }?.let { Color(it) } ?: when (settings.statusBadgeBackground) {
        StatusBadgeBackground.SURFACE -> MaterialTheme.colorScheme.surface
        StatusBadgeBackground.STATUS -> statusColor
        StatusBadgeBackground.TINTED -> tintedStatusBackground(statusColor, MaterialTheme.colorScheme.surface)
        StatusBadgeBackground.CUSTOM -> Color(settings.statusBadgeCustomColor)
    }
    val opacity = if (!filled) 0f else settings.statusFillOpacity.takeIf { it >= 0f }
        ?: (background.alpha * settings.infoLightBackgroundOpacity)
    val foreground = custom?.ink?.takeIf { it >= 0 }?.let { Color(it) } ?: when {
        !filled -> statusColor
        custom != null && custom.fill >= 0 && filled -> if (background.luminance() > 0.179f) Color.Black else Color.White
        settings.statusBadgeBackground == StatusBadgeBackground.TINTED ->
            remember(statusColor, background) { readableAccent(statusColor, background) }
        settings.statusBadgeBackground == StatusBadgeBackground.SURFACE -> statusColor
        background.luminance() > 0.179f -> Color(0xFF151917)
        else -> Color.White
    }
    val badgeShape = RoundedCornerShape(settings.infoCornerDp.dp)
    val surfaceBorder = filled && settings.statusBadgeBackground == StatusBadgeBackground.SURFACE
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    Text(
        status,
        modifier = modifier.then(
            if (filled) Modifier
                .background(
                    background.copy(alpha = opacity),
                    badgeShape,
                )
                .then(
                    if (surfaceBorder) Modifier.border(0.6.dp, outlineColor.copy(alpha = if (settings.statusFillOpacity < 0f) 0.85f else 0.85f * opacity), badgeShape) else Modifier,
                )
                .padding(horizontal = (7 * settings.infoScale).dp, vertical = (3 * settings.infoScale).dp)
            else Modifier,
        ),
        style = style.copy(
            fontSize = style.fontSize * settings.infoScale,
            fontWeight = FontWeight.SemiBold,
            shadow = badgeTextShadow(foreground, opacity),
        ),
        color = foreground.copy(alpha = foreground.alpha * settings.infoTextOpacity),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatusBadgeControls(
    settings: TrackerSettings,
    onBackgroundChanged: (StatusBadgeBackground) -> Unit,
    onColorChanged: (Long) -> Unit,
    filled: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("状态气泡底色", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadgeBackground.entries.forEach { option ->
                FilterChip(settings.statusBadgeBackground == option, { onBackgroundChanged(option) }, label = { Text(option.displayName) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            WatchStatusBadge("在看", Color(0xFF2196F3), settings, filled = filled)
            WatchStatusBadge("看完", Color(0xFF4CAF50), settings, filled = filled)
            WatchStatusBadge("想看", Color(0xFFFF9800), settings, filled = filled)
        }
        if (settings.statusBadgeBackground == StatusBadgeBackground.CUSTOM) {
            CustomizableColorSelector(
                color = settings.statusBadgeCustomColor,
                presets = listOf(0xFF466B59, 0xFF506C9B, 0xFF79619A, 0xFFAA6565, 0xFFE7D8B1, 0xFF202824, 0xFFF3F1EA),
                onColorChanged = onColorChanged,
                dialogTitle = "状态气泡底色",
            )
        }
        if (settings.statusBadgeBackground == StatusBadgeBackground.STATUS || settings.statusBadgeBackground == StatusBadgeBackground.TINTED) {
            Text("各状态的颜色沿用「状态管理」中的设置", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
