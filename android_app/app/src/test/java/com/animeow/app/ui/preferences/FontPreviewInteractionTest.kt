package com.animeow.app.ui.preferences

import android.app.Application
import android.app.Instrumentation
import android.graphics.Typeface
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.fonts.AppFontStore
import com.animeow.app.data.fonts.ImportedAppFont
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.data.reader.ReaderTypeface
import com.animeow.app.ui.reader.rememberReaderFont
import com.animeow.app.ui.theme.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h700dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontPreviewInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val source = sequenceOf(File("src/main/res/font"), File("app/src/main/res/font"))
        .map { File(it, "animeow_serif.ttf") }.first { it.isFile }

    private fun await(condition: () -> Boolean) {
        compose.waitUntil(15_000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    }

    @Test fun actualImportedFaceProvidesDistinctWeightsAndScrollableMixedText() {
        val face = requireNotNull(Typeface.Builder(source).build())
        val family = importedFontFamily(face)
        var normal: Typeface? = null
        var bold: Typeface? = null
        var used = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                val resolver = LocalFontFamilyResolver.current
                normal = resolver.resolve(family, FontWeight.Normal).value as Typeface
                bold = resolver.resolve(family, FontWeight.Bold).value as Typeface
                MaterialTheme {
                    FontPreviewDialog(
                        ImportedAppFont("a".repeat(64), "很长的文件名称".repeat(10) + ".ttf", source.length()),
                        ImportedFontState(family), false, { used++ }, {}, {},
                    )
                }
            }
        }
        compose.runOnIdle {
            assertFalse(requireNotNull(normal).isBold)
            assertTrue(requireNotNull(bold).isBold)
        }
        listOf("normal" to FontWeight.Normal, "bold" to FontWeight.Bold).forEach { (tag, weight) ->
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithTag("font-preview-$tag").performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertEquals(weight, layout.layoutInput.style.fontWeight)
            assertEquals(family, layout.layoutInput.style.fontFamily)
            val lines = (0 until layout.lineCount).joinToString { line ->
                "line $line right=${layout.getLineRight(line)} bottom=${layout.getLineBottom(line)} end=${layout.getLineEnd(line)}"
            }
            assertFalse("$tag size=${layout.size} paragraph=${layout.multiParagraph.width} x ${layout.multiParagraph.height} $lines", layout.hasVisualOverflow)
        }
        compose.onNodeWithText("あの夏", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("使用").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, used) }
    }

    @Test fun brokenPreviewCannotActivateAndReaderUsesSystemFallback() {
        var replaced = false
        var reader: FontFamily? = null
        val id = "c".repeat(64)
        compose.setContent {
            reader = rememberReaderFont(ReaderSettings(typeface = ReaderTypeface.CUSTOM, customFontId = id))
            MaterialTheme {
                FontPreviewDialog(
                    ImportedAppFont(id, "损坏字体.ttf", 100), ImportedFontState(), true,
                    { fail("Invalid font selected") }, { replaced = true }, {},
                )
            }
        }
        await { reader != null }
        assertEquals(FontFamily.Default, reader)
        compose.onNodeWithText("使用").assertDoesNotExist()
        compose.onNodeWithText("重新导入").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(replaced) }
    }

    @Test fun importAndCancelPreserveTheCurrentPreferenceUntilExplicitUse() {
        val app = Instrumentation.newApplication(AniMeowApplication::class.java, RuntimeEnvironment.getApplication()) as AniMeowApplication
        val preferences = AppearancePreferences(app)
        val original = runBlocking { preferences.snapshot() }
        val store = ViewModelStore()
        val model = CustomizationViewModel(app, "").also { store.put("customization", it) }
        try {
            runBlocking { preferences.restore(original.copy(appFontChoice = AppFontChoice.SYSTEM)) }
            compose.setContent {
                val state by model.uiState.collectAsState()
                val settings by model.settings.collectAsState()
                MaterialTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        FontCustomizationControls(settings, state, model)
                    }
                }
            }
            compose.runOnIdle { model.importFont(Uri.fromFile(source)) }
            await { !model.uiState.value.busy && model.uiState.value.fontPreview != null }
            val imported = requireNotNull(model.uiState.value.fontPreview)
            compose.onNodeWithText("取消").performClick()
            assertEquals(AppFontChoice.SYSTEM, runBlocking { preferences.snapshot() }.appFontChoice)
            assertFalse(model.uiState.value.hasChanges)
            compose.onNodeWithText("预览").performScrollTo().performClick()
            await { compose.onAllNodesWithText("使用").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("使用").performClick()
            await { model.settings.value.appFontChoice == AppFontChoice.CUSTOM }
            assertEquals(imported.id, runBlocking { preferences.snapshot() }.customFontId)
            runBlocking { AppFontStore(app).remove(imported.id) }
            await { compose.onAllNodesWithText("恢复系统字体").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("使用中", substring = true).assertDoesNotExist()
            compose.onNodeWithText("恢复系统字体").performScrollTo().performClick()
            await { model.settings.value.appFontChoice == AppFontChoice.SYSTEM }
        } finally {
            store.clear()
            runBlocking { preferences.restore(original) }
        }
    }
}
