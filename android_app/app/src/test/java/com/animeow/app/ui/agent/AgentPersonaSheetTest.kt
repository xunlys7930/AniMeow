package com.animeow.app.ui.agent

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.runtime.PersonaMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentPersonaSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun longSelectedNameLeavesFullCardTypeVisibleOnNarrowScreen() {
        val card = AgentPersonaEntity(
            id = "long-name",
            name = "艾莉莎·米哈伊洛芙娜·九条（超长名称测试）",
            summary = "角色简介",
            mode = PersonaMode.ASSISTANT_ROLEPLAY.wireValue,
            systemPrompt = "你是艾莉莎。",
            createdAt = "2026-11-29T00:00:00Z",
            updatedAt = "2026-11-29T00:00:00Z",
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme {
                    AgentPersonaSheet(
                        builtinPersona = AgentPersona.DEFAULT,
                        customPersonas = listOf(card),
                        activeCustomPersonaId = card.id,
                        characters = emptyList(),
                        onSelectPersona = { _, _, _ -> },
                        onGenerateDraft = { _, _, _ -> error("Unexpected draft generation") },
                        onSavePersonaCard = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                        onDeletePersonaCard = {},
                        onDismiss = {},
                    )
                }
            }
        }

        val name = compose.onNodeWithText(card.name, useUnmergedTree = true).assertIsDisplayed()
        val nameBounds = name.fetchSemanticsNode().boundsInRoot
        val typeLabels = compose.onAllNodesWithText(PersonaMode.ASSISTANT_ROLEPLAY.displayLabel, useUnmergedTree = true)
        val badgeIndex = typeLabels.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.top >= nameBounds.bottom }
        assertTrue("Card type should be displayed below the name", badgeIndex >= 0)

        val nameLayout = mutableListOf<TextLayoutResult>()
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(nameLayout) }
        assertTrue(nameLayout.single().isLineEllipsized(0))
        val badgeLayout = mutableListOf<TextLayoutResult>()
        typeLabels[badgeIndex].assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(badgeLayout) }
        val label = badgeLayout.single()
        val lastLine = label.lineCount - 1
        assertEquals(PersonaMode.ASSISTANT_ROLEPLAY.displayLabel.length, label.getLineEnd(lastLine, visibleEnd = true))
        for (line in 0..lastLine) {
            assertTrue(label.getLineLeft(line) >= 0f)
            assertTrue(label.getLineRight(line) <= label.size.width)
            assertTrue(label.getLineBottom(line) <= label.size.height)
        }
    }
}
