package com.animeow.app.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.compose.material3.Typography
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.animeow.app.R
import com.animeow.app.data.fonts.AppFontStore
import com.animeow.app.data.fonts.AppFontValidation
import kotlinx.coroutines.flow.collectLatest

enum class AppFontChoice(val storageKey: String, val displayName: String) {
    SYSTEM("system", "跟随系统"), NOTO_SANS("noto_sans", "清晰黑体"), NOTO_SERIF("noto_serif", "文艺宋体"), WENKAI("wenkai", "轻松手写"), CUSTOM("custom", "导入字体");
    companion object {
        fun fromStorage(value: String?): AppFontChoice = entries.firstOrNull { it.storageKey == value } ?: SYSTEM
    }
}

@Composable
internal fun rememberAppFont(settings: AppearanceSettings): FontFamily? =
    if (settings.appFontChoice == AppFontChoice.CUSTOM) rememberImportedFont(settings.customFontId).family
    else bundledFontFamily(settings.appFontChoice)

internal data class ImportedFontState(val family: FontFamily? = null, val loading: Boolean = false)

@Composable
internal fun rememberImportedFont(id: String?): ImportedFontState {
    if (LocalInspectionMode.current) return ImportedFontState()
    val valid = AppFontValidation.validId(id) ?: return ImportedFontState()
    val context = LocalContext.current.applicationContext
    // Never show the previous font while a different ID is being verified. Re-importing
    // the same ID must also retry a previously damaged or missing local file.
    return key(context, valid) {
        val state by produceState(ImportedFontState(loading = true)) {
            val store = AppFontStore(context)
            AppFontStore.changesFor(valid).collectLatest {
                value = value.copy(loading = true)
                value = ImportedFontState(store.loadForDisplay(valid)?.let(::importedFontFamily))
            }
        }
        state
    }
}

// FontFamily(Typeface) always returns the original typeface, even for bold or italic.
// Present the verified face as a single font so Compose can synthesize missing styles.
// The blocking loader only returns an in-memory object; all file I/O happened on IO.
internal fun importedFontFamily(face: Typeface): FontFamily = FontFamily(VerifiedFont(face))

private class VerifiedFont(private val face: Typeface) :
    AndroidFont(FontLoadingStrategy.Blocking, Loader, FontVariation.Settings()) {
    override val weight = when {
        Build.VERSION.SDK_INT >= 28 -> FontWeight(face.weight.coerceIn(1, 1000))
        face.isBold -> FontWeight.Bold
        else -> FontWeight.Normal
    }
    override val style = if (face.isItalic) FontStyle.Italic else FontStyle.Normal

    private object Loader : AndroidFont.TypefaceLoader {
        override fun loadBlocking(context: Context, font: AndroidFont): Typeface = (font as VerifiedFont).face
        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface = loadBlocking(context, font)
    }
}

private val sansFont by lazy { FontFamily(Font(R.font.animeow_sans, loadingStrategy = FontLoadingStrategy.Async)) }
private val serifFont by lazy { FontFamily(Font(R.font.animeow_serif, loadingStrategy = FontLoadingStrategy.Async)) }
private val wenkaiFont by lazy { FontFamily(Font(R.font.animeow_wenkai, loadingStrategy = FontLoadingStrategy.Async)) }

internal fun bundledFontFamily(choice: AppFontChoice): FontFamily? = when (choice) {
    AppFontChoice.NOTO_SANS -> sansFont
    AppFontChoice.NOTO_SERIF -> serifFont
    AppFontChoice.WENKAI -> wenkaiFont
    else -> null
}

internal fun Typography.withAppFont(family: FontFamily?): Typography = if (family == null) this else copy(
    displayLarge = displayLarge.copy(fontFamily = family), displayMedium = displayMedium.copy(fontFamily = family), displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family), headlineMedium = headlineMedium.copy(fontFamily = family), headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family), titleMedium = titleMedium.copy(fontFamily = family), titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family), bodyMedium = bodyMedium.copy(fontFamily = family), bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family), labelMedium = labelMedium.copy(fontFamily = family), labelSmall = labelSmall.copy(fontFamily = family),
)
