package com.animeow.app.ui.importer

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.animeow.app.data.importer.BangumiCollectionPreview
import com.animeow.app.data.importer.VideoImportCoverage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h700dp-xhdpi")
class BangumiImportPreviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun coverageLabelsFollowRealReadModeAndDiscardDoesNotInvokeImport() {
        val authorized = mutableStateOf(false)
        var writes = 0
        var discarded = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.5f)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        val preview = BangumiCollectionPreview("fixture", emptyList(), 1052, true, authorized.value,
                            listOf(VideoImportCoverage("动画", 1000, 1050, true), VideoImportCoverage("真人影视", 2, 2, false)))
                        PreviewSummary(BangumiImportUiState.Ready(preview), {}, {}, {}, {}, { writes++ }, {}, { discarded++ })
                    }
                }
            }
        }
        compose.onNodeWithText("公开收藏 · 不含私密").assertIsDisplayed()
        compose.onNodeWithText("动画 1000 / 1050 项（已达上限） · 真人影视 2 项").assertIsDisplayed()
        compose.runOnIdle { authorized.value = true }
        compose.onNodeWithText("本人收藏 · 含私密").assertIsDisplayed()
        compose.onNodeWithText("公开收藏", substring = true).assertDoesNotExist()
        compose.onNodeWithText("放弃本次预检").performScrollTo().performClick()
        assertEquals(1, discarded)
        assertEquals(0, writes)
    }
}
