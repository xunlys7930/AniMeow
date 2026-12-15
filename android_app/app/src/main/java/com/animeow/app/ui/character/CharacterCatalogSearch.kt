package com.animeow.app.ui.character

import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.data.local.CharacterSearchCredit
import com.animeow.app.data.local.CharacterTagEntity
import com.animeow.app.data.local.CharacterTagLinkEntity
import java.text.Normalizer
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Search-only normalization. Names shown to the user and the stored identity never change. */
internal fun characterSearchKey(raw: String): String {
    val normalized = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    return buildString(normalized.length) {
        for (ch in normalized) when {
            ch.isWhitespace() || ch == '・' || ch == '·' -> Unit
            ch in 'ァ'..'ヶ' -> append(ch - 0x60)
            else -> append(ch)
        }
    }.ifEmpty { normalized }
}

internal data class CharacterInfoRow(val label: String, val value: String, val isAlias: Boolean)

private val aliasNames = setOf(
    "别名", "別名", "中文名", "简体中文名", "簡體中文名", "繁体中文名", "繁體中文名",
    "日文名", "英文名", "假名", "仮名", "纯假名", "罗马字", "羅馬字", "罗马音",
    "alias", "aliases", "chinesename", "japanesename", "englishname", "romaji", "kana",
)

// Bangumi encodes aliases as [{"k":"罗马字","v":"..."}]. Do not show raw JSON,
// or index unrelated metadata such as a voice actor's name as a character alias.
internal fun characterInfoRows(raw: String?): List<CharacterInfoRow> {
    if (raw.isNullOrBlank() || raw == "[]") return emptyList()
    val rows = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val result = mutableListOf<CharacterInfoRow>()
    fun add(label: String, value: Any?, alias: Boolean, depth: Int) {
        if (depth > 4 || value == null || value == JSONObject.NULL) return
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) add(label, value.opt(i), alias, depth + 1)
            is JSONObject -> {
                val sub = (value.opt("k") as? String)?.trim().orEmpty()
                add(if (sub.isEmpty() || sub == label) label else "$label · $sub",
                    value.opt("v") ?: value.opt("value"), alias, depth + 1)
            }
            is String, is Number -> {
                val text = value.toString().trim()
                if (text.isNotEmpty()) result += CharacterInfoRow(label, text, alias)
            }
        }
    }
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        val label = (row.opt("key") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
        add(label, row.opt("value"), characterSearchKey(label) in aliasNames, 0)
    }
    return result.distinct()
}

internal data class CharacterCatalogEntry(val item: CharacterListItem, val match: String? = null)

/** Rebuild on library changes, not on every IME composition or keystroke. */
internal class CharacterCatalogIndex(
    val characters: List<CharacterListItem>,
    tags: List<CharacterTagEntity> = emptyList(),
    links: List<CharacterTagLinkEntity> = emptyList(),
    credits: List<CharacterSearchCredit> = emptyList(),
) {
    private data class Key(val text: String, val hint: String?)
    private data class Indexed(val entry: CharacterCatalogEntry, val keys: List<Key>)
    private val entries: List<Indexed>

    init {
        val tagsById = tags.associate { it.id to it.name }
        val labels = links.groupBy { it.characterId }
        val works = credits.groupBy { it.characterId }
        val counts = characters.groupingBy { characterSearchKey(it.character.displayName) }.eachCount()
        entries = characters.map { item ->
            val character = item.character
            val namesake = counts.getValue(characterSearchKey(character.displayName)) > 1
            val context = if (namesake) {
                val credit = works[character.id]?.firstOrNull()
                val original = character.name.takeIf { it.isNotBlank() && it != character.displayName }
                val detail = credit?.voiceActor?.takeIf(String::isNotBlank)?.let { "声优 · $it" }
                    ?: credit?.roleName?.takeIf(String::isNotBlank)?.let { "作品内称谓 · $it" }
                    ?: original?.let { "原名 · $it" }
                listOfNotNull(credit?.let { "《${it.title}》" }, detail).joinToString(" ").ifEmpty { null }
            } else null
            val keys = buildList {
                fun index(value: String?, hint: String?) {
                    if (!value.isNullOrBlank()) add(Key(characterSearchKey(value), hint))
                }
                index(character.displayName, context)
                if (character.name != character.displayName) index(character.name, "原名 · ${character.name}")
                characterInfoRows(character.infoboxJson).filter { it.isAlias }.forEach {
                    index(it.value, "别名 · ${it.value}")
                }
                labels[character.id].orEmpty().forEach { link ->
                    tagsById[link.tagId]?.let { index(it, "标签 · $it") }
                }
                works[character.id].orEmpty().forEach { credit ->
                    val work = "《${credit.title}》"
                    index(credit.title, work)
                    index(credit.originalTitle, work)
                    index(credit.roleName, "作品内称谓 · ${credit.roleName} $work")
                    index(credit.voiceActor, "声优 · ${credit.voiceActor} $work")
                }
            }
            Indexed(CharacterCatalogEntry(item, context), keys)
        }
    }

    fun search(rawQuery: String): List<CharacterCatalogEntry> {
        val query = characterSearchKey(rawQuery)
        if (query.isEmpty()) return entries.map { it.entry }
        return entries.mapNotNull { row ->
            val hit = row.keys.firstOrNull { it.text.contains(query) } ?: return@mapNotNull null
            if (hit.hint == row.entry.match) row.entry else row.entry.copy(match = hit.hint)
        }
    }
}
