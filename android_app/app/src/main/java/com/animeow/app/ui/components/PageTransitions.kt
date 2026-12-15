package com.animeow.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.PageTransitionStyle
import kotlin.math.roundToInt

internal class PageTransitions(
    private val style: PageTransitionStyle,
    private val motion: MotionLevel,
    transparentPages: Boolean = false,
) {
    // Give shorter slides enough frames to settle in reduced motion.
    private val duration = scaledMotionDurationMillis(if (motion == MotionLevel.REDUCED) 400 else 320, motion)
    private val fadeThrough = transparentPages || motion == MotionLevel.REDUCED || style == PageTransitionStyle.SOFT_FADE
    private val fadeHandoff = duration * 2 / 5

    fun enter(direction: Int, foreground: Boolean = true, switchingTabs: Boolean = true): EnterTransition {
        if (motion == MotionLevel.NONE) return EnterTransition.None
        val distance = slideFraction(foreground, switchingTabs)
        var transition = if (distance == 0f) EnterTransition.None else slideInHorizontally(
            animationSpec = tween(duration, easing = AniMeowStandardEasing),
            initialOffsetX = { width -> (width * distance * direction).roundToInt() },
        )
        if (fadeThrough) {
            transition += fadeIn(tween(duration - fadeHandoff, delayMillis = fadeHandoff, easing = AniMeowStandardEasing))
        }
        return transition
    }

    fun exit(direction: Int, foreground: Boolean = false, switchingTabs: Boolean = true): ExitTransition {
        if (motion == MotionLevel.NONE) return ExitTransition.None
        val distance = slideFraction(foreground, switchingTabs)
        var transition = if (distance == 0f) ExitTransition.None else slideOutHorizontally(
            animationSpec = tween(duration, easing = AniMeowStandardEasing),
            targetOffsetX = { width -> (-width * distance * direction).roundToInt() },
        )
        if (fadeThrough) {
            transition += fadeOut(tween(fadeHandoff, easing = AniMeowStandardEasing))
        }
        return transition
    }

    private fun slideFraction(foreground: Boolean, switchingTabs: Boolean): Float {
        val fraction = when (style) {
            PageTransitionStyle.REFINED_SLIDE -> if (foreground || switchingTabs) 1f else 0.24f
            PageTransitionStyle.SOFT_FADE -> 0f
        }
        return if (motion == MotionLevel.REDUCED) fraction * 0.06f else fraction
    }
}
