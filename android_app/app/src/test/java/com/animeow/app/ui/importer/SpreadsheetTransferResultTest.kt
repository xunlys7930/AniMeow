package com.animeow.app.ui.importer

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.animeow.app.data.importer.SpreadsheetFailure
import com.animeow.app.data.importer.SpreadsheetImportSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w320dp-h640dp")
class SpreadsheetTransferResultTest {
    @get:Rule val compose = createComposeRule()

    @Test fun allPagesReachableAndSourceCellsStayOutOfTheReport() {
        val failures = (1..51).map { SpreadsheetFailure(it * 2, "标题为空", listOf("不展示的原始内容")) }
        val result = SpreadsheetImportSummary(1, 2, 3, 4, 51, 0, failures)
        var saves = 0
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ImportResultCard(SpreadsheetTransferUiState.ImportSuccess(result), { saves++ }, {})
                }
            }
        }
        repeat(5) { compose.onNodeWithText("下一页").performScrollTo().performClick() }
        compose.onNodeWithText("第 102 行", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("不展示的原始内容", substring = true).assertDoesNotExist()
        compose.onNodeWithText("上一页").performScrollTo().performClick()
        compose.onNodeWithText("5 / 6").assertIsDisplayed()
        compose.onNodeWithText("仅保存异常行 .xlsx").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, saves) }
    }
}
