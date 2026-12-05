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
            if (!enabled) {
                holder.anim?.snapTo(1f)
                return@LaunchedEffect
            }
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        val anim = holder.anim ?: Animatable(1f).also { holder.anim = it }
                        val spec = if (motionLevel == MotionLevel.FULL) {
                            spring<Float>(dampingRatio = 0.72f, stiffness = 700f)
                        } else {
                            tween<Float>(
                                durationMillis = scaledMotionDurationMillis(120, motionLevel),
                                easing = AniMeowStandardEasing,
                            )
                        }
                        anim.animateTo(pressedScale, spec)
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val anim = holder.anim ?: return@collect
                        val spec = if (motionLevel == MotionLevel.FULL) {
                            spring<Float>(dampingRatio = 0.72f, stiffness = 700f)
                        } else {
                            tween<Float>(
                                durationMillis = scaledMotionDurationMillis(120, motionLevel),
                                easing = AniMeowStandardEasing,
                            )
                        }
                        anim.animateTo(1f, spec)
                    }
                }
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
