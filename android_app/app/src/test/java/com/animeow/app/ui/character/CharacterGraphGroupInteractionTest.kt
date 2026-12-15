package com.animeow.app.ui.character

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.CharacterEntity
import com.animeow.app.data.local.CharacterGroupEntity
import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.data.local.CharacterRelationEntity
import com.animeow.app.data.local.CharacterRelationItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class CharacterGraphGroupInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val center = CharacterEntity(id = 1, name = "林夏")
    private fun edge(id: Long) = CharacterRelationItem(
        CharacterRelationEntity(id = id, sourceCharacterId = id, targetCharacterId = center.id,
            sourceRole = "学生", targetRole = "老师"),
        relatedCharacterId = id, relatedBgmId = null, relatedName = "原名$id", relatedNameCn = "角色$id",
        relatedImageUrl = null, relatedImageDisplayMode = null, relatedGender = null, relatedSummary = null, relatedRating = null,
    )

    @Test fun mismatchedOrSelfEdgesNeverReachRoleLookup() {
        val valid = edge(2)
        val wrong = valid.copy(relatedCharacterId = 9)
        assertEquals(listOf(valid), directGraphRelations(1, listOf(wrong, edge(1), valid, valid)))
        assertTrue(directGraphRelations(7, listOf(valid)).isEmpty())
    }

    @Test fun listKeepsTheChosenCharacterAcrossRestorationPageShiftsAndSwitchingBackToSpace() {
        val relations = mutableStateOf((2L..16L).map { edge(it) })
        var opened: Long? = null
        val restore = StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.45f)) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        CharacterRelationGraph(center, relations.value) { opened = it }
                    }
                }
            }
        }
        compose.onNodeWithText("空间").performClick()
        compose.onNodeWithText("下一页").performScrollTo().performClick()
        compose.onNodeWithContentDescription("角色10，学生").performScrollTo().performClick()
        compose.onNodeWithText("列表").performScrollTo().performClick()
        compose.onNodeWithText("原名10").assertIsSelected().assertHeightIsAtLeast(48.dp)
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("列表").assertIsSelected()
        compose.runOnIdle { relations.value = relations.value.drop(1) }
        compose.onNodeWithText("原名10").assertIsSelected()
        compose.onNodeWithText("角色10是林夏的学生").assertExists()
        compose.onNodeWithText("林夏是角色10的老师").assertExists()
        compose.onNodeWithText("空间").performScrollTo().performClick()
        compose.onNodeWithContentDescription("角色10，学生").assertIsSelected()
        compose.runOnIdle { assertNull(opened) }
        compose.onNodeWithText("查看角色资料").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(10L, opened) }
    }

    @Test fun sameNameChoicesAreSearchableByOriginalNameAndOnlySelectedIdsSurviveRotation() {
        val people = (1L..30L).map {
            CharacterListItem(CharacterEntity(id = it, name = "Alpha$it", nameCn = "同名角色"), 2, 3, 0)
        }
        val group = CharacterGroupEntity(id = 8, name = "测试群组")
        var saved: Pair<List<Long>, List<Long>>? = null
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MaterialTheme {
                CharacterGroupEditorDialog(group, people, listOf(AnimeEntity(id = 1, title = "作品", originalTitle = "Summer")),
                    selectedCharacterIds = setOf(1L, 30L), selectedAnimeIds = setOf(1L),
                    onSave = { _, _, _, characters, works -> saved = characters to works }, onDismiss = {})
            }
        }
        val fields = compose.onNodeWithTag("group-editor-fields")
        fields.performScrollToNode(hasText("搜索角色"))
        compose.onNodeWithText("搜索角色").performTextInput(" alpha30 ")
        fields.performScrollToNode(hasText("Alpha30", substring = true))
        compose.onNodeWithText("Alpha30", substring = true).assertIsOn().performClick().assertIsOff()
        fields.performScrollToNode(hasText("作品 1"))
        compose.onNodeWithText("作品 1").performClick()
        fields.performScrollToNode(hasText("搜索作品"))
        compose.onNodeWithText("搜索作品").performTextInput("summer")
        fields.performScrollToNode(hasText("Summer", substring = true))
        compose.onNodeWithText("Summer", substring = true).assertIsOn()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(listOf(1L) to listOf(1L), saved) }
    }
}
