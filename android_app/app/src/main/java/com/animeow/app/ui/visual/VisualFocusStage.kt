package com.animeow.app.ui.visual

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.animeow.app.data.preferences.CardProgressPlacement
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.components.HsvColorPickerDialog
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.components.motionFadeThroughSpec
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.glyph
import com.animeow.app.ui.navigation.AppDestination
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.theme.CoverBadgeStyle
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.DetailCardStyle
import com.animeow.app.ui.theme.DetailProgressMode
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.NavigationLabelMode
import com.animeow.app.ui.theme.RatingBadgeColorStyle
import com.animeow.app.ui.theme.RatingIconStyle
import com.animeow.app.ui.theme.canSetNavigationDestinationVisible
import com.animeow.app.ui.theme.isNavigationDestinationVisible
import com.animeow.app.ui.theme.withNavigationDestinationVisible
import kotlin.math.roundToInt

internal data class FocusCameraTransform(
    val scale: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val targetScreenRect: Rect? = null,
) {
    fun screenToCanvas(screenPoint: Offset): Offset {
        val safeScale = scale.coerceAtLeast(0.01f)
        return Offset(
            x = (screenPoint.x - translationX) / safeScale,
            y = (screenPoint.y - translationY) / safeScale,
        )
    }

    fun canvasToScreen(canvasRect: Rect): Rect = Rect(
        left = canvasRect.left * scale + translationX,
        top = canvasRect.top * scale + translationY,
        right = canvasRect.right * scale + translationX,
        bottom = canvasRect.bottom * scale + translationY,
    )
}

internal fun computeFocusCamera(
    viewportSize: IntSize,
    topInsetPx: Float,
    bottomInsetPx: Float,
    horizontalPadPx: Float,
    targetCanvasRect: Rect,
    fillFractionW: Float = 0.90f,
    fillFractionH: Float = 0.88f,
    userZoom: Float = 1f,
    userPan: Offset = Offset.Zero,
): FocusCameraTransform {
    if (viewportSize.width <= 1 || viewportSize.height <= 1 ||
        targetCanvasRect.isEmpty || targetCanvasRect.width <= 1f || targetCanvasRect.height <= 1f
    ) {
        return FocusCameraTransform()
    }
    val stageLeft = horizontalPadPx.coerceAtLeast(0f)
    val stageRight = (viewportSize.width - horizontalPadPx).coerceAtLeast(stageLeft + 1f)
    val stageTop = topInsetPx.coerceAtLeast(0f)
    val stageBottom = (viewportSize.height - bottomInsetPx).coerceAtLeast(stageTop + 1f)
    val stageRect = Rect(stageLeft, stageTop, stageRight, stageBottom)

    val fitScale = minOf(
        (stageRect.width * fillFractionW) / targetCanvasRect.width,
        (stageRect.height * fillFractionH) / targetCanvasRect.height,
    ).coerceIn(1.0f, 4.5f)
    val scale = (fitScale * userZoom).coerceIn(0.85f, 5.5f)
    val tx = stageRect.center.x - targetCanvasRect.center.x * scale + userPan.x
    val ty = stageRect.center.y - targetCanvasRect.center.y * scale + userPan.y
    val screenRect = Rect(
        left = targetCanvasRect.left * scale + tx,
        top = targetCanvasRect.top * scale + ty,
        right = targetCanvasRect.right * scale + tx,
        bottom = targetCanvasRect.bottom * scale + ty,
    )
    return FocusCameraTransform(
        scale = scale,
        translationX = tx,
        translationY = ty,
        targetScreenRect = screenRect,
    )
}

internal fun selectBestFocusNodeToken(
    nodes: Map<Any, VisualNodeRecord>,
    desiredPart: Part,
    preferredToken: Any?,
    rectOf: (LayoutCoordinates) -> Rect,
    visibleFractionOf: (LayoutCoordinates) -> Float,
): Pair<Any, VisualNodeRecord>? {
    if (nodes.isEmpty()) return null

    fun ownerCardCoords(coords: LayoutCoordinates): LayoutCoordinates? {
        if (!coords.isAttached) return null
        val cardCoords = nodes.values.asSequence()
            .filter { (it.part == Part.CARD || it.part == Part.SERIES_CARD) && it.coords.isAttached }
            .map { it.coords }
            .toSet()
        if (coords in cardCoords) return coords
        var parent: LayoutCoordinates? = coords.parentLayoutCoordinates
        while (parent != null) {
            if (parent in cardCoords) return parent
            parent = parent.parentLayoutCoordinates
        }
        val center = rectOf(coords).center
        return cardCoords.firstOrNull { rectOf(it).contains(center) }
    }

    val preferred = preferredToken?.let { nodes[it] }
    if (preferred != null && preferred.coords.isAttached) {
        if (preferred.part == desiredPart && visibleFractionOf(preferred.coords) >= 0.45f) {
            return preferredToken!! to preferred
        }
        val ownerCard = ownerCardCoords(preferred.coords)
        if (ownerCard != null) {
            if (desiredPart == Part.CARD || desiredPart == Part.SERIES_CARD) {
                val cardEntry = nodes.entries.firstOrNull { (_, record) ->
                    record.part == desiredPart && record.coords == ownerCard
                }
                if (cardEntry != null) return cardEntry.toPair()
            } else {
                val sameCardChild = nodes.entries.firstOrNull { (_, record) ->
                    record.part == desiredPart &&
                        record.coords.isAttached &&
                        ownerCardCoords(record.coords) == ownerCard &&
                        !rectOf(record.coords).isEmpty
                }
                if (sameCardChild != null) return sameCardChild.toPair()
            }
        }
    }

    val candidates = nodes.entries.filter { (_, record) ->
        record.part == desiredPart && record.coords.isAttached && !rectOf(record.coords).isEmpty
    }
    if (candidates.isEmpty()) return null

    return candidates.maxByOrNull { (_, record) ->
        val rect = rectOf(record.coords)
        val visible = visibleFractionOf(record.coords)
        val fullBonus = if (visible >= 0.85f) 1_000_000_000f else 0f
        fullBonus + visible * rect.width * rect.height
    }?.toPair()
}

