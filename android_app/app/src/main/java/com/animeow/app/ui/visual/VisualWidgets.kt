package com.animeow.app.ui.visual

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import kotlin.math.roundToInt

@Composable
internal fun VisualStrip(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun VisualSectionCard(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isScrubbing = LocalVisualScrubbingKey.current != null
    val cardAlpha = LocalVisualCardAlpha.current
    val effectiveCardAlpha = if (isScrubbing) 1f else cardAlpha

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = effectiveCardAlpha),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isScrubbing) 0.65f else 0.45f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!isScrubbing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (trailing != null) trailing()
                }
            }
            content()
        }
    }
}

internal val LocalVisualSliderHistory = androidx.compose.runtime.staticCompositionLocalOf<History?> { null }

@Composable
internal fun VisualSliderRow(
    label: String,
    value: Int,
    valueText: String,
    min: Int,
    max: Int,
    step: Int = 1,
    scrubId: String = label,
    onChange: (Int) -> Unit,
    onReset: (() -> Unit)? = null,
) {
    val history = LocalVisualSliderHistory.current
    val slider = remember(history, scrubId) { Any() }
    DisposableEffect(slider) {
        onDispose { history?.finishSlider(slider) }
    }
    val safeStep = step.coerceAtLeast(1)
    val clamped = value.coerceIn(min, max)
    val interactionSource = remember { MutableInteractionSource() }
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val scrubbing = dragged || pressed
    val onScrubChange = LocalVisualOnScrubChange.current

    LaunchedEffect(scrubbing, scrubId) {
        onScrubChange(scrubId, scrubbing)
    }
    DisposableEffect(scrubId) {
        onDispose { onScrubChange(scrubId, false) }
    }

    val activeScrubKey = LocalVisualScrubbingKey.current
    if (activeScrubKey != null && activeScrubKey != scrubId) return

    Surface(
        color = if (activeScrubKey == scrubId) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (activeScrubKey == scrubId) 6.dp else 0.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = valueText,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                if (onReset != null && activeScrubKey == null) {
                    TextButton(
                        onClick = onReset,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("默认", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { onChange((clamped - safeStep).coerceAtLeast(min)) },
                    enabled = clamped > min,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "减少$label" },
                ) {
                    Text("−", style = MaterialTheme.typography.titleMedium)
                }
                Slider(
                    value = clamped.toFloat(),
                    onValueChange = { raw ->
                        val snapped = if (safeStep > 1) {
                            min + (((raw - min) / safeStep).roundToInt() * safeStep)
                        } else {
                            raw.roundToInt()
                        }
                        val next = snapped.coerceIn(min, max)
                        if (next != clamped || history?.isUpdatingSlider(slider) == true) {
                            if (history == null) onChange(next)
                            else history.updateSlider(slider) { onChange(next) }
                        }
                    },
                    onValueChangeFinished = { history?.finishSlider(slider) },
                    valueRange = min.toFloat()..max.toFloat(),
                    interactionSource = interactionSource,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = label
                            stateDescription = valueText
                        },
                )
                FilledTonalIconButton(
                    onClick = { onChange((clamped + safeStep).coerceAtMost(max)) },
                    enabled = clamped < max,
                    modifier = Modifier.size(48.dp),
                ) {
                    AppIcon(AppIcons.Add, contentDescription = "增加$label", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
internal fun <T> VisualChipGroup(
    label: String? = null,
    values: List<T>,
    current: T,
    textOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    if (LocalVisualScrubbingKey.current != null) return
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        VisualStrip {
            values.forEach { value ->
                FilterChip(
                    selected = value == current,
                    onClick = { onSelect(value) },
                    label = { Text(textOf(value)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
internal fun VisualSwitchRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    if (LocalVisualScrubbingKey.current != null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
internal fun <T> VisualOrderList(
    values: List<T>,
    label: (T) -> String,
    visible: ((T) -> Boolean)? = null,
    onToggleVisible: ((T) -> Unit)? = null,
    onReorder: (List<T>) -> Unit,
) {
    if (LocalVisualScrubbingKey.current != null) return
    val cardAlpha = LocalVisualCardAlpha.current
    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        values.forEachIndexed { index, item ->
            fun move(to: Int) = onReorder(values.toMutableList().apply { add(to, removeAt(index)) })
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = (cardAlpha + 0.16f).coerceAtMost(0.95f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (visible != null && onToggleVisible != null) {
                        Switch(
                            checked = visible(item),
                            onCheckedChange = { onToggleVisible(item) },
                        )
                    }
                    Text(
                        text = label(item),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { move(index - 1) },
                        enabled = index > 0,
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(AppIcons.Up, contentDescription = "上移${label(item)}", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { move(index + 1) },
                        enabled = index < values.lastIndex,
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(AppIcons.Down, contentDescription = "下移${label(item)}", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

private val VISUAL_QUICK_SWATCHES = listOf(
    0xFF1F2430L, // 深炭
    0xFFFFFFFFL, // 纯白
    0xFF4F7CACL, // 柔蓝
    0xFFD96B78L, // 珊瑚粉
    0xFF4F9D7AL, // 薄荷绿
    0xFFD99443L, // 暖琥珀
)

@Composable
internal fun VisualColorPickerRow(
    label: String,
    currentColor: Long,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit,
    onOpenCustom: () -> Unit,
) {
    if (LocalVisualScrubbingKey.current != null) return
    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (currentColor >= 0L) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(currentColor))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
                TextButton(
                    onClick = onClear,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("跟随主题", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    text = "跟随主题",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VISUAL_QUICK_SWATCHES.forEach { swatch ->
                val selected = currentColor == swatch
                Surface(
                    onClick = { onSelect(swatch) },
                    shape = CircleShape,
                    color = Color(swatch),
                    border = BorderStroke(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.size(40.dp),
                ) {
                    Spacer(Modifier.size(40.dp))
                }
            }
            FilledTonalIconButton(
                onClick = onOpenCustom,
                modifier = Modifier.size(48.dp),
            ) {
                AppIcon(AppIcons.ColorPicker, contentDescription = "自定义$label", modifier = Modifier.size(16.dp))
            }
        }
    }
    Spacer(Modifier.height(2.dp))
}
