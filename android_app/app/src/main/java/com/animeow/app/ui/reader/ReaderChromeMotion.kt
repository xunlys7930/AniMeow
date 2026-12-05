package com.animeow.app.ui.reader

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.animeow.app.ui.components.AniMeowContinuityEasing
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

@Composable
internal fun rememberReaderChromeReveal(visible: Boolean, interceptBack: Boolean, onBack: () -> Unit): State<Float> {
    val motion = LocalMotionLevel.current
    val immediate = rememberUpdatedState(if (visible) 1f else 0f)
    val reveal = remember { Animatable(immediate.value) }
    var seeking by remember { mutableStateOf(false) }
    val spec = motionAnimationSpec<Float>(220, AniMeowContinuityEasing)
    val latestOnBack by rememberUpdatedState(onBack)

    LaunchedEffect(visible, seeking, motion) {
        if (!seeking) reveal.animateTo(if (visible) 1f else 0f, spec)
    }

    PredictiveBackHandler(enabled = interceptBack) { events ->
        if (visible && motion == MotionLevel.FULL) {
            val start = reveal.value
            seeking = true
            try {
                events.collect { event -> reveal.snapTo(start * (1f - event.progress.coerceIn(0f, 1f))) }
                latestOnBack()
            } finally {
                seeking = false
            }
        } else {
            events.collect {}
            latestOnBack()
        }
    }

    return if (motion == MotionLevel.NONE) immediate else reveal.asState()
}

@Composable
internal fun Modifier.readerChromeSlide(reveal: State<Float>, top: Boolean): Modifier {
    val motion = LocalMotionLevel.current
    return graphicsLayer {
        val direction = if (top) -1f else 1f
        translationY = if (motion == MotionLevel.FULL) size.height * (1f - reveal.value) * direction else 0f
        alpha = if (motion == MotionLevel.REDUCED) reveal.value else 1f
    }
}
