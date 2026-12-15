package com.animeow.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import com.animeow.app.data.local.subjectTypeDisplayName
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

internal fun AnimeEntity.liveActionYear(): String? {
    if (subjectType != SUBJECT_TYPE_LIVE_ACTION) return null
    return airDate?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) && it != "0000" }
}

@Composable
internal fun FilmDetailStatus(anime: AnimeEntity) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(shape = MaterialTheme.shapes.small, color = colors.secondaryContainer) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                AppIcon(AppIcons.Television, null, Modifier.size(16.dp))
                Text(listOfNotNull(subjectTypeDisplayName(anime.subjectType), anime.liveActionYear()).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(anime.status, style = MaterialTheme.typography.titleMedium, color = colors.primary,
            fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun FilmCoverPlaceholder(title: String, modifier: Modifier, showLabel: Boolean) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier.drawWithCache {
            val gradient = Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceContainerHigh))
            val unit = (size.minDimension / 24f).coerceAtMost(6.dp.toPx())
            val hole = Size(unit, unit * 1.5f)
            val radius = CornerRadius(unit / 4)
            val count = if (unit > 0) (size.height / (unit * 3)).toInt().coerceAtMost(64) else 0
            val ink = colors.onSurfaceVariant.copy(alpha = 0.18f)
            onDrawBehind {
                drawRect(gradient)
                repeat(count) { i ->
                    val top = (i + 0.5f) * size.height / count - hole.height / 2
                    drawRoundRect(ink, Offset(unit, top), hole, radius)
                    drawRoundRect(ink, Offset(size.width - unit * 2, top), hole, radius)
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val showTitle = showLabel && maxWidth >= 112.dp && maxHeight >= 128.dp && title.isNotBlank()
        Column(Modifier.fillMaxWidth(0.74f), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AppIcon(AppIcons.Television, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
            if (showTitle) {
                Text(title.trim(), style = MaterialTheme.typography.labelMedium, color = colors.onSurface,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
