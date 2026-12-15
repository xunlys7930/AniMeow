package com.animeow.app.ui.navigation

import com.animeow.app.ui.theme.accentBackground

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.animeow.app.ui.components.GlassBackdrop
import com.animeow.app.ui.components.glassBackdropEffect
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.NavigationLabelMode
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

/** Scrollable pages reserve this space at their end while drawing behind the floating bar. */
val LocalFloatingNavigationInset = compositionLocalOf { 0.dp }

// Insets overlap. The keyboard is handled by the root scaffold, never added to the bar's height.
internal fun navigationSafeInsets(bars: WindowInsets, cutout: WindowInsets, gestures: WindowInsets): WindowInsets =
    bars.union(cutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        .union(gestures.only(WindowInsetsSides.Bottom))

@Composable
private fun navigationSafeInsets() = navigationSafeInsets(
    WindowInsets.navigationBars, WindowInsets.displayCutout, WindowInsets.mandatorySystemGestures,
)

@Composable
internal fun navigationSafeBottom(): androidx.compose.ui.unit.Dp {
    val density = LocalDensity.current
    val bottom = navigationSafeInsets().getBottom(density)
    return with(density) { bottom.toDp() }
}

@Composable
internal fun navigationDistanceLabel(extra: Int): String {
    val safe = (navigationSafeBottom().value + 0.5f).toInt()
    return "距屏幕底部约 ${safe + extra.coerceIn(0, 40)} dp，含系统安全区 $safe dp。留白设为 0 时仍避开手势和导航键。高度不足时会自动缩小留白。"
}

// Measure the real bar before allocating decorative space. In a short split-screen
// window a 40 dp gap must never steal room from labels or the minimum touch height.
private fun Modifier.navigationBottomGap(requested: Int) = layout { measurable, constraints ->
    val bar = measurable.measure(constraints.copy(minHeight = 0))
    val gap = requested.coerceIn(0, 40).dp.roundToPx().coerceAtMost(constraints.maxHeight - bar.height)
    val height = (bar.height + gap).coerceAtLeast(constraints.minHeight)
    layout(bar.width, height) { bar.placeRelative(0, height - gap - bar.height) }
}

@Composable
internal fun Modifier.navigationTabDrag(
    destinations: List<AppDestination>,
    current: AppDestination?,
    onSelected: (AppDestination) -> Unit,
    insets: WindowInsets? = null,
    onPreview: (AppDestination?) -> Unit = {},
): Modifier {
    if (destinations.size < 2) return this
    val layoutDirection = LocalLayoutDirection.current
    val latestCurrent by rememberUpdatedState(current)
    val selectDestination by rememberUpdatedState(onSelected)
    val preview by rememberUpdatedState(onPreview)
    return pointerInput(destinations, layoutDirection, insets) {
        fun targetAt(position: Offset): AppDestination? {
            val slop = viewConfiguration.touchSlop
            val bottom = insets?.getBottom(this@pointerInput) ?: 0
            if (position.y < -slop || position.y > size.height - bottom + slop) return null
            val left = insets?.getLeft(this@pointerInput, layoutDirection) ?: 0
            val right = insets?.getRight(this@pointerInput, layoutDirection) ?: 0
            val fraction = ((position.x - left) / (size.width - left - right).coerceAtLeast(1)).coerceIn(0f, 1f)
            val fromLeft = (fraction * destinations.size).toInt().coerceAtMost(destinations.lastIndex)
            val index = if (layoutDirection == LayoutDirection.Rtl) destinations.lastIndex - fromLeft else fromLeft
            return destinations[index]
        }
        // A vertical move after the last horizontal delta must still cancel
        // selection when the user releases above the bar or in the gesture area.
        detectDragGestures(
            orientationLock = Orientation.Horizontal,
            shouldAwaitTouchSlop = { true },
            onDragStart = { _, trigger, _ -> preview(targetAt(trigger.position)) },
            onDragCancel = { preview(null) },
            onDragEnd = { up ->
                val target = targetAt(up.position)
                preview(null)
                if (target != null && target != latestCurrent) selectDestination(target)
            },
            onDrag = { change, _ -> preview(targetAt(change.position)) },
        )
    }
}

/** Live navigation and customization previews use exactly the same component. */
@Composable
fun FloatingNavigationBar(
    settings: AppearanceSettings,
    destinations: List<AppDestination>,
    current: AppDestination?,
    onSelected: (AppDestination) -> Unit,
    modifier: Modifier = Modifier,
    applySystemInsets: Boolean = true,
    backdrop: GlassBackdrop? = null,
) {
    if (destinations.isEmpty()) return
    val glass = settings.activeNavigationBarStyle == NavigationBarStyle.LIQUID_GLASS
    val layoutDirection = LocalLayoutDirection.current
    val accentColors = com.animeow.app.ui.theme.LocalAccentColorScheme.current
    val minimal = settings.activeNavigationBarStyle == NavigationBarStyle.MINIMAL
    val opacity = settings.floatingBarOpacity.coerceIn(0f, 1f)
    val shape = RoundedCornerShape(settings.floatingBarCornerRadius.coerceIn(0, 48).dp)
    Box(
        modifier = modifier.fillMaxWidth().then(
            if (applySystemInsets) Modifier.windowInsetsPadding(navigationSafeInsets()) else Modifier,
        ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        BoxWithConstraints(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            val density = LocalDensity.current
            val labelSize = MaterialTheme.typography.labelSmall.fontSize
            // Resolve widths in whole pixels. Rounding two half-pixel margins up can
            // otherwise take the last pixel from an already minimum-width tab.
            val minCellPx = with(density) {
                val minWidth = if (settings.navigationLabelMode == NavigationLabelMode.ICONS_ONLY) 48.dp
                    else maxOf(48.dp, labelSize.toDp() * 2 + 8.dp)
                kotlin.math.ceil(minWidth.toPx()).toInt()
            }
            val edgePx = with(density) { 4.dp.roundToPx() }
            val requiredPx = minCellPx * destinations.size + 2 * edgePx
            val maxMarginPx = ((constraints.maxWidth - requiredPx) / 2).coerceAtLeast(0)
            val margin = with(density) {
                settings.floatingBarHorizontalMargin.dp.roundToPx().coerceIn(0, maxMarginPx).toDp()
            }
            val edge = with(density) { edgePx.toDp() }
            val overflow = constraints.maxWidth < requiredPx
            var dragTarget by remember(glass, destinations, layoutDirection, overflow) {
                mutableStateOf<AppDestination?>(null)
            }
            // Tiny split-screen windows still need 48 dp targets. Scroll instead of shrinking cells.
            val rail = if (overflow) {
                val scroll = rememberScrollState()
                val index = destinations.indexOf(current)
                val viewportPx = constraints.maxWidth
                LaunchedEffect(index, viewportPx, minCellPx, edgePx) {
                    if (index >= 0) {
                        val centered = edgePx + minCellPx * index + (minCellPx - viewportPx) / 2
                        scroll.scrollTo(centered.coerceAtLeast(0))
                    }
                }
                Modifier.horizontalScroll(scroll).width(with(density) { requiredPx.toDp() })
            } else Modifier
            Box(Modifier.fillMaxWidth().padding(horizontal = margin).navigationBottomGap(settings.floatingBarBottomMargin)) {
                BoxWithConstraints(
                    Modifier.fillMaxWidth()
                        .shadow(if (minimal) 0.dp else (settings.floatingBarShadowElevation * 0.65f * opacity).dp, shape)
                        .clip(shape)
                        .then(if (glass) Modifier.glassBackdropEffect(backdrop, opacity, settings.floatingBarBlur,
                            MaterialTheme.colorScheme.surfaceContainer, blurIndependentOfTint = true)
                            else Modifier.background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = opacity)))
                        .then(if (minimal || opacity == 0f) Modifier else Modifier.border(
                            0.75.dp,
                            if (glass) Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.65f * opacity), MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f * opacity)))
                            else Brush.linearGradient(listOf(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f * opacity), MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f * opacity))), shape,
                        )).then(rail),
                ) {
                    val cellWidth = (maxWidth - edge * 2) / destinations.size
                    val selectedIndex = destinations.indexOf(dragTarget ?: current)
                    val indicatorX by animateDpAsState(edge + cellWidth * selectedIndex.coerceAtLeast(0), motionAnimationSpec(280), label = "navigation_indicator_x")
                    if (selectedIndex >= 0) {
                        Box(Modifier.matchParentSize()) {
                            if (minimal) {
                                Box(Modifier.align(Alignment.BottomStart).offset { IntOffset((indicatorX + (cellWidth - 20.dp) / 2).roundToPx(), 0) }
                                    .padding(bottom = 3.dp).width(20.dp).height(3.dp).clip(CircleShape).accentBackground(com.animeow.app.ui.theme.LocalAccentPaint.current))
                            } else {
                                Box(Modifier.offset { IntOffset((indicatorX + 3.dp).roundToPx(), 0) }.fillMaxHeight().padding(vertical = 6.dp)
                                    .width(cellWidth - 6.dp).clip(CircleShape)
                                    .background(accentColors.primaryContainer.copy(alpha = if (glass) 0.62f else 1f))
                                    .then(if (settings.accentGradient.mode != com.animeow.app.ui.theme.AccentMode.SOLID)
                                        Modifier.accentBackground(com.animeow.app.ui.theme.LocalAccentPaint.current, 0.18f) else Modifier)
                                    .then(if (glass) Modifier.border(0.5.dp, Color.White.copy(alpha = 0.35f), CircleShape) else Modifier))
                            }
                        }
                    }
                    val dragModifier = if (overflow) Modifier else {
                        Modifier.navigationTabDrag(destinations, current, onSelected) { dragTarget = it }
                    }
                    Row(
                        Modifier.fillMaxWidth().selectableGroup().padding(horizontal = edge).then(dragModifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        destinations.forEach { destination ->
                            val selected = current == destination
                            Box(
                                Modifier.weight(1f).heightIn(min = settings.floatingBarHeight.coerceIn(48, 80).dp)
                                    // Only the outer bar is rounded. Keep adjacent hit areas contiguous.
                                    .selectable(selected, role = Role.Tab, onClick = { onSelected(destination) })
                                    .semantics { contentDescription = destination.label },
                                contentAlignment = Alignment.Center,
                            ) {
                                NavigationTabContent(destination, selected, settings.navigationLabelMode, glass)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationTabContent(
    destination: AppDestination,
    selected: Boolean,
    labelMode: NavigationLabelMode,
    glass: Boolean,
) {
    val motion = LocalMotionLevel.current
    val accent = com.animeow.app.ui.theme.LocalAccentColorScheme.current
    val inactive = if (glass) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f)
        else MaterialTheme.colorScheme.onSurfaceVariant
    val foreground by animateColorAsState(if (selected) accent.primary else inactive,
        motionAnimationSpec(180), label = "navigation_color")
    val scale by animateFloatAsState(if (selected && motion == MotionLevel.FULL) 1.06f else 1f,
        motionAnimationSpec(240), label = "navigation_scale")
    val hasLabel = labelMode != NavigationLabelMode.ICONS_ONLY
    val show = labelMode == NavigationLabelMode.ALWAYS || (hasLabel && selected)
    val visibility by animateFloatAsState(if (show) 1f else 0f,
        motionAnimationSpec(200), label = "navigation_label")
    // Keep the measured height fixed when the selected label moves between tabs.
    // Only layer transforms depend on the animation, even with a large system font.
    var labelHeight by remember { mutableIntStateOf(0) }
    Column(Modifier.padding(horizontal = 2.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(if (selected) destination.selectedIcon else destination.icon, null,
            Modifier.size(22.dp).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = if (labelMode == NavigationLabelMode.SELECTED) {
                    (labelHeight + 2.dp.toPx()) * (1f - visibility) / 2f
                } else 0f
            }, tint = foreground)
        if (hasLabel) {
            Text(destination.label, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.onSizeChanged { labelHeight = it.height }
                    .graphicsLayer {
                        alpha = visibility
                        translationY = if (motion == MotionLevel.FULL) (1f - visibility) * 3.dp.toPx() else 0f
                    }
                    .clearAndSetSemantics { },
                color = foreground, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
