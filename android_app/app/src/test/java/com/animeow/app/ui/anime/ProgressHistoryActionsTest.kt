package com.animeow.app.ui.anime

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w375dp-h800dp-xhdpi")
class ProgressHistoryActionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun historyActionsShareOneRowAndStackForAccessibilityFonts() {
        val scale = mutableStateOf(1f)
        val hits = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) {
                    Box(Modifier.width(280.dp)) {
                        ProgressHistoryActions({ hits.add("history") }, { hits.add("backfill") })
                    }
                }
            }
        }
        val records = compose.onNodeWithText("观看记录")
        val backfill = compose.onNodeWithText("按日期补录")
        fun SemanticsNodeInteraction.bounds() = fetchSemanticsNode().boundsInRoot
        assertEquals(records.bounds().top, backfill.bounds().top, 1f)
        assertTrue(records.bounds().right < backfill.bounds().left)
        records.performClick()
        backfill.performClick()
        compose.runOnIdle {
            assertEquals(listOf("history", "backfill"), hits)
            scale.value = 2f
        }
        assertTrue(records.bounds().bottom <= backfill.bounds().top)
    }
}
