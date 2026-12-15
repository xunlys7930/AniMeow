package com.animeow.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.animeow.app.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

internal fun coverCrossfadeMillis(motionLevel: MotionLevel): Int = when (motionLevel) {
    MotionLevel.FULL -> 220
    MotionLevel.REDUCED -> 100
    MotionLevel.NONE -> 0
}

internal fun coverInitials(title: String): String {
    val value = title.trim()
    if (value.length <= 2) return value
    if (value.take(3).all { it.isLetterOrDigit() }) return value.take(2)
    val chars = android.icu.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
    chars.setText(value)
    chars.first()
    repeat(2) { if (chars.next() == android.icu.text.BreakIterator.DONE) return value }
    return value.substring(0, chars.current())
}

private val sceneryColors = listOf(
    Color(0xFF4978A6), Color(0xFF408679), Color(0xFF90649A),
    Color(0xFFB76954), Color(0xFF6979BB), Color(0xFFBB8650),
)

// Keep fallback art local and still. Its geometry only changes with the title or bounds.
private fun Modifier.coverScenery(seed: Int, surface: Color) = drawWithCache {
    val tone = sceneryColors[Math.floorMod(seed xor (seed ushr 16), sceneryColors.size)]
    val dark = surface.luminance() < 0.35f
    val sky = Brush.verticalGradient(listOf(
        lerp(surface, tone, if (dark) 0.36f else 0.26f), lerp(surface, tone, 0.08f), lerp(surface, tone, 0.23f),
    ))
    val width = size.width
    val height = size.height
    val sun = Offset(width * (if (seed and 2 == 0) 0.24f else 0.76f), height * 0.32f)
    val radius = size.minDimension * (0.085f + (seed ushr 5 and 7) * 0.005f)
    fun ridge(start: Float, peak: Float, across: Float, end: Float) = Path().apply {
        moveTo(0f, height * start)
        cubicTo(width * 0.3f, height * peak, width * 0.65f, height * across, width, height * end)
        lineTo(width, height)
        lineTo(0f, height)
        close()
    }
    val shift = (seed ushr 3 and 7) * 0.012f
    val far = ridge(0.68f + shift, 0.65f, 0.96f, 0.60f + shift)
    val near = ridge(0.84f, 0.89f + shift, 0.63f, 0.78f + shift)
    onDrawBehind {
        drawRect(sky)
        drawCircle(Color.White.copy(alpha = if (dark) 0.25f else 0.68f), radius, sun)
        drawPath(far, tone.copy(alpha = 0.22f))
        drawPath(near, tone.copy(alpha = 0.34f))
    }
}

@Composable
fun AniMeowCoverPlaceholder(
    title: String,
    modifier: Modifier = Modifier,
    subjectType: String? = null,
    showLabel: Boolean = true,
) {
    if (subjectType == com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION) {
        FilmCoverPlaceholder(title, modifier, showLabel)
        return
    }
    val icon = when {
        subjectType?.isBookSubjectType() == true -> AppIcons.Book
        subjectType == "audio" -> AppIcons.Collection
        else -> AppIcons.Image
    }
    val shortTitle = if (showLabel) remember(title) { coverInitials(title) } else ""
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val scenery = remember(title, surface) { Modifier.coverScenery(title.hashCode(), surface) }
    Box(
        modifier = modifier.then(scenery)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val monogram = shortTitle.isNotEmpty() && icon == AppIcons.Image
            if (!monogram) {
                AppIcon(
                    icon = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
            }
            if (shortTitle.isNotEmpty()) {
                Text(
                    text = shortTitle,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    style = if (monogram) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun AniMeowCoverImage(
    model: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholderTitle: String = contentDescription.orEmpty(),
    subjectType: String? = null,
    showPlaceholderLabel: Boolean = true,
    contentScale: ContentScale = ContentScale.Crop,
    alpha: Float = 1f,
    colorFilter: ColorFilter? = null,
) {
    if (model.isNullOrBlank()) {
        AniMeowCoverPlaceholder(
            title = placeholderTitle,
            modifier = modifier,
            subjectType = subjectType,
            showLabel = showPlaceholderLabel,
        )
        return
    }
    val context = LocalContext.current
    // The built-in sample must be ready on the first frame, including while dragging sliders.
    if (model.startsWith("android.resource://") &&
        (model == "android.resource://${context.packageName}/drawable/preview_cover" ||
            model == "android.resource://${context.packageName}/${R.drawable.preview_cover}")
    ) {
        Image(painterResource(R.drawable.preview_cover), contentDescription, modifier,
            contentScale = contentScale, alpha = alpha, colorFilter = colorFilter)
        return
    }
    val crossfadeMs = coverCrossfadeMillis(LocalMotionLevel.current)
    val request = remember(context, model, crossfadeMs) {
        ImageRequest.Builder(context)
            .data(model)
            .precision(coil.size.Precision.INEXACT)
            .allowRgb565(true)
            .apply {
                if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
            }
            .build()
    }
    var loadFailed by remember(model) { mutableStateOf(false) }

    val baseModifier = if (loadFailed) {
        modifier
    } else {
        modifier.background(MaterialTheme.colorScheme.surfaceContainer)
    }

    Box(modifier = baseModifier) {
        if (loadFailed) {
            AniMeowCoverPlaceholder(
                title = placeholderTitle,
                modifier = Modifier.fillMaxSize(),
                subjectType = subjectType,
                showLabel = showPlaceholderLabel,
            )
        } else {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                alpha = alpha,
                colorFilter = colorFilter,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Success -> {
                            if (loadFailed) loadFailed = false
                        }
                        is AsyncImagePainter.State.Error -> {
                            if (!loadFailed) loadFailed = true
                        }
                        else -> Unit
                    }
                },
            )
        }
    }
}
