package com.animeow.app.ui.games

import android.content.res.Configuration
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.components.AniMeowContinuityEasing
import com.animeow.app.ui.components.AniMeowEnterEasing
import com.animeow.app.ui.components.AniMeowStandardEasing
import com.animeow.app.ui.components.scaledMotionDurationMillis
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.ThemeMode
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class TabPillMetric(
    val left: Float,
    val right: Float,
    val height: Int,
)

@Composable
fun MediaCategoryTabs(
    items: List<Pair<String, String>>,
    selectedKey: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotionLevel.current
    val scrollState = rememberScrollState()
    val metrics = remember { mutableStateMapOf<String, TabPillMetric>() }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val itemKeys = remember(items) { items.map { it.first }.toSet() }
    LaunchedEffect(itemKeys) {
        val staleKeys = metrics.keys.filter { it !in itemKeys }
        staleKeys.forEach { metrics.remove(it) }
    }

    val leftAnim = remember { Animatable(0f) }
    val rightAnim = remember { Animatable(0f) }
    val indicatorAlpha = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    var lastKey by remember { mutableStateOf<String?>(null) }

    val selectedMetric = metrics[selectedKey]
    LaunchedEffect(selectedKey, selectedMetric, motion) {
        val target = selectedMetric ?: return@LaunchedEffect
        val keyChanged = initialized && lastKey != selectedKey
        if (!initialized || !keyChanged) {
            initialized = true
            lastKey = selectedKey
            leftAnim.snapTo(target.left)
            rightAnim.snapTo(target.right)
            indicatorAlpha.snapTo(1f)
            return@LaunchedEffect
        }
        val previousLeft = leftAnim.value
        val previousRight = rightAnim.value
        lastKey = selectedKey
        when (motion) {
            MotionLevel.NONE -> {
                leftAnim.snapTo(target.left)
                rightAnim.snapTo(target.right)
                indicatorAlpha.snapTo(1f)
            }
            MotionLevel.REDUCED -> {
                leftAnim.snapTo(target.left)
                rightAnim.snapTo(target.right)
                indicatorAlpha.snapTo(0.35f)
                indicatorAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = scaledMotionDurationMillis(180, motion),
                        easing = AniMeowEnterEasing,
                    ),
                )
            }
            MotionLevel.FULL -> {
                indicatorAlpha.snapTo(1f)
                val movingRight = (target.left + target.right) >= (previousLeft + previousRight)
                val leadingDuration = 210
                val trailingDuration = 290
                val leftDuration = if (movingRight) trailingDuration else leadingDuration
                val rightDuration = if (movingRight) leadingDuration else trailingDuration
                coroutineScope {
                    launch {
                        leftAnim.animateTo(
                            targetValue = target.left,
                            animationSpec = tween(leftDuration, easing = AniMeowContinuityEasing),
                        )
                    }
                    launch {
                        rightAnim.animateTo(
                            targetValue = target.right,
                            animationSpec = tween(rightDuration, easing = AniMeowContinuityEasing),
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(selectedKey, selectedMetric, viewportWidthPx, motion) {
        val target = selectedMetric ?: return@LaunchedEffect
        if (viewportWidthPx <= 0) return@LaunchedEffect
        val left = target.left.roundToInt()
        val right = target.right.roundToInt()
        val visibleStart = scrollState.value
        val visibleEnd = visibleStart + viewportWidthPx
        val scrollTarget = when {
            left < visibleStart -> left
            right > visibleEnd -> (right - viewportWidthPx).coerceAtLeast(0)
            else -> null
        } ?: return@LaunchedEffect
        if (motion == MotionLevel.FULL) {
            scrollState.animateScrollTo(
                value = scrollTarget,
                animationSpec = tween(240, easing = AniMeowContinuityEasing),
            )
        } else {
            scrollState.scrollTo(scrollTarget)
        }
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Box(
            modifier = Modifier
                .onSizeChanged { viewportWidthPx = it.width }
                .horizontalScroll(scrollState)
                .padding(3.dp),
        ) {
            if (selectedMetric != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 1.dp,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .offset {
                            val displayLeft = if (initialized) leftAnim.value else selectedMetric.left
                            IntOffset(displayLeft.roundToInt(), 0)
                        }
                        .layout { measurable, _ ->
                            val displayLeft = if (initialized) leftAnim.value else selectedMetric.left
                            val displayRight = if (initialized) rightAnim.value else selectedMetric.right
                            val width = (displayRight - displayLeft).roundToInt().coerceAtLeast(0)
                            val height = selectedMetric.height.coerceAtLeast(0)
                            val placeable = measurable.measure(Constraints.fixed(width, height))
                            layout(width, height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .testTag("media_category_tab_indicator")
                        .graphicsLayer {
                            alpha = indicatorAlpha.value
                            if (motion == MotionLevel.FULL && initialized) {
                                val targetWidth = (selectedMetric.right - selectedMetric.left).coerceAtLeast(1f)
                                val currentWidth = (rightAnim.value - leftAnim.value).coerceAtLeast(0f)
                                val stretch = ((currentWidth - targetWidth) / targetWidth).coerceIn(0f, 0.5f)
                                scaleY = 1f - (stretch * 0.24f).coerceAtMost(0.12f)
                            }
                        },
                ) {}
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { (key, label) ->
                    val active = selectedKey == key
                    val labelColor by animateColorAsState(
                        targetValue = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = when (motion) {
                            MotionLevel.NONE -> snap()
                            MotionLevel.REDUCED -> tween(140, easing = AniMeowStandardEasing)
                            MotionLevel.FULL -> tween(200, easing = AniMeowStandardEasing)
                        },
                        label = "media_category_tab_text_color_$key",
                    )
                    Box(
                        modifier = Modifier
                            .onPlaced { coords ->
                                val pos = coords.positionInParent()
                                val metric = TabPillMetric(
                                    left = pos.x,
                                    right = pos.x + coords.size.width,
                                    height = coords.size.height,
                                )
                                if (metrics[key] != metric) {
                                    metrics[key] = metric
                                }
                            }
                            .clip(CircleShape)
                            .semantics { this.selected = active }
                            .clickable(role = Role.Tab, onClick = { onSelected(key) })
                            .heightIn(min = 34.dp)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = labelColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionTypeTabs(selected: String, onSelected: (String) -> Unit, visible: Set<String> = setOf("anime", "book", "game")) {
    val items = listOf("all" to "总览", "anime" to "动画", "book" to "书籍", "game" to "游戏", "audio" to "音声")
        .filter { it.first == "all" || it.first in visible }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        MediaCategoryTabs(
            items = items,
            selectedKey = selected,
            onSelected = onSelected,
        )
    }
}

@Preview(name = "浅色", showBackground = true, widthDp = 390)
@Preview(name = "深色", showBackground = true, widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CollectionTypeTabsPreview() {
    AniMeowTheme(settings = AppearanceSettings(themeMode = ThemeMode.SYSTEM)) {
        Surface(color = MaterialTheme.colorScheme.background) {
            var selected by remember { mutableStateOf("anime") }
            CollectionTypeTabs(
                selected = selected,
                onSelected = { selected = it },
                visible = setOf("anime", "book", "game", "audio"),
            )
        }
    }
}