@Composable
internal fun VisualFocusBackdropCanvas(
    targetScreenRect: Rect?,
    darkBackdrop: Boolean,
    backdropAlpha: Float,
    modifier: Modifier = Modifier,
) {
    if (backdropAlpha <= 0.01f) return
    val backdropColor = if (darkBackdrop) {
        Color(0xFF0E1117).copy(alpha = 0.86f * backdropAlpha)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.88f * backdropAlpha)
    }
    val borderColor = if (darkBackdrop) {
        Color.White.copy(alpha = 0.24f * backdropAlpha)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.36f * backdropAlpha)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
    ) {
        drawRect(color = backdropColor)
        if (targetScreenRect != null && !targetScreenRect.isEmpty) {
            val pad = 6.dp.toPx()
            val hole = Rect(
                left = targetScreenRect.left - pad,
                top = targetScreenRect.top - pad,
                right = targetScreenRect.right + pad,
                bottom = targetScreenRect.bottom + pad,
            )
            val corner = CornerRadius(18.dp.toPx(), 18.dp.toPx())
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(hole.left, hole.top),
                size = Size(hole.width, hole.height),
                cornerRadius = corner,
                blendMode = BlendMode.Clear,
            )
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(hole.left, hole.top),
                size = Size(hole.width, hole.height),
                cornerRadius = corner,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

internal enum class FocusAttr(val label: String) {
    COVER_RATIO("比例"),
    COVER_CORNER("圆角"),
    COVER_OPACITY("图透"),
    COVER_SATURATION("饱和度"),
    CARD_GAP("间距"),
    CARD_INFO_SCALE("字号"),
    CARD_INFO_ORDER("顺序"),
    TITLE_POS("标题摆放"),
    TITLE_SIZE("字号"),
    TITLE_LINES("行数"),
    TITLE_WEIGHT("粗细"),
    SERIES_COVER_STACK("堆叠"),
    SERIES_COVER_RATIO("比例"),
    SERIES_COVER_CORNER("圆角"),
    SERIES_TITLE_SIZE("字号"),
    SERIES_TITLE_LINES("行数"),
    SERIES_BADGE_VISIBLE("显示"),
    SERIES_QUICK_EDIT("快捷按钮"),
    SERIES_QUICK_EDIT_SIZE("大小"),
    SERIES_QUICK_EDIT_OPACITY("底色透明"),
    DETAIL_TITLE_SIZE("字号"),
    DETAIL_TITLE_LINES("行数"),
    DETAIL_TITLE_WEIGHT("粗细"),
    DETAIL_COVER_RATIO("比例"),
    DETAIL_COVER_CORNER("圆角"),
    DETAIL_PROGRESS_BAR_HEIGHT("进度条粗细"),
    DETAIL_HEADER_STYLE("卡片风格"),
    DETAIL_PROGRESS_MODE("进度方式"),
    PROGRESS_POS("位置"),
    PROGRESS_ALPHA("透明度"),
    CARD_FILL_ALPHA("卡片底色"),
    STATUS_FILL_ALPHA("填充"),
    RATING_FILL_ALPHA("填充"),
    STATUS_VISIBLE("显示"),
    STATUS_BADGE_STYLE("风格"),
    STATUS_CORNER("圆角"),
    STATUS_TEXT_ALPHA("字透"),
    RATING_VISIBLE("显示"),
    RATING_BGM("外站评分"),
    RATING_ICON("图标"),
    RATING_COLOR_STYLE("底色"),
    RATING_BADGE_STYLE("风格"),
    RATING_CORNER("圆角"),
    RATING_TEXT_ALPHA("字透"),
    META_VISIBLE("类型显示"),
    NAV_STYLE("风格"),
    NAV_LABELS("标签"),
    NAV_DIMENSIONS("尺寸"),
    NAV_ITEMS("入口"),
    FINE_SCALE("元素大小"),
    FINE_OFFSET("微移"),
    FINE_OPACITY("整体透明"),
    FINE_SIZE("宽高"),
    FINE_LAYER("层级"),
    FINE_COLOR("配色"),
    FINE_SCOPE("范围还原"),
}

internal fun focusAttributesFor(page: VisualPage, part: Part): List<FocusAttr> = buildList {
    when (part) {
        Part.COVER -> {
            if (page.supportsCoverAspectRatio) add(FocusAttr.COVER_RATIO)
            if (page.supportsCoverCorner) add(FocusAttr.COVER_CORNER)
            if (page.supportsCoverEffects) {
                add(FocusAttr.COVER_OPACITY)
                add(FocusAttr.COVER_SATURATION)
            }
        }
        Part.DETAIL_COVER -> {
            add(FocusAttr.DETAIL_COVER_RATIO)
            add(FocusAttr.DETAIL_COVER_CORNER)
        }
        Part.CARD -> {
            if (page.supportsStatusRatingToggles) add(FocusAttr.CARD_FILL_ALPHA)
            if (page.supportsCardGap) add(FocusAttr.CARD_GAP)
            if (page.supportsStatusRatingToggles) add(FocusAttr.CARD_INFO_SCALE)
            if (page.supportsCardOrder) add(FocusAttr.CARD_INFO_ORDER)
        }
        Part.SERIES_CARD -> {
            if (page == VisualPage.TRACKER) add(FocusAttr.CARD_FILL_ALPHA)
            add(FocusAttr.SERIES_QUICK_EDIT)
            add(FocusAttr.CARD_GAP)
            add(FocusAttr.SERIES_TITLE_SIZE)
            add(FocusAttr.SERIES_TITLE_LINES)
        }
        Part.SERIES_COVER -> {
            add(FocusAttr.SERIES_COVER_STACK)
            add(FocusAttr.SERIES_COVER_RATIO)
            add(FocusAttr.SERIES_COVER_CORNER)
        }
        Part.SERIES_TITLE -> {
            add(FocusAttr.SERIES_TITLE_SIZE)
            add(FocusAttr.SERIES_TITLE_LINES)
            add(FocusAttr.TITLE_WEIGHT)
            add(FocusAttr.TITLE_POS)
        }
        Part.SERIES_BADGE -> {
            add(FocusAttr.SERIES_BADGE_VISIBLE)
            add(FocusAttr.STATUS_BADGE_STYLE)
            add(FocusAttr.STATUS_CORNER)
            add(FocusAttr.STATUS_TEXT_ALPHA)
        }
        Part.SERIES_EDIT_BUTTON -> {
            add(FocusAttr.SERIES_QUICK_EDIT)
            add(FocusAttr.SERIES_QUICK_EDIT_SIZE)
            add(FocusAttr.SERIES_QUICK_EDIT_OPACITY)
        }
        Part.SERIES_SUMMARY -> {
            add(FocusAttr.META_VISIBLE)
        }
        Part.TITLE -> {
            if (page.supportsTitlePosition) add(FocusAttr.TITLE_POS)
            if (page.supportsTitleTypography) {
                add(FocusAttr.TITLE_SIZE)
                add(FocusAttr.TITLE_LINES)
                add(FocusAttr.TITLE_WEIGHT)
            }
        }
        Part.DETAIL_TITLE -> {
            add(FocusAttr.DETAIL_TITLE_SIZE)
            add(FocusAttr.DETAIL_TITLE_LINES)
            add(FocusAttr.DETAIL_TITLE_WEIGHT)
        }
        Part.DETAIL_HEADER -> {
            add(FocusAttr.DETAIL_HEADER_STYLE)
        }
        Part.DETAIL_PROGRESS -> {
            add(FocusAttr.DETAIL_PROGRESS_MODE)
        }
        Part.DETAIL_PROGRESS_BAR -> {
            add(FocusAttr.DETAIL_PROGRESS_BAR_HEIGHT)
        }
        Part.PROGRESS -> {
            if (page.supportsProgressPlacement) {
                add(FocusAttr.PROGRESS_POS)
                add(FocusAttr.PROGRESS_ALPHA)
            }
        }
        Part.STATUS -> {
            if (page.supportsStatusRatingToggles) {
                add(FocusAttr.STATUS_VISIBLE)
                add(FocusAttr.STATUS_FILL_ALPHA)
                if (page.supportsCoverBadgeStyle) add(FocusAttr.STATUS_BADGE_STYLE)
                add(FocusAttr.STATUS_CORNER)
                add(FocusAttr.STATUS_TEXT_ALPHA)
            }
        }
        Part.RATING -> {
            if (page.supportsStatusRatingToggles) {
                add(FocusAttr.RATING_VISIBLE)
                add(FocusAttr.RATING_FILL_ALPHA)
                add(FocusAttr.RATING_BGM)
            }
            add(FocusAttr.RATING_ICON)
            add(FocusAttr.RATING_COLOR_STYLE)
            if (page.supportsStatusRatingToggles) {
                if (page.supportsCoverBadgeStyle) add(FocusAttr.RATING_BADGE_STYLE)
                add(FocusAttr.RATING_CORNER)
                add(FocusAttr.RATING_TEXT_ALPHA)
            }
        }
        Part.META -> {
            if (page.supportsMetaToggle) add(FocusAttr.META_VISIBLE)
        }
        Part.NAV_BAR -> {
            add(FocusAttr.NAV_STYLE)
            add(FocusAttr.NAV_LABELS)
            add(FocusAttr.NAV_DIMENSIONS)
            add(FocusAttr.NAV_ITEMS)
        }
        else -> Unit
    }

    if (part.isStylable) {
        add(FocusAttr.FINE_SCALE)
        add(FocusAttr.FINE_OFFSET)
        add(FocusAttr.FINE_OPACITY)
        add(FocusAttr.FINE_SIZE)
        add(FocusAttr.FINE_LAYER)
        add(FocusAttr.FINE_COLOR)
        add(FocusAttr.FINE_SCOPE)
    }
}

internal fun isFocusAttrModified(
    attr: FocusAttr,
    draft: VisualDraft,
    part: Part,
    styleScope: String,
    offsetScope: String,
): Boolean {
    val a = draft.appearance
    val t = draft.tracker
    val key = part.styleKey
    val style = key?.let { draft.styleByKey(it, styleScope) }
    val offset = key?.let { Positions(offsetScope, t.visualOffsets).get(it) } ?: (0 to 0)

    return when (attr) {
        FocusAttr.COVER_RATIO -> a.coverAspectRatio != AppearanceSettings().coverAspectRatio
        FocusAttr.COVER_CORNER -> t.coverCornerDp != TrackerSettings().coverCornerDp
        FocusAttr.COVER_OPACITY -> t.coverImageOpacity != TrackerSettings().coverImageOpacity
        FocusAttr.COVER_SATURATION -> t.coverSaturation != TrackerSettings().coverSaturation
        FocusAttr.CARD_GAP -> t.cardGapDp >= 0
        FocusAttr.CARD_INFO_SCALE -> t.infoScale != TrackerSettings().infoScale
        FocusAttr.CARD_INFO_ORDER -> a.cardInfoOrder != AppearanceSettings().cardInfoOrder
        FocusAttr.TITLE_POS -> a.coverTitlePosition != AppearanceSettings().coverTitlePosition || !a.showTitle
        FocusAttr.TITLE_SIZE -> (style?.titleSizeSp ?: t.cardTitleSizeSp) != 0
        FocusAttr.TITLE_LINES -> (style?.titleLines ?: t.cardTitleLines) != 0
        FocusAttr.TITLE_WEIGHT -> (style?.titleWeight ?: t.cardTitleWeight) != 0
        FocusAttr.SERIES_COVER_STACK -> t.seriesCoverStackStyle != TrackerSettings().seriesCoverStackStyle
        FocusAttr.SERIES_COVER_RATIO -> t.seriesCoverAspectRatio.isNotEmpty()
        FocusAttr.SERIES_COVER_CORNER -> t.seriesCoverCornerDp >= 0f
        FocusAttr.SERIES_TITLE_SIZE -> t.seriesTitleSizeSp != 0
        FocusAttr.SERIES_TITLE_LINES -> t.seriesTitleLines != 0
        FocusAttr.SERIES_BADGE_VISIBLE -> !t.showCoverSeriesCount || !t.showSeriesCount
        FocusAttr.SERIES_QUICK_EDIT -> !a.showSeriesEditButton
        FocusAttr.SERIES_QUICK_EDIT_SIZE -> t.seriesQuickEditSizeDp != TrackerSettings().seriesQuickEditSizeDp
        FocusAttr.SERIES_QUICK_EDIT_OPACITY -> t.seriesQuickEditOpacity != TrackerSettings().seriesQuickEditOpacity
        FocusAttr.DETAIL_TITLE_SIZE -> t.detailTitleSizeSp != 0
        FocusAttr.DETAIL_TITLE_LINES -> t.detailTitleLines != 0
        FocusAttr.DETAIL_TITLE_WEIGHT -> t.detailTitleWeight != 0
        FocusAttr.DETAIL_COVER_RATIO -> t.detailCoverAspectRatio.isNotEmpty()
        FocusAttr.DETAIL_COVER_CORNER -> t.detailCoverCornerDp >= 0f
        FocusAttr.DETAIL_PROGRESS_BAR_HEIGHT -> t.detailProgressBarHeightDp != 0
        FocusAttr.DETAIL_HEADER_STYLE -> a.detailCardStyle != AppearanceSettings().detailCardStyle
        FocusAttr.DETAIL_PROGRESS_MODE -> a.detailProgressMode != AppearanceSettings().detailProgressMode
        FocusAttr.PROGRESS_POS -> t.progressPlacement != TrackerSettings().progressPlacement || !a.showProgress
        FocusAttr.PROGRESS_ALPHA -> t.coverProgressAlpha != TrackerSettings().coverProgressAlpha
        FocusAttr.CARD_FILL_ALPHA -> t.cardSurfaceOpacity != 1f
        FocusAttr.STATUS_FILL_ALPHA -> !a.statusChipFilled || t.statusFillOpacity >= 0f
        FocusAttr.RATING_FILL_ALPHA -> t.ratingFillOpacity >= 0f
        FocusAttr.STATUS_VISIBLE -> !a.showStatus || !t.showCoverStatus
        FocusAttr.STATUS_BADGE_STYLE, FocusAttr.RATING_BADGE_STYLE ->
            a.coverBadgeStyle != AppearanceSettings().coverBadgeStyle
        FocusAttr.STATUS_CORNER, FocusAttr.RATING_CORNER ->
            t.infoCornerDp != TrackerSettings().infoCornerDp
        FocusAttr.STATUS_TEXT_ALPHA, FocusAttr.RATING_TEXT_ALPHA ->
            t.infoTextOpacity != TrackerSettings().infoTextOpacity
        FocusAttr.RATING_VISIBLE -> !a.showRating || !t.showCoverRating
        FocusAttr.RATING_BGM -> t.showBangumiCardRating != TrackerSettings().showBangumiCardRating
        FocusAttr.RATING_ICON -> a.ratingIconStyle != AppearanceSettings().ratingIconStyle
        FocusAttr.RATING_COLOR_STYLE -> a.ratingBadgeColorStyle != AppearanceSettings().ratingBadgeColorStyle ||
            (a.ratingBadgeColorStyle == RatingBadgeColorStyle.CUSTOM && a.ratingBadgeCustomColor != AppearanceSettings().ratingBadgeCustomColor)
        FocusAttr.META_VISIBLE -> t.showSubjectType != TrackerSettings().showSubjectType
        FocusAttr.NAV_STYLE -> a.navigationBarStyle != AppearanceSettings().navigationBarStyle
        FocusAttr.NAV_LABELS -> a.navigationLabelMode != AppearanceSettings().navigationLabelMode
        FocusAttr.NAV_DIMENSIONS -> a.floatingBarBottomMargin != AppearanceSettings().floatingBarBottomMargin ||
            a.floatingBarHorizontalMargin != AppearanceSettings().floatingBarHorizontalMargin ||
            a.floatingBarHeight != AppearanceSettings().floatingBarHeight ||
            a.floatingBarOpacity != AppearanceSettings().floatingBarOpacity ||
            a.floatingBarCornerRadius != AppearanceSettings().floatingBarCornerRadius
        FocusAttr.NAV_ITEMS -> a.navigationOrder != AppearanceSettings().navigationOrder
        FocusAttr.FINE_SCALE -> (style?.scale ?: 100) != 100
        FocusAttr.FINE_OFFSET -> offset.first != 0 || offset.second != 0
        FocusAttr.FINE_OPACITY -> (style?.opacity ?: 100) != 100
        FocusAttr.FINE_SIZE -> (style?.widthDp ?: 0) > 0 || (style?.heightDp ?: 0) > 0
        FocusAttr.FINE_LAYER -> (style?.layer ?: 0) != 0
        FocusAttr.FINE_COLOR -> (style?.ink ?: -1L) >= 0L || (style?.fill ?: -1L) >= 0L
        FocusAttr.FINE_SCOPE -> false
    }
}

@Composable
internal fun VisualFocusTopBar(
    editor: VisualController,
    history: History,
    modifier: Modifier = Modifier,
) {
    val hasCustomView = editor.focusUserZoom != 1f || editor.focusUserPan != Offset.Zero
    val part = editor.selected
    var showMore by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${part.label}精修",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .weight(1f),
                )

                if (part.isCardChild || part.isSeriesCardChild) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                val next = if (editor.focusScope == VisualFocusScope.ELEMENT) {
                                    VisualFocusScope.CARD
                                } else {
                                    VisualFocusScope.ELEMENT
                                }
                                editor.switchFocusScope(next)
                            },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = editor.focusScope.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                Button(
                    onClick = { editor.exitFocusMode() },
                    enabled = !editor.busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("完成精修")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TextButton(
                    onClick = { editor.select(part.parent) },
                    enabled = part.isDetailChild || part.isCardChild || part.isSeriesCardChild,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text("上级", style = MaterialTheme.typography.labelMedium)
                }

                // 固定槽位：撤销
                IconButton(
                    onClick = history::undo,
                    enabled = history.canUndo && !editor.busy,
                    modifier = Modifier.size(48.dp),
                ) {
                    AppIcon(AppIcons.Undo, contentDescription = "撤销", modifier = Modifier.size(18.dp))
                }

                // 固定槽位：重做（常驻置灰不隐藏）
                IconButton(
                    onClick = history::redo,
                    enabled = history.canRedo && !editor.busy,
                    modifier = Modifier.size(48.dp),
                ) {
                    AppIcon(
                        AppIcons.Undo,
                        contentDescription = "重做",
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { scaleX = -1f },
                    )
                }

                Spacer(Modifier.weight(1f))

                // 更多选项（深浅背景、复位视野、预览）
                Box {
                    IconButton(
                        onClick = { showMore = true },
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(AppIcons.MoreVertical, contentDescription = "精修选项", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = showMore,
                        onDismissRequest = { showMore = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (editor.focusDarkBackdrop) "切换浅色背景" else "切换深色背景") },
                            onClick = {
                                editor.focusDarkBackdrop = !editor.focusDarkBackdrop
                                showMore = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("适配视野（当前视野倍率 ${(editor.focusUserZoom * 100).roundToInt()}%）") },
                            enabled = hasCustomView,
                            onClick = {
                                editor.resetFocusView()
                                showMore = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("纯预览画面") },
                            onClick = {
                                showMore = false
                                editor.preview = true
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun VisualFocusBottomBar(
    editor: VisualController,
    history: History,
    modifier: Modifier = Modifier,
) {
    val part = editor.selected
    val draft = history.current
    val page = editor.page
    val focusableParts = remember(page, editor.hasNavBar, part.isSeriesCardPart) {
        val all = page.parts(editor.hasNavBar).filter { it.supportsFocusOn(page) }
        if (page == VisualPage.TRACKER) {
            if (part.isSeriesCardPart) all.filter { it.isSeriesCardPart }
            else all.filterNot { it.isSeriesCardPart }
        } else {
            all
        }
    }
    val groups = remember(page, part) { VisualCapabilities.groupsFor(page, part) }
    val activeGroup = editor.activeIntentGroup.takeIf { it in groups } ?: groups.firstOrNull()
    val groupAttrs = remember(page, part, activeGroup) {
        if (activeGroup == null) emptyList() else VisualCapabilities.attrsForGroup(page, part, activeGroup)
    }
    val activeAttr = editor.activeFocusAttr?.takeIf { it in groupAttrs } ?: groupAttrs.firstOrNull()
    val isScrubbing = LocalVisualScrubbingKey.current != null
    val panelAlpha = LocalVisualPanelAlpha.current
    val effectiveAlpha = if (isScrubbing) 1f else panelAlpha
    val motionLevel = LocalMotionLevel.current

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = effectiveAlpha),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        ),
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!isScrubbing) {
                // 元素选择器（始终 ≤ 2 次点击切换到卡片/详情内任意可用对象）
                VisualElementPickerBar(
                    parts = focusableParts,
                    selected = part,
                    isModified = { candidate ->
                        VisualCapabilities.groupsFor(page, candidate).any { g ->
                            VisualCapabilities.hasGroupChanges(
                                page = page,
                                part = candidate,
                                group = g,
                                draft = draft,
                                styleScope = editor.styleScope,
                                offsetScope = editor.activeOffsetScope,
                            )
                        }
                    },
                    onSelect = { target ->
                        editor.select(target)
                        editor.resetFocusView()
                        val match = editor.resolveSelectedNode(
                            desiredPart = if (editor.focusScope == VisualFocusScope.CARD && (target.isCardChild || target.isSeriesCardChild)) target.cardHostPart else target,
                        )
                        editor.focusNodeToken = match?.first
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = VisualCapabilities.describeScope(
                            page = page,
                            part = part,
                            isLocalScope = editor.local,
                            subject = editor.activeSubjectScope,
                            attr = activeAttr,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (editor.focusUserZoom != 1f || editor.focusUserPan != Offset.Zero) {
                        Text(
                            text = "视野倍率 ${(editor.focusUserZoom * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                if (groups.isNotEmpty() && activeGroup != null) {
                    val groupItems = groups.map { group ->
                        VisualSubSectionItem(
                            id = group.id,
                            label = group.label,
                            hasChanges = VisualCapabilities.hasGroupChanges(
                                page = page,
                                part = part,
                                group = group,
                                draft = draft,
                                styleScope = editor.styleScope,
                                offsetScope = editor.activeOffsetScope,
                            ),
                        )
                    }
                    VisualSubSectionBar(
                        items = groupItems,
                        selectedId = activeGroup.id,
                        onSelect = { id ->
                            groups.firstOrNull { it.id == id }?.let(editor::selectIntentGroup)
                        },
                    )
                }
            }

            if (groupAttrs.isEmpty() || activeAttr == null) {
                FilledTonalButton(
                    onClick = { editor.exitFocusMode() },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(min = 48.dp),
                ) {
                    Text("调整模块布局")
                }
                return@Column
            }

            if (!isScrubbing && groupAttrs.size > 1) {
                val attrItems = groupAttrs.map { attr ->
                    VisualSubSectionItem(
                        id = attr.name,
                        label = attr.label,
                        hasChanges = isFocusAttrModified(
                            attr = attr,
                            draft = draft,
                            part = part,
                            styleScope = editor.styleScope,
                            offsetScope = editor.activeOffsetScope,
                        ),
                    )
                }
                VisualSubSectionBar(
                    items = attrItems,
                    selectedId = activeAttr.name,
                    onSelect = { id ->
                        editor.activeFocusAttr = FocusAttr.valueOf(id)
                    },
                )
            }

            AnimatedContent(
                targetState = activeAttr,
                transitionSpec = { motionFadeThroughSpec(motionLevel) },
                label = "focus_attr_control",
            ) { attr ->
                FocusAttributeControl(
                    attr = attr,
                    editor = editor,
                    history = history,
                )
            }
        }
    }
}

@Composable
private fun FocusAttributeControl(
    attr: FocusAttr,
    editor: VisualController,
    history: History,
) {
    val d = history.current
    val a = d.appearance
    val t = d.tracker
    val part = editor.selected
    val key = part.styleKey
    val scope = editor.styleScope
    val style = key?.let { d.styleByKey(it, scope) } ?: FieldStyle()

    fun apply(appearance: AppearanceSettings = a, tracker: TrackerSettings = t) =
        history.change(VisualDraft(appearance, tracker))

    val titleSizeSp = style.titleSizeSp ?: t.cardTitleSizeSp
    val titleLines = style.titleLines ?: t.cardTitleLines
    val titleWeight = style.titleWeight ?: t.cardTitleWeight

    fun changeStyle(value: FieldStyle?) {
        val styleKey = key ?: return
        history.change(d.styledByKey(styleKey, scope, value))
    }

    when (attr) {
        FocusAttr.COVER_RATIO -> {
            VisualChipGroup(
                values = CoverAspectRatio.entries,
                current = a.coverAspectRatio,
                textOf = { it.displayName },
            ) { apply(a.copy(coverAspectRatio = it)) }
        }
        FocusAttr.COVER_CORNER -> {
            VisualSliderRow(
                label = "封面圆角",
                value = t.coverCornerDp.toInt(),
                valueText = "${t.coverCornerDp.toInt()} dp",
                min = 0,
                max = 32,
                step = 2,
                scrubId = "focus_cover_corner",
                onChange = { apply(tracker = t.copy(coverCornerDp = it.toFloat())) },
            )
        }
        FocusAttr.COVER_OPACITY -> {
            VisualSliderRow(
                label = "图片不透明度",
                value = (t.coverImageOpacity * 100).toInt(),
                valueText = "${(t.coverImageOpacity * 100).toInt()}%",
                min = 35,
                max = 100,
                step = 5,
                scrubId = "focus_cover_opacity",
                onChange = { apply(tracker = t.copy(coverImageOpacity = it / 100f)) },
            )
        }
        FocusAttr.COVER_SATURATION -> {
            VisualSliderRow(
                label = "图片色彩饱和度",
                value = (t.coverSaturation * 100).toInt(),
                valueText = "${(t.coverSaturation * 100).toInt()}%",
                min = 0,
                max = 150,
                step = 10,
                scrubId = "focus_cover_saturation",
                onChange = { apply(tracker = t.copy(coverSaturation = it / 100f)) },
            )
        }
        FocusAttr.CARD_GAP -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VisualSwitchRow(
                    label = "自定义卡片间距",
                    checked = t.cardGapDp >= 0,
                    onCheckedChange = { enabled -> apply(tracker = t.copy(cardGapDp = if (enabled) 8 else -1)) },
                )
                if (t.cardGapDp >= 0) {
                    VisualSliderRow(
                        label = "间距大小",
                        value = t.cardGapDp,
                        valueText = "${t.cardGapDp}",
                        min = 0,
                        max = 24,
                        scrubId = "focus_card_gap",
                        onChange = { apply(tracker = t.copy(cardGapDp = it)) },
                    )
                }
            }
        }
        FocusAttr.CARD_INFO_SCALE -> {
            VisualSliderRow(
                label = "信息文字大小",
                value = (t.infoScale * 100).toInt(),
                valueText = "${(t.infoScale * 100).toInt()}%",
                min = 75,
                max = 135,
                step = 5,
                scrubId = "focus_info_scale",
                onChange = { apply(tracker = t.copy(infoScale = it / 100f)) },
            )
        }
        FocusAttr.CARD_INFO_ORDER -> {
            VisualScrollablePane(maxHeight = 148.dp) {
                VisualOrderList(
                    values = a.cardInfoOrder,
                    label = { it.displayName },
                    onReorder = { apply(a.copy(cardInfoOrder = it)) },
                )
            }
        }
        FocusAttr.TITLE_POS -> {
            VisualChipGroup(
                values = CoverTitlePosition.entries,
                current = if (a.showTitle) a.coverTitlePosition else CoverTitlePosition.HIDDEN,
                textOf = { it.displayName },
            ) { apply(a.copy(coverTitlePosition = it, showTitle = it != CoverTitlePosition.HIDDEN)) }
        }
        FocusAttr.TITLE_SIZE -> {
            VisualSliderRow(
                label = "标题大小",
                value = titleSizeSp.takeIf { it > 0 } ?: 14,
                valueText = if (titleSizeSp == 0) "自动" else "${titleSizeSp} sp",
                min = 10,
                max = 32,
                scrubId = "focus_title_size",
                onChange = { history.change(d.titleTypography(editor.styleScope, size = it)) },
                onReset = if (titleSizeSp != 0) {
                    { history.change(d.titleTypography(editor.styleScope, size = 0)) }
                } else null,
            )
        }
        FocusAttr.TITLE_LINES -> {
            VisualChipGroup(
                values = (0..5).toList(),
                current = titleLines,
                textOf = { if (it == 0) "自动" else "$it 行" },
            ) { history.change(d.titleTypography(editor.styleScope, lines = it)) }
        }
        FocusAttr.TITLE_WEIGHT -> {
            VisualChipGroup(
                values = listOf(0, 400, 500, 700, 900),
                current = titleWeight,
                textOf = {
                    when (it) {
                        0 -> "默认"
                        400 -> "常规"
                        500 -> "中等"
                        700 -> "粗体"
                        else -> "特粗"
                    }
                },
            ) { history.change(d.titleTypography(editor.styleScope, weight = it)) }
        }
        FocusAttr.SERIES_COVER_STACK -> {
            VisualChipGroup(
                values = com.animeow.app.data.preferences.SeriesCoverStackStyle.entries,
                current = t.seriesCoverStackStyle,
                textOf = { it.label },
            ) { apply(tracker = t.copy(seriesCoverStackStyle = it)) }
        }
        FocusAttr.SERIES_COVER_RATIO -> {
            val options = listOf("" to "跟随卡片") + CoverAspectRatio.entries.map { it.storageKey to it.displayName }
            VisualChipGroup(
                values = options.map { it.first },
                current = t.seriesCoverAspectRatio,
                textOf = { keyVal -> options.firstOrNull { it.first == keyVal }?.second ?: "跟随卡片" },
            ) { apply(tracker = t.copy(seriesCoverAspectRatio = it)) }
        }
        FocusAttr.SERIES_COVER_CORNER -> {
            val effective = if (t.seriesCoverCornerDp >= 0f) t.seriesCoverCornerDp.toInt() else t.coverCornerDp.toInt()
            VisualSliderRow(
                label = "系列封面圆角",
                value = effective,
                valueText = if (t.seriesCoverCornerDp < 0f) "跟随默认" else "$effective dp",
                min = 0,
                max = 28,
                step = 2,
                scrubId = "focus_series_cover_corner",
                onChange = { apply(tracker = t.copy(seriesCoverCornerDp = it.toFloat())) },
                onReset = if (t.seriesCoverCornerDp >= 0f) {
                    { apply(tracker = t.copy(seriesCoverCornerDp = -1f)) }
                } else null,
            )
        }
        FocusAttr.SERIES_TITLE_SIZE -> {
            VisualSliderRow(
                label = "系列标题字号",
                value = t.seriesTitleSizeSp.takeIf { it > 0 } ?: 14,
                valueText = if (t.seriesTitleSizeSp == 0) "跟随卡片" else "${t.seriesTitleSizeSp} sp",
                min = 10,
                max = 24,
                scrubId = "focus_series_title_size",
                onChange = { apply(tracker = t.copy(seriesTitleSizeSp = it)) },
                onReset = if (t.seriesTitleSizeSp != 0) {
                    { apply(tracker = t.copy(seriesTitleSizeSp = 0)) }
                } else null,
            )
        }
        FocusAttr.SERIES_TITLE_LINES -> {
            VisualChipGroup(
                values = (0..3).toList(),
                current = t.seriesTitleLines,
                textOf = { if (it == 0) "跟随卡片" else "$it 行" },
            ) { apply(tracker = t.copy(seriesTitleLines = it)) }
        }
        FocusAttr.SERIES_BADGE_VISIBLE -> {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                VisualSwitchRow(label = "封面显示系列角标", checked = t.showCoverSeriesCount) {
                    apply(tracker = t.copy(showCoverSeriesCount = it))
                }
                VisualSwitchRow(label = "角标显示作品数", checked = t.showSeriesCount) {
                    apply(tracker = t.copy(showSeriesCount = it))
                }
            }
        }
        FocusAttr.SERIES_QUICK_EDIT -> {
            VisualSwitchRow(label = "显示系列快捷编辑按钮", checked = a.showSeriesEditButton) {
                apply(a.copy(showSeriesEditButton = it))
            }
        }
        FocusAttr.SERIES_QUICK_EDIT_SIZE -> {
            VisualSliderRow(
                label = "按钮大小",
                value = t.seriesQuickEditSizeDp,
                valueText = "${t.seriesQuickEditSizeDp} dp",
                min = 18,
                max = 38,
                step = 2,
                scrubId = "focus_series_quick_edit_size",
                onChange = { apply(tracker = t.copy(seriesQuickEditSizeDp = it)) },
                onReset = if (t.seriesQuickEditSizeDp != TrackerSettings().seriesQuickEditSizeDp) {
                    { apply(tracker = t.copy(seriesQuickEditSizeDp = TrackerSettings().seriesQuickEditSizeDp)) }
                } else null,
            )
        }
        FocusAttr.SERIES_QUICK_EDIT_OPACITY -> {
            val alphaPct = (t.seriesQuickEditOpacity * 100).roundToInt()
            VisualSliderRow(
                label = "底色不透明度",
                value = alphaPct,
                valueText = "$alphaPct%",
                min = 20,
                max = 100,
                step = 5,
                scrubId = "focus_series_quick_edit_opacity",
                onChange = { apply(tracker = t.copy(seriesQuickEditOpacity = it / 100f)) },
                onReset = if (t.seriesQuickEditOpacity != TrackerSettings().seriesQuickEditOpacity) {
                    { apply(tracker = t.copy(seriesQuickEditOpacity = TrackerSettings().seriesQuickEditOpacity)) }
                } else null,
            )
        }
        FocusAttr.DETAIL_TITLE_SIZE -> {
            VisualSliderRow(
                label = "详情标题字号",
                value = t.detailTitleSizeSp.takeIf { it > 0 } ?: 24,
                valueText = if (t.detailTitleSizeSp == 0) "自动" else "${t.detailTitleSizeSp} sp",
                min = 14,
                max = 36,
                scrubId = "focus_detail_title_size",
                onChange = { apply(tracker = t.copy(detailTitleSizeSp = it)) },
                onReset = if (t.detailTitleSizeSp != 0) {
                    { apply(tracker = t.copy(detailTitleSizeSp = 0)) }
                } else null,
            )
        }
        FocusAttr.DETAIL_TITLE_LINES -> {
            VisualChipGroup(
                values = (0..4).toList(),
                current = t.detailTitleLines,
                textOf = { if (it == 0) "自动" else "$it 行" },
            ) { apply(tracker = t.copy(detailTitleLines = it)) }
        }
        FocusAttr.DETAIL_TITLE_WEIGHT -> {
            VisualChipGroup(
                values = listOf(0, 400, 500, 700, 900),
                current = t.detailTitleWeight,
                textOf = {
                    when (it) {
                        0 -> "默认"
                        400 -> "常规"
                        500 -> "中等"
                        700 -> "粗体"
                        else -> "特粗"
                    }
                },
            ) { apply(tracker = t.copy(detailTitleWeight = it)) }
        }
        FocusAttr.DETAIL_COVER_RATIO -> {
            val currentRatio = CoverAspectRatio.entries.firstOrNull { it.storageKey == t.detailCoverAspectRatio }
            VisualChipGroup(
                values = listOf<CoverAspectRatio?>(null) + CoverAspectRatio.entries,
                current = currentRatio,
                textOf = { it?.displayName ?: "自动" },
            ) { apply(tracker = t.copy(detailCoverAspectRatio = it?.storageKey.orEmpty())) }
        }
        FocusAttr.DETAIL_COVER_CORNER -> {
            VisualSliderRow(
                label = "详情封面圆角",
                value = if (t.detailCoverCornerDp < 0f) 12 else t.detailCoverCornerDp.toInt(),
                valueText = if (t.detailCoverCornerDp < 0f) "跟随主题" else "${t.detailCoverCornerDp.toInt()} dp",
                min = 0,
                max = 32,
                step = 2,
                scrubId = "focus_detail_cover_corner",
                onChange = { apply(tracker = t.copy(detailCoverCornerDp = it.toFloat())) },
                onReset = if (t.detailCoverCornerDp >= 0f) {
                    { apply(tracker = t.copy(detailCoverCornerDp = -1f)) }
                } else null,
            )
        }
        FocusAttr.DETAIL_PROGRESS_BAR_HEIGHT -> {
            VisualSliderRow(
                label = "进度条粗细",
                value = t.detailProgressBarHeightDp.takeIf { it > 0 } ?: 4,
                valueText = if (t.detailProgressBarHeightDp == 0) "默认" else "${t.detailProgressBarHeightDp} dp",
                min = 3,
                max = 16,
                scrubId = "focus_detail_progress_height",
                onChange = { apply(tracker = t.copy(detailProgressBarHeightDp = it)) },
                onReset = if (t.detailProgressBarHeightDp != 0) {
                    { apply(tracker = t.copy(detailProgressBarHeightDp = 0)) }
                } else null,
            )
        }
        FocusAttr.DETAIL_HEADER_STYLE -> {
            VisualChipGroup(
                label = "详情信息卡片风格",
                values = DetailCardStyle.entries,
                current = a.detailCardStyle,
                textOf = { it.displayName },
            ) { apply(a.copy(detailCardStyle = it)) }
        }
        FocusAttr.DETAIL_PROGRESS_MODE -> {
            VisualChipGroup(
                label = "详情进度交互方式",
                values = DetailProgressMode.entries,
                current = a.detailProgressMode,
                textOf = { it.displayName },
            ) { apply(a.copy(detailProgressMode = it)) }
        }
        FocusAttr.PROGRESS_POS -> {
            VisualChipGroup(
                values = CardProgressPlacement.entries,
                current = if (a.showProgress) t.progressPlacement else CardProgressPlacement.HIDDEN,
                textOf = { it.displayName },
            ) {
                apply(
                    a.copy(showProgress = it != CardProgressPlacement.HIDDEN),
                    t.copy(progressPlacement = it, showCoverProgress = it != CardProgressPlacement.HIDDEN),
                )
            }
        }
        FocusAttr.PROGRESS_ALPHA -> {
            VisualSliderRow(
                label = "进度条不透明度",
                value = (t.coverProgressAlpha * 100).toInt(),
                valueText = "${(t.coverProgressAlpha * 100).toInt()}%",
                min = 15,
                max = 95,
                step = 5,
                scrubId = "focus_progress_alpha",
                onChange = { apply(tracker = t.copy(coverProgressAlpha = it / 100f)) },
            )
        }
        FocusAttr.STATUS_VISIBLE -> {
            val visible = a.showStatus && t.showCoverStatus
            VisualSwitchRow(
                label = "显示状态",
                checked = visible,
                onCheckedChange = { next -> apply(a.copy(showStatus = next), t.copy(showCoverStatus = next)) },
            )
        }
        FocusAttr.RATING_VISIBLE -> {
            val visible = a.showRating && t.showCoverRating
            VisualSwitchRow(
                label = "显示评分",
                checked = visible,
                onCheckedChange = { next -> apply(a.copy(showRating = next), t.copy(showCoverRating = next)) },
            )
        }
        FocusAttr.RATING_BGM -> {
            VisualSwitchRow(
                label = "显示 Bangumi 评分",
                checked = t.showBangumiCardRating,
                onCheckedChange = { apply(tracker = t.copy(showBangumiCardRating = it)) },
            )
        }
        FocusAttr.RATING_ICON -> {
            @OptIn(ExperimentalLayoutApi::class)
            VisualScrollablePane(maxHeight = 148.dp) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    RatingIconStyle.entries.forEach { ratingStyle ->
                        FilterChip(
                            selected = a.ratingIconStyle == ratingStyle,
                            onClick = { apply(a.copy(ratingIconStyle = ratingStyle)) },
                            label = { Text(ratingStyle.displayName) },
                            leadingIcon = ratingStyle.glyph?.let { glyph ->
                                { AppIcon(glyph, null, Modifier.size(16.dp)) }
                            },
                        )
                    }
                }
            }
        }
        FocusAttr.RATING_COLOR_STYLE -> {
            var showRatingColorPicker by remember { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VisualChipGroup(
                    values = RatingBadgeColorStyle.entries,
                    current = a.ratingBadgeColorStyle,
                    textOf = { it.displayName },
                ) { apply(a.copy(ratingBadgeColorStyle = it)) }
                if (a.ratingBadgeColorStyle == RatingBadgeColorStyle.CUSTOM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(a.ratingBadgeCustomColor)),
                        )
                        Text(
                            text = "自定义底色",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { showRatingColorPicker = true }) {
                            Text("调整颜色")
                        }
                    }
                }
            }
            if (showRatingColorPicker) {
                HsvColorPickerDialog(
                    title = "评分角标自定义底色",
                    initialColor = a.ratingBadgeCustomColor,
                    onDismiss = { showRatingColorPicker = false },
                    onConfirm = { picked ->
                        apply(a.copy(ratingBadgeCustomColor = picked))
                        showRatingColorPicker = false
                    },
                )
            }
        }
        FocusAttr.STATUS_BADGE_STYLE, FocusAttr.RATING_BADGE_STYLE -> {
            VisualChipGroup(
                values = CoverBadgeStyle.entries,
                current = a.coverBadgeStyle,
                textOf = { it.displayName },
            ) { apply(a.copy(coverBadgeStyle = it)) }
        }
        FocusAttr.STATUS_CORNER, FocusAttr.RATING_CORNER -> {
            VisualSliderRow(
                label = "徽章圆角",
                value = t.infoCornerDp.toInt(),
                valueText = "${t.infoCornerDp.toInt()}",
                min = 0,
                max = 24,
                step = 2,
                scrubId = "focus_badge_corner",
                onChange = { apply(tracker = t.copy(infoCornerDp = it.toFloat())) },
            )
        }
        FocusAttr.CARD_FILL_ALPHA, FocusAttr.STATUS_FILL_ALPHA, FocusAttr.RATING_FILL_ALPHA ->
            CollectionFillControl(attr, a, t, { apply(tracker = it) }, { apply(a.copy(statusChipFilled = it)) })
        FocusAttr.STATUS_TEXT_ALPHA, FocusAttr.RATING_TEXT_ALPHA -> {
            VisualSliderRow(
                label = "信息文字不透明度",
                value = (t.infoTextOpacity * 100).toInt(),
                valueText = "${(t.infoTextOpacity * 100).toInt()}%",
                min = 35,
                max = 100,
                step = 5,
                scrubId = "focus_info_alpha",
                onChange = { apply(tracker = t.copy(infoTextOpacity = it / 100f)) },
            )
        }
        FocusAttr.META_VISIBLE -> {
            VisualSwitchRow(
                label = "显示作品类型",
                checked = t.showSubjectType,
                onCheckedChange = { apply(tracker = t.copy(showSubjectType = it, showCoverSubjectType = it)) },
            )
        }
        FocusAttr.NAV_STYLE -> {
            val activeStyle = a.navigationBarStyle
            VisualChipGroup(
                values = NavigationBarStyle.entries,
                current = activeStyle,
                textOf = { it.displayName },
            ) { navStyle ->
                apply(a.copy(navigationBarStyle = navStyle))
            }
        }
        FocusAttr.NAV_LABELS -> {
            VisualChipGroup(
                values = NavigationLabelMode.entries,
                current = a.navigationLabelMode,
                textOf = { it.displayName },
            ) { apply(a.copy(navigationLabelMode = it)) }
        }
        FocusAttr.NAV_DIMENSIONS -> {
            val activeStyle = a.navigationBarStyle
            if (!activeStyle.isFloating) {
                Text(
                    text = "当前为贴边导航样式，切换悬浮样式后可调尺寸与透明度",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                VisualScrollablePane(maxHeight = 148.dp) {
                    NavigationDimensionControls(a) { apply(it) }
                }
            }
        }
        FocusAttr.NAV_ITEMS -> {
            VisualScrollablePane(maxHeight = 152.dp) {
                val toggles = listOf(
                    "discovery" to "发现",
                    "calendar" to "日历",
                    "community" to "社区",
                    "statistics" to "统计",
                    "assistant" to "助手",
                )
                VisualStrip {
                    toggles.forEach { (route, label) ->
                        val visible = a.isNavigationDestinationVisible(route)
                        val canToggle = a.canSetNavigationDestinationVisible(route, !visible)
                        FilterChip(
                            selected = visible,
                            onClick = { if (canToggle) apply(a.withNavigationDestinationVisible(route, !visible)) },
                            enabled = canToggle,
                            label = { Text(label) },
                        )
                    }
                }
                val ordered = a.navigationOrder.mapNotNull { route -> AppDestination.entries.firstOrNull { it.route == route } }
                VisualOrderList(
                    values = ordered,
                    label = { it.label },
                    onReorder = { list -> apply(a.copy(navigationOrder = list.map { it.route })) },
                )
            }
        }
        FocusAttr.FINE_SCALE -> {
            VisualSliderRow(
                label = "元素大小",
                value = style.scale,
                valueText = "${style.scale}%",
                min = 50,
                max = 200,
                step = 5,
                scrubId = "focus_fine_scale",
                onChange = { changeStyle(style.copy(scale = it)) },
                onReset = if (style.scale != 100) { { changeStyle(style.copy(scale = 100)) } } else null,
            )
        }
        FocusAttr.FINE_OFFSET -> {
            val styleKey = key ?: return
            VisualNudgeControl(
                styleKey = styleKey,
                editor = editor,
                history = history,
                showSnapSwitch = true,
            )
        }
        FocusAttr.FINE_OPACITY -> {
            VisualSliderRow(
                label = "不透明度",
                value = style.opacity,
                valueText = "${style.opacity}%",
                min = 10,
                max = 100,
                step = 5,
                scrubId = "focus_fine_opacity",
                onChange = { changeStyle(style.copy(opacity = it)) },
            )
        }
        FocusAttr.FINE_SIZE -> {
            VisualScrollablePane(maxHeight = 152.dp) {
                VisualSwitchRow(
                    label = "固定宽度",
                    subtitle = if (style.widthDp > 0) "当前宽度 ${style.widthDp}" else "当前跟随内容自动适应",
                    checked = style.widthDp > 0,
                    onCheckedChange = { enabled -> changeStyle(style.copy(widthDp = if (enabled) 120 else 0)) },
                )
                if (style.widthDp > 0) {
                    VisualSliderRow(
                        label = "宽度数值",
                        value = style.widthDp,
                        valueText = "${style.widthDp}",
                        min = 24,
                        max = 360,
                        step = 4,
                        scrubId = "focus_fine_width",
                        onChange = { changeStyle(style.copy(widthDp = it)) },
                    )
                }
                VisualSwitchRow(
                    label = "固定高度",
                    subtitle = if (style.heightDp > 0) "当前高度 ${style.heightDp}" else "当前跟随内容自动适应",
                    checked = style.heightDp > 0,
                    onCheckedChange = { enabled -> changeStyle(style.copy(heightDp = if (enabled) 32 else 0)) },
                )
                if (style.heightDp > 0) {
                    VisualSliderRow(
                        label = "高度数值",
                        value = style.heightDp,
                        valueText = "${style.heightDp}",
                        min = 16,
                        max = 240,
                        step = 4,
                        scrubId = "focus_fine_height",
                        onChange = { changeStyle(style.copy(heightDp = it)) },
                    )
                }
            }
        }
        FocusAttr.FINE_LAYER -> {
            VisualSliderRow(
                label = "前后层级",
                value = style.layer,
                valueText = when {
                    style.layer > 0 -> "置前 +${style.layer}"
                    style.layer < 0 -> "置后 ${style.layer}"
                    else -> "默认"
                },
                min = -5,
                max = 5,
                scrubId = "focus_fine_layer",
                onChange = { changeStyle(style.copy(layer = it)) },
            )
        }
        FocusAttr.FINE_COLOR -> {
            var colorTarget by remember(scope, key) { mutableStateOf("") }
            VisualScrollablePane(maxHeight = 148.dp) {
                VisualColorPickerRow(
                    label = "前景与文字色",
                    currentColor = style.ink,
                    onSelect = { changeStyle(style.copy(ink = it)) },
                    onClear = { changeStyle(style.copy(ink = -1)) },
                    onOpenCustom = { colorTarget = "ink" },
                )
                VisualColorPickerRow(
                    label = "背景填充色",
                    currentColor = style.fill,
                    onSelect = { changeStyle(style.copy(fill = it)) },
                    onClear = { changeStyle(style.copy(fill = -1)) },
                    onOpenCustom = { colorTarget = "fill" },
                )
            }
            if (colorTarget.isNotEmpty()) {
                val ink = colorTarget == "ink"
                val initial = if (ink) style.ink else style.fill
                HsvColorPickerDialog(
                    title = part.label + if (ink) "前景色" else "背景色",
                    initialColor = if (initial >= 0) initial else if (ink) 0xff222222L else 0xffe8eef8L,
                    onDismiss = { colorTarget = "" },
                    onConfirm = { color ->
                        changeStyle(if (ink) style.copy(ink = color) else style.copy(fill = color))
                        colorTarget = ""
                    },
                )
            }
        }
        FocusAttr.FINE_SCOPE -> {
            val activeScope = editor.activeSubjectScope
            val subjectLabel = subjectLabelOf(activeScope)?.takeIf { editor.page == VisualPage.TRACKER }
            val isLocalScope = editor.local
            VisualScrollablePane(maxHeight = 144.dp) {
                if (subjectLabel != null) {
                    VisualStrip {
                        FilterChip(
                            selected = isLocalScope,
                            onClick = {
                                editor.useSharedDefaults = false
                            },
                            label = { Text("仅${subjectLabel}页") },
                        )
                        FilterChip(
                            selected = !isLocalScope,
                            onClick = {
                                editor.useSharedDefaults = true
                            },
                            label = { Text("通用样式（保留专属设置）") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ changeStyle(null) }) {
                        Text(if (editor.local) "恢复通用样式" else "还原此元素")
                    }
                    if (key != null && t.visualOffsets.isNotBlank()) {
                        TextButton({ history.change(d.resetPosition(key, if (editor.all) "all" else editor.activeOffsetScope)) }) {
                            Text("恢复此元素位置")
                        }
                    }
                }
            }
        }
    }
}
