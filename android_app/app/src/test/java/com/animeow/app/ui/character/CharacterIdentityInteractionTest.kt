package com.animeow.app.ui.character

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.CharacterEntity
import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.data.local.CharacterWithRole
import com.animeow.app.data.local.CharacterWorkItem
import com.animeow.app.data.remote.RemoteCharacter
import com.animeow.app.ui.theme.AppearanceSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class CharacterIdentityInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingQueryHidesPreviousImportTargetBeforeSubmitting() {
        var submitted = ""
        val state = RemoteCharacterSearchState(query = "小雪", results = listOf(RemoteCharacter(id = 47, name = "旧结果")))
        compose.setContent {
            MaterialTheme {
                RemoteCharacterSearchDialog(state, { submitted = it }, { fail("Unexpected import") }, {}, {})
            }
        }
        compose.onNodeWithText("旧结果").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("春日")
        compose.onNodeWithText("旧结果").assertDoesNotExist()
        compose.onNodeWithText("搜索").performClick()
        compose.runOnIdle { assertEquals("春日", submitted) }
    }

    @Test fun namesakeBindingShowsOriginalAndSavesToChosenIdAtLargeFont() {
        var saved: Pair<Long, String>? = null
        val credits = listOf(
            CharacterWithRole(CharacterEntity(id = 1, name = "森 ユキ", nameCn = "小雪"), "店长", 0, "原声优"),
            CharacterWithRole(CharacterEntity(id = 2, name = "木村 雪", nameCn = "小雪"), "学生", 1),
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme {
                    WorkCastDialog("很长的作品名".repeat(15), credits, "旧名单", { id, name -> saved = id to name }, {}, {}, {})
                }
            }
        }
        compose.onNodeWithTag("work-cast-list").performScrollToNode(hasTestTag("bind-actor-2"))
        compose.onNodeWithTag("bind-actor-2").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("原名 · 木村 雪").assertExists()
        compose.onNodeWithTag("voice-actor-name").performScrollTo().performTextReplacement(" 新声优 ")
        compose.onNodeWithText("保存绑定").performClick()
        compose.waitUntil { saved != null }
        compose.runOnIdle { assertEquals(2L to "新声优", saved) }
    }

    @Test fun workPickerDisambiguatesLocalizedTitlesAndRetainsFilteredSelections() {
        val works = listOf(AnimeEntity(id = 1, title = "同名", originalTitle = "Yuki"),
            AnimeEntity(id = 2, title = "同名", originalTitle = "ユキ"))
        var saved = emptySet<Long>()
        compose.setContent {
            MaterialTheme { WorkLinkDialog(false, works, { ids, _ -> saved = ids }, {}) }
        }
        compose.onNodeWithTag("link-work-query").performTextReplacement("ゆき")
        compose.onNodeWithTag("link-work-1").assertDoesNotExist()
        compose.onNodeWithTag("link-work-2").assertTextContains("ユキ", substring = true).performClick()
        compose.onNodeWithTag("link-work-query").performTextReplacement("ＹＵＫＩ")
        compose.onNodeWithTag("link-work-2").assertDoesNotExist()
        compose.onNodeWithTag("link-work-1").assertTextContains("Yuki", substring = true)
        compose.onNodeWithText("关联 1 部").performClick()
        compose.runOnIdle { assertEquals(setOf(2L), saved) }
    }

    @Test fun longNamesRemainReadableAndFullCreditListIsReachable() {
        val original = "Yuki Mori ".repeat(5).trim()
        val person = CharacterEntity(id = 3, name = original, nameCn = "超长的中文角色姓名".repeat(4))
        val works = (1L..20L).map { CharacterWorkItem(AnimeEntity(id = it, title = "作品 $it"), "学生", 0, "配音 $it") }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                MaterialTheme {
                    CharacterDetailPane(
                        selected = CharacterListItem(person, works.size, 0, 0), placeholder = "",
                        tags = emptyList(), works = works, relations = emptyList(), settings = AppearanceSettings(),
                        onEdit = {}, onEditReview = {}, onEditTags = {}, onLinkWork = {}, onUnlinkWork = {},
                        onEditVoiceActor = {}, onAddRelation = {}, onEditRelation = {}, onDeleteRelation = {},
                        onCharacterClick = {}, onDeleteCharacter = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("character-profile").performScrollToNode(hasText("原名 · $original"))
        compose.onNodeWithTag("character-profile").performScrollToNode(hasText("查看全部 20 部作品"))
        compose.onNodeWithText("查看全部 20 部作品").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("character-works").performScrollToNode(hasText("声优：配音 20"))
        compose.onNodeWithText("声优：配音 20").assertIsDisplayed()
    }
}
