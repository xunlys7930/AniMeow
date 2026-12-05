package com.animeow.app.data.agent.tools

import com.animeow.app.data.local.AnimeCharacterEntity
import com.animeow.app.data.local.CharacterEntity
import com.animeow.app.data.local.CharacterGroupCharacterEntity
import com.animeow.app.data.local.CharacterRelationEntity
import com.animeow.app.data.local.CharacterTagEntity
import com.animeow.app.data.local.CharacterTagLinkEntity
import com.animeow.app.data.local.LibraryDao
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.UndoEntry
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

private const val DEFAULT_CHAR_TAG_COLOR = 0xFF6B5B95L

internal object CharacterProposalExecutorHelper {
    suspend fun executeInTx(
        index: Int,
        action: ProposalAction,
        dao: LibraryDao,
    ): UndoEntry? {
        return when (action) {
            is ProposalAction.UpsertCharacter -> executeUpsertCharacter(index, action, dao)
            is ProposalAction.LinkCharacterWork -> executeLinkWork(index, action, dao)
            is ProposalAction.UnlinkCharacterWork -> executeUnlinkWork(index, action, dao)
            is ProposalAction.UpsertCharacterRelation -> executeUpsertRelation(index, action, dao)
            is ProposalAction.DeleteCharacterRelation -> executeDeleteRelation(index, action, dao)
            is ProposalAction.DeleteCharacter -> executeDeleteCharacter(index, action, dao)
            is ProposalAction.SetCharacterTags -> executeSetTags(index, action, dao)
            else -> null
        }
    }

