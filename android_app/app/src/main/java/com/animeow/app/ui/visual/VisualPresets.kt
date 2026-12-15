package com.animeow.app.ui.visual

import com.animeow.app.ui.theme.withPresetCardGeometry
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.HomeLayout

internal enum class VisualStylePreset(
    val title: String,
    val summary: String,
) {
    POSTER_WALL("紧凑海报墙", "三列大图 · 封面内标题"),
    CLEAN_CARDS("清爽信息卡", "三列规整 · 封面下标题"),
    IMMERSIVE_LARGE("大图沉浸风", "双列大封面 · 留白舒展"),
    MINIMAL_SHELF("极简无角标", "隐藏状态评分 · 纯净浏览"),
}

internal fun applyVisualPreset(draft: VisualDraft, preset: VisualStylePreset): VisualDraft {
    val a = draft.appearance.copy(
        coverAspectRatio = com.animeow.app.ui.theme.CoverAspectRatio.POSTER,
        coverBadgeStyle = com.animeow.app.ui.theme.CoverBadgeStyle.FLOATING,
        ratingBadgeColorStyle = com.animeow.app.ui.theme.RatingBadgeColorStyle.TRANSPARENT_DARK,
        pageDensities = draft.appearance.pageDensities - "tracker",
    )
    val t = draft.selectLayout(com.animeow.app.data.preferences.BentoCollectionLayout.GRID).tracker.withPresetCardGeometry().copy(
        progressPlacement = if (preset == VisualStylePreset.POSTER_WALL)
            com.animeow.app.data.preferences.CardProgressPlacement.COVER_BOTTOM
        else com.animeow.app.data.preferences.CardProgressPlacement.DEFAULT,
    )
    return when (preset) {
        VisualStylePreset.POSTER_WALL -> draft.copy(
            appearance = a.copy(
                homeLayout = HomeLayout.POSTER_WALL,
                gridColumns = 3,
                coverTitlePosition = CoverTitlePosition.OVERLAY,
                showTitle = true,
                showStatus = true,
                showRating = true,
                showProgress = true,
            ),
            tracker = t.copy(
                cardGapDp = 6,
                coverCornerDp = 12f,
                showCoverStatus = true,
                showCoverRating = true,
                showCoverProgress = true,
            ),
        )
        VisualStylePreset.CLEAN_CARDS -> draft.copy(
            appearance = a.copy(
                homeLayout = HomeLayout.BENTO,
                gridColumns = 3,
                coverTitlePosition = CoverTitlePosition.BELOW,
                showTitle = true,
                showStatus = true,
                showRating = true,
                showProgress = true,
            ),
            tracker = t.copy(
                cardGapDp = 10,
                coverCornerDp = 14f,
                showCoverStatus = true,
                showCoverRating = true,
                showCoverProgress = true,
            ),
        )
        VisualStylePreset.IMMERSIVE_LARGE -> draft.copy(
            appearance = a.copy(
                homeLayout = HomeLayout.BENTO,
                gridColumns = 2,
                coverTitlePosition = CoverTitlePosition.BELOW,
                showTitle = true,
                showStatus = true,
                showRating = true,
                showProgress = true,
            ),
            tracker = t.copy(
                cardGapDp = 10,
                coverCornerDp = 14f,
                showCoverStatus = true,
                showCoverRating = true,
                showCoverProgress = true,
            ),
        )
        VisualStylePreset.MINIMAL_SHELF -> draft.copy(
            appearance = a.copy(
                homeLayout = HomeLayout.POSTER_WALL,
                gridColumns = 3,
                coverTitlePosition = CoverTitlePosition.OVERLAY,
                showTitle = true,
                showStatus = false,
                showRating = false,
                showProgress = false,
            ),
            tracker = t.copy(
                cardGapDp = 8,
                coverCornerDp = 14f,
                showCoverStatus = false,
                showCoverRating = false,
                showCoverProgress = false,
            ),
        )
    }.onto(draft)
}

@Composable
internal fun VisualPresetStrip(history: History) {
    VisualSectionCard(
        title = "一键风格预设",
        subtitle = "重设收藏卡片排版、分类样式和偏移，保存前可撤销",
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VisualStylePreset.entries.forEach { preset ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .widthIn(min = 136.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { history.change(applyVisualPreset(history.current, preset)) },
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = preset.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
