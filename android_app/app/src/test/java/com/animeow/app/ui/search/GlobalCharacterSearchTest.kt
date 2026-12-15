package com.animeow.app.ui.search

import com.animeow.app.data.local.CharacterEntity
import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.data.local.CharacterSearchCredit
import com.animeow.app.ui.character.CharacterCatalogIndex
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GlobalCharacterSearchTest {
    private fun row(id: Long, name: String, review: String? = null) =
        CharacterListItem(CharacterEntity(id = id, name = name, nameCn = "同名", review = review), 0, 0, 0)

    @Test fun blankRequestsNeverOpenSourceAndTypingReusesOneIndex() = runBlocking {
        var subscriptions = 0
        val source = flow {
            subscriptions++
            emit(CharacterCatalogIndex(emptyList()))
        }
        val values = activeCharacterIndex(flowOf("", "  ", "·", "y", "yu", "yuki", "", "雪"), source).toList()
        assertEquals(2, subscriptions)
        assertEquals(listOf(false, true, false, true), values.map { it != null })
    }

    @Test fun originalRanksComeFirstAndCreditsNeverDuplicateAnExistingPerson() {
        val index = CharacterCatalogIndex(
            listOf(row(5, "モリ"), row(4, "Akira", "Yuki"), row(3, "Mori Yuki"), row(2, "Yukiko"), row(1, "Yuki")),
            credits = listOf(
                CharacterSearchCredit(1, "故事甲", null, "学生", "Yuki"),
                CharacterSearchCredit(5, "故事乙", "First Snow", "店长", "Yuki"),
            ),
        )
        val hits = index.globalMatches("Yuki")
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), hits.map { it.item.character.id })
        assertEquals("声优 · Yuki 《故事乙》", hits.last().match)
        assertEquals("作品内称谓 · 店长 《故事乙》", index.globalMatches("店长").single().match)
        assertEquals("《故事乙》", index.globalMatches("Ｆｉｒｓｔ　Ｓｎｏｗ").single().match)
        assertEquals(5L, index.globalMatches("もり").single().item.character.id)
        assertEquals(4L, index.globalMatches("Akira Yuki").single().item.character.id)
        assertTrue(index.globalMatches(" ").isEmpty())
        assertEquals("原名 · Akira", index.globalMatches("同名").first { it.item.character.id == 4L }.match)
    }
}