    suspend fun revertInTx(entry: UndoEntry, dao: LibraryDao): Boolean {
        val p = entry.payload
        when (entry.kind) {
            "char_upsert" -> {
                val cid = p.getLong("characterId")
                val wasNew = p.optBoolean("wasNew", false)
                if (wasNew) {
                    dao.clearAnimeCharactersForCharacter(cid)
                    dao.clearCharacterTagLinksForCharacter(cid)
                    dao.clearCharacterRelationsForCharacter(cid)
                    dao.clearCharacterGroupLinksForCharacter(cid)
                    dao.deleteCharacter(cid)
                } else {
                    if (!p.isNull("beforeLink")) {
                        val linkObj = p.getJSONObject("beforeLink")
                        dao.insertAnimeCharacter(animeCharacterFromJson(linkObj))
                    } else if (p.optBoolean("addedNewLink", false)) {
                        dao.deleteAnimeCharacter(p.getLong("linkAnimeId"), cid)
                    }
                    val before = characterFromJson(p.getJSONObject("beforeCharacter"))
                    dao.updateCharacter(before)
                }
            }
            "char_link_work" -> {
                val cid = p.getLong("characterId")
                val aid = p.getLong("animeId")
                if (!p.isNull("beforeLink")) {
                    dao.insertAnimeCharacter(animeCharacterFromJson(p.getJSONObject("beforeLink")))
                } else {
                    dao.deleteAnimeCharacter(aid, cid)
                }
                val createdCid = if (p.isNull("createdCharacterId")) null else p.getLong("createdCharacterId")
                if (createdCid != null) {
                    dao.clearAnimeCharactersForCharacter(createdCid)
                    dao.deleteCharacter(createdCid)
                }
            }
            "char_unlink_work" -> {
                dao.insertAnimeCharacter(animeCharacterFromJson(p.getJSONObject("beforeLink")))
            }
            "char_upsert_relation" -> {
                if (!p.isNull("beforeRelation")) {
                    dao.updateCharacterRelation(relationFromJson(p.getJSONObject("beforeRelation")))
                } else {
                    dao.deleteCharacterRelation(p.getLong("relationId"))
                }
                val createdIds = p.optJSONArray("createdCharacterIds")
                if (createdIds != null) {
                    for (i in 0 until createdIds.length()) {
                        val cid = createdIds.getLong(i)
                        dao.clearAnimeCharactersForCharacter(cid)
                        dao.clearCharacterTagLinksForCharacter(cid)
                        dao.clearCharacterRelationsForCharacter(cid)
                        dao.clearCharacterGroupLinksForCharacter(cid)
                        dao.deleteCharacter(cid)
                    }
                }
            }
            "char_delete_relation" -> {
                dao.insertCharacterRelations(listOf(relationFromJson(p.getJSONObject("relation"))))
            }
            "char_delete" -> {
                val character = characterFromJson(p.getJSONObject("character"))
                dao.insertCharacters(listOf(character))
                val works = p.optJSONArray("works")
                if (works != null && works.length() > 0) {
                    dao.insertAnimeCharacters((0 until works.length()).map { animeCharacterFromJson(works.getJSONObject(it)) })
                }
                val rels = p.optJSONArray("relations")
                if (rels != null && rels.length() > 0) {
                    dao.insertCharacterRelations((0 until rels.length()).map { relationFromJson(rels.getJSONObject(it)) })
                }
                val tags = p.optJSONArray("tags")
                if (tags != null && tags.length() > 0) {
                    dao.insertCharacterTags((0 until tags.length()).map { characterTagFromJson(tags.getJSONObject(it)) })
                }
                val tagLinks = p.optJSONArray("tagLinks")
                if (tagLinks != null && tagLinks.length() > 0) {
                    dao.insertCharacterTagLinks(
                        (0 until tagLinks.length()).map {
                            val obj = tagLinks.getJSONObject(it)
                            CharacterTagLinkEntity(obj.getLong("characterId"), obj.getLong("tagId"))
                        },
                    )
                }
                val groupLinks = p.optJSONArray("groupLinks")
                if (groupLinks != null && groupLinks.length() > 0) {
                    dao.insertCharacterGroupCharacters(
                        (0 until groupLinks.length()).map {
                            val obj = groupLinks.getJSONObject(it)
                            CharacterGroupCharacterEntity(
                                groupId = obj.getLong("groupId"),
                                characterId = obj.getLong("characterId"),
                                roleName = obj.optString("roleName").takeIf { !obj.isNull("roleName") },
                                sortOrder = obj.optInt("sortOrder", 0),
                            )
                        },
                    )
                }
            }
            "char_set_tags" -> {
                val cid = p.getLong("characterId")
                dao.clearTagsForCharacter(cid)
                val beforeIds = p.getJSONArray("beforeTagIds")
                for (i in 0 until beforeIds.length()) {
                    dao.insertCharacterTagLink(CharacterTagLinkEntity(cid, beforeIds.getLong(i)))
                }
                val createdTagIds = p.optJSONArray("createdTagIds")
                if (createdTagIds != null) {
                    for (i in 0 until createdTagIds.length()) {
                        val tid = createdTagIds.getLong(i)
                        if (dao.getCharacterIdsForTag(tid).isEmpty()) {
                            dao.deleteCharacterTag(tid)
                        }
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private suspend fun executeUpsertCharacter(
        index: Int,
        action: ProposalAction.UpsertCharacter,
        dao: LibraryDao,
    ): UndoEntry {
        val now = Instant.now().toString()
        val existing = action.characterId?.let { dao.getCharacter(it) }
            ?: action.bgmId?.takeIf { it > 0 }?.let { dao.getCharacterByBgmId(it) }
            ?: action.anilistId?.takeIf { it > 0 }?.let { dao.getCharacterByAniListId(it) }

        if (action.characterId != null && existing == null) {
            error("角色 #${action.characterId} 已不存在")
        }

        val beforeJson = existing?.let(::characterToJson)
        val cid = if (existing == null) {
            dao.insertCharacter(
                CharacterEntity(
                    bgmId = action.bgmId,
                    anilistId = action.anilistId,
                    name = action.name.trim(),
                    nameCn = action.nameCn?.trim()?.takeIf(String::isNotEmpty),
                    imageUrl = action.imageUrl?.trim()?.takeIf(String::isNotEmpty),
                    summary = action.summary?.trim()?.takeIf(String::isNotEmpty),
                    gender = action.gender?.trim()?.takeIf(String::isNotEmpty),
                    birthYear = action.birthYear,
                    birthMonth = action.birthMonth,
                    birthDay = action.birthDay,
                    bloodType = action.bloodType?.trim()?.takeIf(String::isNotEmpty),
                    rating = action.rating?.coerceIn(1, 10),
                    review = action.review?.trim()?.takeIf(String::isNotEmpty),
                    updatedAt = now,
                ),
            )
        } else {
            dao.updateCharacter(
                existing.copy(
                    bgmId = action.bgmId ?: existing.bgmId,
                    anilistId = action.anilistId ?: existing.anilistId,
                    name = action.name.trim().ifEmpty { existing.name },
                    nameCn = action.nameCn?.trim()?.takeIf(String::isNotEmpty) ?: existing.nameCn,
                    imageUrl = action.imageUrl?.trim()?.takeIf(String::isNotEmpty) ?: existing.imageUrl,
                    summary = action.summary?.trim()?.takeIf(String::isNotEmpty) ?: existing.summary,
                    gender = action.gender?.trim()?.takeIf(String::isNotEmpty) ?: existing.gender,
                    birthYear = action.birthYear ?: existing.birthYear,
                    birthMonth = action.birthMonth ?: existing.birthMonth,
                    birthDay = action.birthDay ?: existing.birthDay,
                    bloodType = action.bloodType?.trim()?.takeIf(String::isNotEmpty) ?: existing.bloodType,
                    rating = action.rating?.coerceIn(1, 10) ?: existing.rating,
                    review = action.review?.trim()?.takeIf(String::isNotEmpty) ?: existing.review,
                    updatedAt = now,
                ),
            )
            existing.id
        }

        var beforeLinkJson: JSONObject? = null
        var addedNewLink = false
        if (action.linkAnimeId != null) {
            val anime = dao.getAnime(action.linkAnimeId) ?: error("关联作品 #${action.linkAnimeId} 已不存在")
            require(anime.deletedAt == null) { "「${anime.title}」在回收站中，无法关联角色" }
            if (action.linkExpectedWorkTitle != null) {
                require(anime.title == action.linkExpectedWorkTitle) {
                    "「${action.linkExpectedWorkTitle}」已改名为「${anime.title}」，请重新核对"
                }
            }
            val prevLink = dao.getAnimeCharacter(anime.id, cid)
            beforeLinkJson = prevLink?.let(::animeCharacterToJson)
            addedNewLink = prevLink == null
            dao.insertAnimeCharacter(
                AnimeCharacterEntity(
                    animeId = anime.id,
                    characterId = cid,
                    roleName = action.linkRoleName?.trim()?.takeIf(String::isNotEmpty) ?: prevLink?.roleName,
                    sortOrder = prevLink?.sortOrder ?: 0,
                    voiceActor = action.linkVoiceActor?.trim()?.takeIf(String::isNotEmpty) ?: prevLink?.voiceActor,
                ),
            )
        }

        return UndoEntry(
            index = index,
            kind = "char_upsert",
            payload = JSONObject()
                .put("characterId", cid)
                .put("wasNew", existing == null)
                .put("beforeCharacter", beforeJson ?: JSONObject.NULL)
                .put("linkAnimeId", action.linkAnimeId ?: JSONObject.NULL)
                .put("beforeLink", beforeLinkJson ?: JSONObject.NULL)
                .put("addedNewLink", addedNewLink),
        )
    }

    private suspend fun executeLinkWork(
        index: Int,
        action: ProposalAction.LinkCharacterWork,
        dao: LibraryDao,
    ): UndoEntry {
        val anime = dao.getAnime(action.animeId) ?: error("作品 #${action.animeId} 已不存在")
        require(anime.deletedAt == null) { "「${anime.title}」在回收站中" }
        require(anime.title == action.expectedWorkTitle) { "「${action.expectedWorkTitle}」已改名为「${anime.title}」" }

        val (cid, createdCid) = resolveOrCreateCharacter(action.characterId, action.characterName, dao)
        val prevLink = dao.getAnimeCharacter(anime.id, cid)
        dao.insertAnimeCharacter(
            AnimeCharacterEntity(
                animeId = anime.id,
                characterId = cid,
                roleName = action.roleName?.trim()?.takeIf(String::isNotEmpty) ?: prevLink?.roleName,
                sortOrder = prevLink?.sortOrder ?: 0,
                voiceActor = action.voiceActor?.trim()?.takeIf(String::isNotEmpty) ?: prevLink?.voiceActor,
            ),
        )
        return UndoEntry(
            index = index,
            kind = "char_link_work",
            payload = JSONObject()
                .put("characterId", cid)
                .put("animeId", anime.id)
                .put("beforeLink", prevLink?.let(::animeCharacterToJson) ?: JSONObject.NULL)
                .put("createdCharacterId", createdCid ?: JSONObject.NULL),
        )
    }

    private suspend fun executeUnlinkWork(
        index: Int,
        action: ProposalAction.UnlinkCharacterWork,
        dao: LibraryDao,
    ): UndoEntry {
        val prevLink = dao.getAnimeCharacter(action.animeId, action.characterId)
            ?: error("角色「${action.characterName}」当前未关联《${action.expectedWorkTitle}》")
        dao.deleteAnimeCharacter(action.animeId, action.characterId)
        return UndoEntry(
            index = index,
            kind = "char_unlink_work",
            payload = JSONObject().put("beforeLink", animeCharacterToJson(prevLink)),
        )
    }

    private suspend fun executeUpsertRelation(
        index: Int,
        action: ProposalAction.UpsertCharacterRelation,
        dao: LibraryDao,
    ): UndoEntry {
        val createdIds = mutableListOf<Long>()
        val (srcId, createdSrc) = resolveOrCreateCharacter(action.sourceCharacterId, action.sourceName, dao)
        if (createdSrc != null) createdIds += createdSrc
        val (dstId, createdDst) = resolveOrCreateCharacter(action.targetCharacterId, action.targetName, dao)
        if (createdDst != null) createdIds += createdDst
        require(srcId != dstId) { "不能将角色关联到自身" }

        val firstId = minOf(srcId, dstId)
        val secondId = maxOf(srcId, dstId)
        val firstRole = (if (srcId == firstId) action.sourceRole else action.targetRole)?.trim()
        val secondRole = (if (srcId == firstId) action.targetRole else action.sourceRole)?.trim()
        val now = Instant.now().toString()
        val normalizedType = action.relationType.trim().ifBlank { "关联" }

        val existing = dao.getCharacterRelation(firstId, secondId)
        val relId = if (existing == null) {
            dao.insertCharacterRelation(
                CharacterRelationEntity(
                    sourceCharacterId = firstId,
                    targetCharacterId = secondId,
                    relationType = normalizedType,
                    sourceRole = firstRole,
                    targetRole = secondRole,
                    note = action.note?.trim()?.takeIf(String::isNotEmpty),
                    strength = action.strength.coerceIn(1, 5),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            dao.updateCharacterRelation(
                existing.copy(
                    relationType = normalizedType,
                    sourceRole = firstRole ?: existing.sourceRole,
                    targetRole = secondRole ?: existing.targetRole,
                    note = action.note?.trim()?.takeIf(String::isNotEmpty) ?: existing.note,
                    strength = action.strength.coerceIn(1, 5),
                    updatedAt = now,
                ),
            )
            existing.id
        }

        return UndoEntry(
            index = index,
            kind = "char_upsert_relation",
            payload = JSONObject()
                .put("relationId", relId)
                .put("beforeRelation", existing?.let(::relationToJson) ?: JSONObject.NULL)
                .put("createdCharacterIds", JSONArray(createdIds)),
        )
    }

    private suspend fun executeDeleteRelation(
        index: Int,
        action: ProposalAction.DeleteCharacterRelation,
        dao: LibraryDao,
    ): UndoEntry {
        val rel = dao.getCharacterRelationById(action.relationId)
            ?: error("人物关系 #${action.relationId} 已不存在")
        dao.deleteCharacterRelation(rel.id)
        return UndoEntry(
            index = index,
            kind = "char_delete_relation",
            payload = JSONObject().put("relation", relationToJson(rel)),
        )
    }

    private suspend fun executeDeleteCharacter(
        index: Int,
        action: ProposalAction.DeleteCharacter,
        dao: LibraryDao,
    ): UndoEntry {
        val character = dao.getCharacter(action.characterId)
            ?: error("角色 #${action.characterId} 已不存在")
        val works = dao.getCharacterWorkLinks(listOf(character.id))
        val rels = dao.getRelationsForCharacters(listOf(character.id))
        val tagIds = dao.getCharacterTagIdsForCharacter(character.id)
        val tags = if (tagIds.isNotEmpty()) dao.getCharacterTagsByIds(tagIds) else emptyList()
        val tagLinks = tagIds.map { CharacterTagLinkEntity(character.id, it) }
        val groupLinks = dao.getCharacterGroupLinksForCharacter(character.id)

        dao.clearAnimeCharactersForCharacter(character.id)
        dao.clearCharacterTagLinksForCharacter(character.id)
        dao.clearCharacterRelationsForCharacter(character.id)
        dao.clearCharacterGroupLinksForCharacter(character.id)
        dao.deleteCharacter(character.id)

        return UndoEntry(
            index = index,
            kind = "char_delete",
            payload = JSONObject()
                .put("character", characterToJson(character))
                .put("works", JSONArray(works.map(::animeCharacterToJson)))
                .put("relations", JSONArray(rels.map(::relationToJson)))
                .put("tags", JSONArray(tags.map(::characterTagToJson)))
                .put(
                    "tagLinks",
                    JSONArray(tagLinks.map { JSONObject().put("characterId", it.characterId).put("tagId", it.tagId) }),
                )
                .put(
                    "groupLinks",
                    JSONArray(
                        groupLinks.map {
                            JSONObject()
                                .put("groupId", it.groupId)
                                .put("characterId", it.characterId)
                                .put("roleName", it.roleName ?: JSONObject.NULL)
                                .put("sortOrder", it.sortOrder)
                        },
                    ),
                ),
        )
    }

    private suspend fun executeSetTags(
        index: Int,
        action: ProposalAction.SetCharacterTags,
        dao: LibraryDao,
    ): UndoEntry {
        val character = dao.getCharacter(action.characterId)
            ?: error("角色 #${action.characterId} 已不存在")
        val beforeTagIds = dao.getCharacterTagIdsForCharacter(character.id)
        val createdTagIds = mutableListOf<Long>()
        val nextIds = action.tags.map(String::trim).filter(String::isNotEmpty).distinct().map { tagName ->
            val existing = dao.getCharacterTagByName(tagName)
            existing?.id ?: dao.insertCharacterTag(
                CharacterTagEntity(
                    name = tagName,
                    color = DEFAULT_CHAR_TAG_COLOR,
                    createdAt = Instant.now().toString(),
                ),
            ).also { createdTagIds += it }
        }
        dao.clearTagsForCharacter(character.id)
        nextIds.forEach { tid ->
            dao.insertCharacterTagLink(CharacterTagLinkEntity(character.id, tid))
        }
        return UndoEntry(
            index = index,
            kind = "char_set_tags",
            payload = JSONObject()
                .put("characterId", character.id)
                .put("beforeTagIds", JSONArray(beforeTagIds))
                .put("createdTagIds", JSONArray(createdTagIds)),
        )
    }

    private suspend fun resolveOrCreateCharacter(
        characterId: Long?,
        characterName: String?,
        dao: LibraryDao,
    ): Pair<Long, Long?> {
        if (characterId != null) {
            val c = dao.getCharacter(characterId) ?: error("角色 #$characterId 已不存在")
            return c.id to null
        }
        val clean = characterName?.trim()?.takeIf(String::isNotEmpty)
            ?: error("缺少角色 ID 或名称")
        val existing = dao.getCharacterItems().firstOrNull {
            it.character.name.equals(clean, ignoreCase = true) ||
                it.character.nameCn?.equals(clean, ignoreCase = true) == true
        }
        if (existing != null) return existing.character.id to null
        val newId = dao.insertCharacter(
            CharacterEntity(
                name = clean,
                nameCn = clean,
                updatedAt = Instant.now().toString(),
            ),
        )
        return newId to newId
    }

    private fun characterToJson(c: CharacterEntity): JSONObject = JSONObject()
        .put("id", c.id)
        .put("bgmId", c.bgmId ?: JSONObject.NULL)
        .put("anilistId", c.anilistId ?: JSONObject.NULL)
        .put("name", c.name)
        .put("nameCn", c.nameCn ?: JSONObject.NULL)
        .put("imageUrl", c.imageUrl ?: JSONObject.NULL)
        .put("imageDisplayMode", c.imageDisplayMode ?: JSONObject.NULL)
        .put("summary", c.summary ?: JSONObject.NULL)
        .put("gender", c.gender ?: JSONObject.NULL)
        .put("birthYear", c.birthYear ?: JSONObject.NULL)
        .put("birthMonth", c.birthMonth ?: JSONObject.NULL)
        .put("birthDay", c.birthDay ?: JSONObject.NULL)
        .put("bloodType", c.bloodType ?: JSONObject.NULL)
        .put("infoboxJson", c.infoboxJson ?: JSONObject.NULL)
        .put("rating", c.rating ?: JSONObject.NULL)
        .put("review", c.review ?: JSONObject.NULL)
        .put("updatedAt", c.updatedAt ?: JSONObject.NULL)

    private fun characterFromJson(o: JSONObject): CharacterEntity = CharacterEntity(
        id = o.getLong("id"),
        bgmId = if (o.isNull("bgmId")) null else o.getLong("bgmId"),
        anilistId = if (o.isNull("anilistId")) null else o.getLong("anilistId"),
        name = o.getString("name"),
        nameCn = o.optString("nameCn").takeIf { !o.isNull("nameCn") },
        imageUrl = o.optString("imageUrl").takeIf { !o.isNull("imageUrl") },
        imageDisplayMode = o.optString("imageDisplayMode").takeIf { !o.isNull("imageDisplayMode") },
        summary = o.optString("summary").takeIf { !o.isNull("summary") },
        gender = o.optString("gender").takeIf { !o.isNull("gender") },
        birthYear = if (o.isNull("birthYear")) null else o.getInt("birthYear"),
        birthMonth = if (o.isNull("birthMonth")) null else o.getInt("birthMonth"),
        birthDay = if (o.isNull("birthDay")) null else o.getInt("birthDay"),
        bloodType = o.optString("bloodType").takeIf { !o.isNull("bloodType") },
        infoboxJson = o.optString("infoboxJson").takeIf { !o.isNull("infoboxJson") },
        rating = if (o.isNull("rating")) null else o.getInt("rating"),
        review = o.optString("review").takeIf { !o.isNull("review") },
        updatedAt = o.optString("updatedAt").takeIf { !o.isNull("updatedAt") },
    )

    private fun animeCharacterToJson(ac: AnimeCharacterEntity): JSONObject = JSONObject()
        .put("animeId", ac.animeId)
        .put("characterId", ac.characterId)
        .put("roleName", ac.roleName ?: JSONObject.NULL)
        .put("sortOrder", ac.sortOrder)
        .put("voiceActor", ac.voiceActor ?: JSONObject.NULL)

    private fun animeCharacterFromJson(o: JSONObject): AnimeCharacterEntity = AnimeCharacterEntity(
        animeId = o.getLong("animeId"),
        characterId = o.getLong("characterId"),
        roleName = o.optString("roleName").takeIf { !o.isNull("roleName") },
        sortOrder = o.optInt("sortOrder", 0),
        voiceActor = o.optString("voiceActor").takeIf { !o.isNull("voiceActor") },
    )

    private fun relationToJson(r: CharacterRelationEntity): JSONObject = JSONObject()
        .put("id", r.id)
        .put("sourceCharacterId", r.sourceCharacterId)
        .put("targetCharacterId", r.targetCharacterId)
        .put("relationType", r.relationType)
        .put("sourceRole", r.sourceRole ?: JSONObject.NULL)
        .put("targetRole", r.targetRole ?: JSONObject.NULL)
        .put("note", r.note ?: JSONObject.NULL)
        .put("strength", r.strength)
        .put("createdAt", r.createdAt ?: JSONObject.NULL)
        .put("updatedAt", r.updatedAt ?: JSONObject.NULL)

    private fun relationFromJson(o: JSONObject): CharacterRelationEntity = CharacterRelationEntity(
        id = o.getLong("id"),
        sourceCharacterId = o.getLong("sourceCharacterId"),
        targetCharacterId = o.getLong("targetCharacterId"),
        relationType = o.getString("relationType"),
        sourceRole = o.optString("sourceRole").takeIf { !o.isNull("sourceRole") },
        targetRole = o.optString("targetRole").takeIf { !o.isNull("targetRole") },
        note = o.optString("note").takeIf { !o.isNull("note") },
        strength = o.optInt("strength", 3),
        createdAt = o.optString("createdAt").takeIf { !o.isNull("createdAt") },
        updatedAt = o.optString("updatedAt").takeIf { !o.isNull("updatedAt") },
    )

    private fun characterTagToJson(t: CharacterTagEntity): JSONObject = JSONObject()
        .put("id", t.id)
        .put("name", t.name)
        .put("color", t.color ?: JSONObject.NULL)
        .put("createdAt", t.createdAt ?: JSONObject.NULL)

    private fun characterTagFromJson(o: JSONObject): CharacterTagEntity = CharacterTagEntity(
        id = o.getLong("id"),
        name = o.getString("name"),
        color = if (o.isNull("color")) null else o.getLong("color"),
        createdAt = o.optString("createdAt").takeIf { !o.isNull("createdAt") },
    )
}
