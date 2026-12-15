package com.animeow.app.ui.character

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.local.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class CharacterCatalogSearchTest {
    private val info = """[{"key":"别名","value":[{"k":"罗马字","v":"Mori Yuki"},{"k":"纯假名","v":"ユキ"}]},
        {"key":"声优","value":"资料中的旧声优"},{"key":"身高","value":160}]"""
    private val first = CharacterEntity(id = 1, name = "森 ユキ", nameCn = "小雪", infoboxJson = info)
    private val second = CharacterEntity(id = 2, name = "木村 雪", nameCn = "小雪")
    private val entries = listOf(first, second).map { CharacterListItem(it, 1, 0, 0) }

    @Test fun alternateScriptAndNestedAliasesKeepTheirDisplayText() {
        val index = CharacterCatalogIndex(entries)
        assertEquals("别名 · Mori Yuki", index.search(" ＭＯＲＩ　ｙＵＫＩ ").single().match)
        for (query in listOf("ﾕｷ", "ゆき", "森・ユキ")) {
            assertEquals(first, index.search(query).single().item.character)
        }
        assertEquals("原名 · 木村 雪", index.search("木村雪").single().match)
        assertTrue(index.search("旧声优").isEmpty())
        val fields = characterInfoRows(info)
        assertEquals(listOf("Mori Yuki", "ユキ"), fields.filter { it.isAlias }.map { it.value })
        assertEquals("别名 · 罗马字", fields.first().label)
        assertEquals("160", fields.last().value)
        assertTrue(characterInfoRows("invalid").isEmpty())
    }

    @Test fun onlyLinkedActiveCreditsDisambiguateNamesAndUpdatesStayWithinThePair() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = database.libraryDao()
            dao.insertCharacters(listOf(first, second))
            dao.insertAnimes(listOf(
                AnimeEntity(id = 10, title = "甲篇", originalTitle = "First Snow", voiceActors = "未分配名单"),
                AnimeEntity(id = 11, title = "乙篇"),
                AnimeEntity(id = 12, title = "已删除篇", deletedAt = "2026-01-01"),
            ))
            dao.insertAnimeCharacter(AnimeCharacterEntity(10, 1, "店长", voiceActor = "配音甲"))
            dao.insertAnimeCharacter(AnimeCharacterEntity(11, 1, "学生", voiceActor = "配音乙"))
            dao.insertAnimeCharacter(AnimeCharacterEntity(11, 2, "教师", voiceActor = "配音丙"))
            dao.insertAnimeCharacter(AnimeCharacterEntity(12, 2, "路人", voiceActor = "已删除声优"))
            val repository = CharacterRepository(database)
            suspend fun index() = CharacterCatalogIndex(entries, credits = repository.observeCharacterSearchCredits().first())
            val initial = index()
            assertEquals(listOf("《甲篇》 声优 · 配音甲", "《乙篇》 声优 · 配音丙"), initial.search("小雪").map { it.match })
            assertEquals("作品内称谓 · 学生 《乙篇》", initial.search("学生").single().match)
            assertEquals("声优 · 配音丙 《乙篇》", initial.search("配音丙").single().match)
            assertEquals(first, initial.search("firstsnow").single().item.character)
            assertTrue(initial.search("未分配名单").isEmpty())
            assertTrue(initial.search("已删除").isEmpty())
            repository.setVoiceActor(1, 11, "新绑定")
            val updated = index()
            assertTrue(updated.search("配音乙").isEmpty())
            assertEquals(first, updated.search("新绑定").single().item.character)
            val details = repository.characterDetails(1).first()
            assertEquals(mapOf(10L to "配音甲", 11L to "新绑定"), details.works.associate { it.anime.id to it.voiceActor })
            val other = repository.characterDetails(2).first()
            assertEquals(second.id, other.item?.character?.id)
            assertEquals("配音丙", other.works.single().voiceActor)
            assertEquals(1, other.item?.workCount)
            assertTrue(dao.getWorksMissingFromCharacter(2, 1).isEmpty())
            assertTrue(runCatching { repository.setVoiceActor(2, 10, "无关联") }.exceptionOrNull() is IllegalStateException)
            assertEquals("配音甲", dao.getAnimeCharacter(10, 1)?.voiceActor)
            assertEquals(mapOf(1L to 2, 2L to 1), dao.getCharacterItems().associate { it.character.id to it.workCount })
        } finally {
            database.close()
        }
    }
}
