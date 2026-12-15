package com.animeow.app.ui.visual

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val LocalVisualPanelAlpha = compositionLocalOf { VisualPanelOpacity.SOLID.surfaceAlpha }
internal val LocalVisualCardAlpha = compositionLocalOf { VisualPanelOpacity.SOLID.cardAlpha }
internal val LocalVisualScrubbingKey = compositionLocalOf<String?> { null }
internal val LocalVisualOnScrubChange = compositionLocalOf<(String, Boolean) -> Unit> { { _, _ -> } }

@Composable
internal fun visualNonScrubAlpha(keepVisible: Boolean = false): Float {
    val activeKey = LocalVisualScrubbingKey.current
    return if (activeKey != null && !keepVisible) 0f else 1f
}

@Composable
internal fun VisualScrollablePane(
    maxHeight: Dp,
    scrollState: ScrollState = rememberScrollState(),
    contentSpacing: Dp = 8.dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isScrubbing = LocalVisualScrubbingKey.current != null
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val showScrollbar = scrollState.maxValue > 0 && !isScrubbing
    val showMoreHint = scrollState.canScrollForward && !isScrubbing
    val panelAlpha = LocalVisualPanelAlpha.current
    val fadeBaseColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = (panelAlpha * 0.96f).coerceIn(0.45f, 0.95f))

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .onSizeChanged { viewportHeightPx = it.height },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(end = if (scrollState.maxValue > 0) 8.dp else 0.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
            content = content,
        )

        if (showScrollbar && viewportHeightPx > 0) {
            val totalHeightPx = viewportHeightPx + scrollState.maxValue
            val trackHeightPx = (viewportHeightPx - with(density) { 12.dp.toPx() }).coerceAtLeast(24f)
            val thumbHeightPx = (trackHeightPx * (viewportHeightPx.toFloat() / totalHeightPx.toFloat()))
                .coerceIn(with(density) { 20.dp.toPx() }, trackHeightPx)
            val maxThumbOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
            val progress = (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
            val thumbOffsetPx = maxThumbOffsetPx * progress

            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(vertical = 6.dp)
                    .width(3.dp)
                    .fillMaxHeight(),
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                )
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, thumbOffsetPx.roundToInt()) }
                        .width(3.dp)
                        .height(with(density) { thumbHeightPx.toDp() })
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)),
                )
            }
        }

        AnimatedVisibility(
            visible = showMoreHint,
            enter = motionFadeIn(140),
            exit = motionFadeOut(120),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, fadeBaseColor),
                        ),
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .padding(bottom = 2.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            val stepPx = (viewportHeightPx * 0.55f).roundToInt().coerceAtLeast(160)
                            val target = (scrollState.value + stepPx).coerceAtMost(scrollState.maxValue)
                            scope.launch { scrollState.animateScrollTo(target) }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "还有更多 · 下滑",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        AppIcon(
                            AppIcons.Down,
                            contentDescription = "向下滚动查看更多选项",
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}

internal data class VisualSubSectionItem(
    val id: String,
    val label: String,
    val hasChanges: Boolean = false,
)

@Composable
internal fun VisualSubSectionBar(
    items: List<VisualSubSectionItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val cardAlpha = LocalVisualCardAlpha.current
    val panelAlpha = LocalVisualPanelAlpha.current
    val nonScrubAlpha = visualNonScrubAlpha()
    val fadeColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = (panelAlpha * 0.92f).coerceIn(0.4f, 0.94f))

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = nonScrubAlpha },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(end = if (scrollState.canScrollForward) 14.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = item.id == selectedId
                val bgColor = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
                val fgColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val stateDesc = buildString {
                    append(if (selected) "已选中" else "未选中")
                    if (item.hasChanges) append("，已修改")
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(
                            role = Role.Tab,
                            onClickLabel = "选择${item.label}",
                            onClick = { onSelect(item.id) },
                        )
                        .semantics(mergeDescendants = true) {
                            this.selected = selected
                            this.stateDescription = stateDesc
                            this.contentDescription = "${item.label}，$stateDesc"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = bgColor,
                        contentColor = fgColor,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            if (item.hasChanges) {
                                Spacer(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.primary,
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (scrollState.canScrollForward) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(20.dp)
                    .height(28.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, fadeColor),
                        ),
                    ),
            )
        }
    }
}
