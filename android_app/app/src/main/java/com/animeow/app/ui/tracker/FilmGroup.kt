package com.animeow.app.ui.tracker

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.local.sourceReferences

// Public type-6 Bangumi IDs with an exact 特摄 tag in the 2026-12-12 catalog.
// Older imports sometimes retain only the platform (e.g. 日剧) and personal tags.
internal fun loadTokusatsuIds(resources: android.content.res.Resources): Set<String> =
    resources.openRawResource(com.animeow.app.R.raw.tokusatsu_bangumi_ids).bufferedReader().useLines { it.toHashSet() }

private val tokusatsuTitle = Regex(
    "奥特曼|奧特曼|超人力霸王|ウルトラマン|假面骑士|假面騎士|幪面超人|仮面ライダー|" +
        "超级战队|超級戰隊|スーパー戦隊|铠甲勇士|鎧甲勇士|金属英雄|牙狼[〈＜< ]?GARO|" +
        "哥斯拉|哥吉拉|ゴジラ|\\b(?:Ultraman|Kamen Rider|Super Sentai|Power Rangers|Godzilla)\\b",
    RegexOption.IGNORE_CASE,
)

/** A film or series can also be tokusatsu. Episode counts alone do not determine its format. */
enum class FilmGroup(val storageKey: String, val label: String, private vararg val aliases: String) {
    ALL("all", "全部影视"),
    SERIES("series", "电视剧", "电视剧", "日剧", "韩剧", "美剧", "英剧", "欧美剧", "华语剧", "国产剧", "港剧", "台剧", "TV"),
    MOVIE("movie", "电影", "电影", "剧场版", "劇場版", "映画", "日影", "MOVIE"),
    TOKUSATSU("tokusatsu", "特摄", "特摄", "特攝", "特撮", "真人特摄", "特摄剧", "特摄片", "特撮ヒーロー", "tokusatsu");

    private fun matches(value: String?): Boolean {
        val label = value?.trim() ?: return false
        return aliases.any { it.equals(label, ignoreCase = true) } ||
            (this == TOKUSATSU && tokusatsuTitle.matches(label))
    }

    internal fun tagIds(tags: List<TagEntity>): Set<Long> =
        if (this == ALL) emptySet() else tags.filter { matches(it.name) }.mapTo(hashSetOf()) { it.id }

    internal fun select(
        works: List<AnimeEntity>, links: List<AnimeTagEntity>, ids: Set<Long>,
        tokusatsuIds: Set<String> = emptySet(),
    ): List<AnimeEntity> {
        if (this == ALL) return works
        val tagged = links.asSequence().filter { it.tagId in ids }.mapTo(hashSetOf()) { it.animeId }
        return works.filter { work ->
            matches(work.mediaFormat) || work.id in tagged ||
                (this == TOKUSATSU && work.sourceReferences().any { ref ->
                    (ref.source.equals("bangumi", ignoreCase = true) && ref.externalId?.trim() in tokusatsuIds) ||
                        tokusatsuTitle.containsMatchIn(ref.title) || tokusatsuTitle.containsMatchIn(ref.originalTitle.orEmpty())
                })
        }
    }
}
