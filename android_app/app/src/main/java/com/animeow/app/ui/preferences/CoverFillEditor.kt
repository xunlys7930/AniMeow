package com.animeow.app.ui.preferences

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.components.ratingFillDefault
import com.animeow.app.ui.components.statusFillDefault
import com.animeow.app.ui.screens.PosterAnimeCard
import com.animeow.app.ui.screens.withCardRatingPreview
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CoverTitlePosition
import kotlin.math.roundToInt

internal enum class CoverFillTarget(val label: String, val control: String, val reset: Float) {
    CARD("卡片", "card-surface-opacity", 1f),
    STATUS("状态", "status-fill-opacity", -1f),
    RATING("评分", "rating-fill-opacity", -1f);

    val title get() = "${label}底色不透明度"

    fun stored(t: TrackerSettings) = when (this) {
        CARD -> t.cardSurfaceOpacity
        STATUS -> t.statusFillOpacity
        RATING -> t.ratingFillOpacity
    }

    fun inherited(settings: AppearanceSettings, tracker: TrackerSettings) = when (this) {
        CARD -> 1f
        STATUS -> statusFillDefault(tracker)
        RATING -> ratingFillDefault(settings)
    }

    fun revealLabel(a: AppearanceSettings, t: TrackerSettings): String? = when (this) {
        CARD -> if (!a.showTitle || a.coverTitlePosition != CoverTitlePosition.BELOW) "在封面下显示标题" else null
        STATUS -> when {
            !a.showStatus || !t.showCoverStatus -> "显示封面状态并开启填充"
            !a.statusChipFilled -> "开启状态填充色"
            else -> null
        }
        RATING -> if (!a.showRating || !t.showCoverRating) "在封面显示评分" else null
    }

    fun reveal(a: AppearanceSettings, t: TrackerSettings): Pair<AppearanceSettings, TrackerSettings> = when (this) {
        CARD -> a.copy(showTitle = true, coverTitlePosition = CoverTitlePosition.BELOW) to t
        STATUS -> a.copy(showStatus = true, statusChipFilled = true) to t.copy(showCoverStatus = true)
        RATING -> a.copy(showRating = true) to t.copy(showCoverRating = true)
    }

    fun update(t: TrackerSettings, value: Float) = when (this) {
        CARD -> t.copy(cardSurfaceOpacity = value)
        STATUS -> t.copy(statusFillOpacity = value)
        RATING -> t.copy(ratingFillOpacity = value)
    }
}

