package com.animeow.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
    private val fadeThrough = transparentPages || style == PageTransitionStyle.SOFT_FADE
    private val fadeHandoff = duration * 2 / 5

    fun enter(direction: Int, foreground: Boolean = true, switchingTabs: Boolean = true): EnterTransition {
        if (motion == MotionLevel.NONE) return EnterTransition.None
        val distance = slideFraction(foreground, switchingTabs)
        var transition = if (distance == 0f) EnterTransition.None else slideInHorizontally(
            animationSpec = tween(duration, easing = AniMeowStandardEasing),
            initialOffsetX = { width -> (width * distance * direction).roundToInt() },
        )
        if (foreground && style == PageTransitionStyle.CARD_STACK && motion == MotionLevel.FULL) {
            transition += scaleIn(tween(duration, easing = AniMeowStandardEasing), initialScale = 0.94f)
        }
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
        if (foreground && style == PageTransitionStyle.CARD_STACK && motion == MotionLevel.FULL) {
            transition += scaleOut(tween(duration, easing = AniMeowStandardEasing), targetScale = 0.94f)
        }
        if (fadeThrough) {
            transition += fadeOut(tween(fadeHandoff, easing = AniMeowStandardEasing))
        }
        return transition
    }

    private fun slideFraction(foreground: Boolean, switchingTabs: Boolean): Float {
        val fraction = when (style) {
            PageTransitionStyle.REFINED_SLIDE -> if (foreground || switchingTabs) 1f else 0.24f
            PageTransitionStyle.PARALLAX -> if (foreground) 1f else if (switchingTabs) 0.28f else 0.16f
            PageTransitionStyle.CARD_STACK -> if (foreground) 1f else if (switchingTabs) 0.12f else 0.08f
            PageTransitionStyle.SOFT_FADE -> 0f
        }
        return if (motion == MotionLevel.REDUCED) fraction * 0.35f else fraction
    }
}
