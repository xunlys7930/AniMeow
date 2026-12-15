package com.animeow.app.ui.branding

import com.animeow.app.ui.icons.AppIcons

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.animeow.app.data.branding.BrandingSettings
import com.animeow.app.data.branding.SplashBackgroundMode
import com.animeow.app.data.branding.SplashScaleMode
import com.animeow.app.ui.theme.MotionLevel
import java.io.File
import kotlinx.coroutines.delay

@Composable
fun BrandingSplash(
    settings: BrandingSettings,
    imageFile: File,
    motionLevel: MotionLevel,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var imageReady by remember(imageFile) { mutableStateOf(false) }
    val fadeDuration = (360 * motionLevel.durationScale).toInt()
    val imageAlpha by animateFloatAsState(
        targetValue = if (imageReady) 1f else 0f,
        animationSpec = tween(fadeDuration),
        label = "brandingSplashImage",
    )
    val background = when (settings.splashBackgroundMode) {
        SplashBackgroundMode.THEME -> MaterialTheme.colorScheme.background
        SplashBackgroundMode.BLACK -> Color.Black
        SplashBackgroundMode.WHITE -> Color.White
        SplashBackgroundMode.ACCENT -> MaterialTheme.colorScheme.primaryContainer
    }
    val contentScale = when (settings.splashScaleMode) {
        SplashScaleMode.COVER -> ContentScale.Crop
        SplashScaleMode.CONTAIN -> ContentScale.Fit
        SplashScaleMode.STRETCH -> ContentScale.FillBounds
    }
    val alignment = BiasAlignment(
        horizontalBias = settings.splashFocalX * 2f - 1f,
        verticalBias = settings.splashFocalY * 2f - 1f,
    )

    SplashLayer(imageReady, settings, motionLevel, background, onFinished, modifier) { finish ->
        AsyncImage(
            model = imageFile,
            contentDescription = "自定义启动封面",
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha },
            contentScale = contentScale,
            alignment = alignment,
            onSuccess = { imageReady = true },
            onError = { finish() },
        )
    }
}

// Keep the preloaded library out of the accessibility tree until the cover is dismissed.
internal fun Modifier.behindSplash(covered: Boolean) =
    if (covered) clearAndSetSemantics { } else this

@Composable
internal fun SplashLayer(
    imageReady: Boolean,
    settings: BrandingSettings,
    motionLevel: MotionLevel,
    background: Color,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (finish: () -> Unit) -> Unit,
) {
    val latestFinish by rememberUpdatedState(onFinished)
    val finish = remember {
        var finished = false
        {
            if (!finished) {
                finished = true
                latestFinish()
            }
        }
    }
    var showLoading by remember { mutableStateOf(false) }
    LaunchedEffect(imageReady, settings.splashDurationMillis) {
        if (imageReady) {
            delay(settings.splashDurationMillis.toLong())
        } else {
            // A local image should normally decode before a spinner is useful.
            delay(200)
            showLoading = true
            delay(2800)
        }
        finish()
    }
    Box(modifier = modifier.fillMaxSize().background(background).pointerInput(Unit) {
        // The library is already rendered below the splash. Never pass touches through.
        awaitPointerEventScope {
            while (true) awaitPointerEvent().changes.forEach { it.consume() }
        }
    }) {
        image(finish)
        if (!imageReady && showLoading) {
            val indicator = Modifier.fillMaxSize().wrapContentSize().semantics { contentDescription = "正在加载启动封面" }
            val ink = when (background) {
                Color.Black -> Color.White
                Color.White -> Color.Black
                MaterialTheme.colorScheme.primaryContainer -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onBackground
            }
            if (motionLevel == MotionLevel.FULL) {
                CircularProgressIndicator(modifier = indicator, color = ink)
            } else {
                Text("正在加载", modifier = indicator, color = ink)
            }
        }
        if (settings.tapToSkip) {
            Surface(
                onClick = finish,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomEnd)
                    .navigationBarsPadding().displayCutoutPadding().padding(20.dp),
                color = Color.Black.copy(alpha = 0.52f),
                contentColor = Color.White,
                shape = RoundedCornerShape(24.dp),
            ) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text("跳过", style = MaterialTheme.typography.labelLarge)
                    Icon(
                        icon = AppIcons.Skip,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}

