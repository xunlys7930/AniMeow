package com.animeow.app.ui.components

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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

@Composable
fun AniMeowCoverPlaceholder(
    title: String,
    modifier: Modifier = Modifier,
    subjectType: String? = null,
    showLabel: Boolean = true,
) {
    val icon = when {
        subjectType?.isBookSubjectType() == true -> AppIcons.Book
        subjectType == "audio" -> AppIcons.Collection
        else -> AppIcons.Image
    }
    val shortTitle = title.trim().take(2)
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val gradient = remember(surfaceHigh, surfaceContainer) {
        Brush.linearGradient(colors = listOf(surfaceHigh, surfaceContainer))
    }
    Box(
        modifier = modifier
            .background(gradient)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AppIcon(
                icon = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
            if (showLabel && shortTitle.isNotEmpty()) {
                Text(
                    text = shortTitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelMedium,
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
