package com.animeow.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.animeRatingCompactLabel
import com.animeow.app.data.remote.bangumiPublicScore
import java.util.Locale

internal fun cardRatingLabel(anime: AnimeEntity, showBangumiRating: Boolean): String {
    if (!showBangumiRating) return animeRatingCompactLabel(anime)
    val score = anime.bangumiPublicScore() ?: return ""
    return String.format(Locale.ROOT, "%.1f", score)
}

internal fun AnimeEntity.withCardRatingPreview() = copy(
    externalSource = "bangumi",
    externalId = "preview",
    sourceRatingJson = """{"source":"bangumi","id":"preview","score":7.6}""",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardRatingSourceSetting(showBangumiRating: Boolean, onChanged: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingLabel("动画与书籍评分来源")
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!showBangumiRating, { onChanged(false) }, label = { Text("我的评分") })
            FilterChip(showBangumiRating, { onChanged(true) }, label = { Text("Bangumi 大众评分") })
        }
        if (showBangumiRating) {
            Text(
                "暂无 Bangumi 评分的作品会隐藏分数。已关联的作品可在详情的「Bangumi 评分、制作人员与评论」中读取评分。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