@Composable
internal fun CoverFillEditor(
    settings: AppearanceSettings,
    tracker: TrackerSettings,
    showPreview: Boolean,
    focusedControl: String,
    onHighlightFinished: () -> Unit,
    onReveal: (CoverFillTarget) -> Unit,
    onCommit: (CoverFillTarget, Float) -> Unit,
) {
    val requested = CoverFillTarget.entries.find { it.control == focusedControl }
    var target by rememberSaveable { mutableStateOf(requested ?: CoverFillTarget.CARD) }
    LaunchedEffect(requested) { if (requested != null) target = requested }
    val stored = target.stored(tracker)
    // Negative values inherit the style, even if the current effective value happens to be 100%.
    val inherited = target.inherited(settings, tracker)
    val effective = if (stored < 0f) inherited else stored
    var draft by remember(target, stored, effective) { mutableFloatStateOf(stored) }
    val opacity = if (draft < 0f) inherited else draft
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        SearchableSetting(target.control, target.title, focusedControl, onHighlightFinished) {
            val colors = MaterialTheme.colorScheme
            val shape = RoundedCornerShape(14.dp)
            Row(Modifier.fillMaxWidth().selectableGroup().background(colors.surfaceContainer, shape).padding(3.dp)) {
                CoverFillTarget.entries.forEach { option ->
                    val active = option == target
                    val fill by androidx.compose.animation.animateColorAsState(
                        if (active) colors.primaryContainer else Color.Transparent,
                        animationSpec = com.animeow.app.ui.components.motionAnimationSpec(170),
                        label = "cover_fill_tab",
                    )
                    Box(
                        Modifier.weight(1f).clip(shape)
                            .background(fill)
                            .selectable(active, role = Role.Tab) {
                                target = option
                                if (requested != null) onHighlightFinished()
                            }
                            .heightIn(min = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val value = if (active) opacity else option.stored(tracker).takeIf { it >= 0f }
                            ?: option.inherited(settings, tracker)
                        val ink = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(option.label, style = MaterialTheme.typography.labelLarge,
                                color = ink, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                            Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ink)
                        }
                    }
                }
            }
            if (showPreview) {
                CoverFillSample(settings, target.update(tracker, draft), target)
            }
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${target.title}  ${(opacity * 100).roundToInt()}%", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    TextButton(
                        enabled = draft != target.reset,
                        onClick = {
                            draft = target.reset
                            onCommit(target, draft)
                        },
                        modifier = Modifier.semantics { contentDescription = "还原${target.label}底色" },
                    ) { Text("还原") }
                }
                key(target) {
                    Slider(
                        value = opacity,
                        onValueChange = { draft = (it * 100).roundToInt() / 100f },
                        onValueChangeFinished = {
                            if (draft != stored) onCommit(target, draft)
                        },
                        modifier = Modifier.semantics { contentDescription = target.title },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(0, 50, 100).forEach { percent ->
                        val value = percent / 100f
                        TextButton(
                            onClick = {
                                draft = value
                                onCommit(target, value)
                            },
                            enabled = draft != value,
                            modifier = Modifier.weight(1f).semantics {
                                contentDescription = "${target.label}底色设为$percent%"
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { Text("${percent}%") }
                    }
                }
                val note = when (target) {
                    CoverFillTarget.CARD -> if (!settings.showTitle || settings.coverTitlePosition != CoverTitlePosition.BELOW)
                        "示例临时把标题放在封面下，收藏中的标题位置不变。"
                    else "调到 0% 可去掉封面下方的底色，保留文字。"
                    CoverFillTarget.STATUS -> when {
                        !settings.showStatus || !tracker.showCoverStatus -> "收藏封面已隐藏状态。这里仅作示范。"
                        !settings.statusChipFilled -> "收藏已关闭「状态填充色」。开启后才会显示底色。"
                        draft < 0f -> "当前沿用信息框和状态颜色的不透明度。"
                        else -> "只改变状态底色，文字不受影响。"
                    }
                    CoverFillTarget.RATING -> when {
                        !settings.showRating || !tracker.showCoverRating -> "收藏封面已隐藏评分。这里仅作示范。"
                        draft < 0f -> "当前沿用评分样式的不透明度。"
                        else -> "还原后，底色不透明度将跟随评分样式。"
                    }
                }
                Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                target.revealLabel(settings, tracker)?.let { action ->
                    TextButton(onClick = { onReveal(target) }) { Text(action) }
                }
            }
        }
    }
}

@Composable
private fun CoverFillSample(settings: AppearanceSettings, tracker: TrackerSettings, target: CoverFillTarget) {
    val packageName = LocalContext.current.packageName
    val sample = remember(packageName) {
        AnimeEntity(id = 1, title = "山间来信", status = "在看", rating = 88,
            watchedEpisodes = 8, totalEpisodes = 12,
            coverUrl = "android.resource://$packageName/drawable/preview_cover").withCardRatingPreview()
    }
    // Expose the edited layer in the sample only. Hidden badges and overlay titles stay untouched in storage.
    val (preview, previewTracker) = target.reveal(settings, tracker)
    val surface = MaterialTheme.colorScheme.surface
    val background = remember(surface) {
        val sky = lerp(surface, Color(0xFF599AC5), 0.48f)
        val sea = lerp(surface, Color(0xFF42B4A1), 0.46f)
        Brush.linearGradient(0f to sky, 0.52f to sky, 0.52f to sea, 1f to sea)
    }
    val width = (132f * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)).dp
    Box(
        Modifier.fillMaxWidth().testTag("cover-fill-preview").clip(MaterialTheme.shapes.medium)
            .background(background).padding(10.dp).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(width)) {
            PosterAnimeCard(sample, preview, previewTracker, selected = false, onClick = {}, onLongClick = {}, swipeEnabled = false, onSwipe = { _, _ -> })
            Box(Modifier.matchParentSize().pointerInput(Unit) {})
        }
    }
}
