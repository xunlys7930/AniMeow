package com.animeow.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

@Stable
private class LazyPressScaleHolder {
    var anim by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
}

@Composable
fun Modifier.animatedPressClick(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val feedback = LocalActionFeedback.current
    val motionLevel = LocalMotionLevel.current
    val animated = if (motionLevel == MotionLevel.NONE) {
        this
    } else {
        val holder = remember { LazyPressScaleHolder() }
        val pressedScale = if (motionLevel == MotionLevel.FULL) 0.974f else 0.99f
        LaunchedEffect(interactionSource, enabled, motionLevel) {
            holder.anim?.snapTo(1f)
            if (!enabled) return@LaunchedEffect
            interactionSource.interactions
                .filter { it is PressInteraction.Press || it is PressInteraction.Release || it is PressInteraction.Cancel }
                .collectLatest { interaction ->
                    val anim = holder.anim ?: Animatable(1f).also { holder.anim = it }
                    val down = interaction is PressInteraction.Press
                    // A fast tap may deliver both events before the first frame. Give it
                    // a small rebound, but don't flash on a cancelled scroll gesture.
                    if (interaction is PressInteraction.Release && anim.value > (1f + pressedScale) / 2f) {
                        anim.snapTo((1f + pressedScale) / 2f)
                    }
                    val spec = if (!down && motionLevel == MotionLevel.FULL) {
                        spring<Float>(dampingRatio = 0.82f, stiffness = 800f)
                    } else {
                        tween<Float>(scaledMotionDurationMillis(if (down) 90 else 120, motionLevel), easing = AniMeowStandardEasing)
                    }
                    anim.animateTo(if (down) pressedScale else 1f, spec)
                }
        }
        graphicsLayer {
            val s = holder.anim?.value ?: 1f
            scaleX = s
            scaleY = s
        }
    }
    return if (onLongClick == null) {
        animated.clickable(
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = { feedback.tap(); onClick() },
        )
    } else {
        animated.combinedClickable(
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = onLongClickLabel,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onLongClick = { feedback.longPress(); onLongClick() },
            onClick = { feedback.tap(); onClick() },
        )
    }
}
