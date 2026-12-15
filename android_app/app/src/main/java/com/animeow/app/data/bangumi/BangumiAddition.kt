package com.animeow.app.data.bangumi

import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.games.gameStatusFromCollection
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import org.json.JSONObject
import java.time.Instant

internal data class BangumiAdditionResult(val preview: BangumiUploadPreview, val report: String, val added: Int)
internal data class BangumiAddition(val remote: BangumiUploadRemote, val local: BangumiUploadLocal, val item: JSONObject)

internal fun BangumiUploadRemote.newLocal(includeProgress: Boolean): BangumiUploadLocal {
    if (kind == BangumiUploadKind.GAME) return BangumiUploadLocal(game = GameEntity(
        title = title, bangumiId = subjectId, status = gameStatusFromCollection(type), rating = rate,
    ))
    val subject = when (kind) {
        BangumiUploadKind.BOOK -> "book"
        BangumiUploadKind.LIVE_ACTION -> SUBJECT_TYPE_LIVE_ACTION
        BangumiUploadKind.ANIME -> "anime"
        BangumiUploadKind.GAME -> error("游戏请使用游戏库")
    }
    return BangumiUploadLocal(anime = AnimeEntity(
        title = title, externalSource = "bangumi", externalId = subjectId.toString(), subjectType = subject,
        status = when (type) { 1 -> "想看"; 2 -> "看完"; 3 -> "在看"; 4 -> "搁置"; else -> "弃坑" },
        rating = rate.takeIf { it > 0 }?.times(10), watchedEpisodes = if (includeProgress) progress else 0,
        createdAt = Instant.now().toString(),
    ))
}
