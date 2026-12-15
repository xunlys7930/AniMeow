package com.animeow.app.ui.visual

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.components.ratingFillDefault
import com.animeow.app.ui.components.statusFillDefault
import com.animeow.app.ui.theme.AppearanceSettings
import kotlin.math.roundToInt

@Composable
internal fun CollectionFillControl(
    attr: FocusAttr,
    appearance: AppearanceSettings,
    tracker: TrackerSettings,
    onChange: (TrackerSettings) -> Unit,
    onStatusFilled: (Boolean) -> Unit = {},
) {
    val (label, raw, fallback) = when (attr) {
        FocusAttr.CARD_FILL_ALPHA -> Triple("卡片底色不透明度", tracker.cardSurfaceOpacity, 1f)
        FocusAttr.STATUS_FILL_ALPHA -> Triple("状态底色不透明度", tracker.statusFillOpacity, statusFillDefault(tracker))
        FocusAttr.RATING_FILL_ALPHA -> Triple("评分底色不透明度", tracker.ratingFillOpacity, ratingFillDefault(appearance))
        else -> return
    }
    val percent = ((if (raw < 0f) fallback else raw) * 100).roundToInt()
    val reset = if (attr == FocusAttr.CARD_FILL_ALPHA) 1f else -1f
    fun set(alpha: Float) = onChange(when (attr) {
        FocusAttr.CARD_FILL_ALPHA -> tracker.copy(cardSurfaceOpacity = alpha)
        FocusAttr.STATUS_FILL_ALPHA -> tracker.copy(statusFillOpacity = alpha)
        else -> tracker.copy(ratingFillOpacity = alpha)
    })
    // AnimatedContent stacks sibling roots, so the switch and slider need one vertical parent.
    Column {
        if (attr == FocusAttr.STATUS_FILL_ALPHA) {
            VisualSwitchRow("状态填充色", checked = appearance.statusChipFilled, onCheckedChange = onStatusFilled)
            if (!appearance.statusChipFilled) return@Column
        }
        VisualSliderRow(
            label = label, value = percent, valueText = "$percent%", min = 0, max = 100, step = 5,
            scrubId = attr.name, onChange = { set(it / 100f) },
            onReset = if (raw == reset) null else ({ set(reset) }),
        )
    }
}
