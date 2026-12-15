package com.animeow.app.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.animeow.app.data.background.BackgroundScaleMode
import java.io.File

@Composable
fun WallpaperLayer(
    imageFile: File?,
    scaleMode: BackgroundScaleMode,
    opacity: Float,
    blurDp: Int,
    modifier: Modifier = Modifier,
) {
    if (imageFile == null || opacity <= 0f) return

    val context = LocalContext.current
    val request = remember(context, imageFile) {
        ImageRequest.Builder(context)
            .data(imageFile)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .allowRgb565(true)
            .build()
    }

    val contentScale = when (scaleMode) {
        BackgroundScaleMode.COVER -> ContentScale.Crop
        BackgroundScaleMode.CONTAIN -> ContentScale.Fit
        BackgroundScaleMode.STRETCH -> ContentScale.FillBounds
    }

    val clampedBlur = blurDp.coerceIn(0, 30)
    val blurModifier = remember(clampedBlur) {
        if (clampedBlur > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.blur(clampedBlur.dp)
        } else Modifier
    }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = contentScale,
            alpha = opacity.coerceIn(0f, 1f),
            modifier = Modifier.fillMaxSize().then(blurModifier),
        )
    }
}
