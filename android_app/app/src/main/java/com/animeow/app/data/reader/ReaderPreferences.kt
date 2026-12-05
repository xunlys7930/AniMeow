package com.animeow.app.data.reader

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ReaderTheme(
    val storageKey: String,
    val label: String,
    val backgroundColor: Color,
    val surfaceColor: Color,
    val textColor: Color,
    val secondaryTextColor: Color,
    val accentColor: Color,
    val lightStatusBars: Boolean,
) {
    PAPER_WHITE(
        storageKey = "paper_white",
        label = "纸白",
        backgroundColor = Color(0xFFFDFDFD),
        surfaceColor = Color(0xFFF3F2EF),
        textColor = Color(0xFF1A1A1A),
        secondaryTextColor = Color(0xFF636C76),
        accentColor = Color(0xFF2B6CB0),
        lightStatusBars = true,
    ),
    WARM_PARCHMENT(
        storageKey = "warm_parchment",
        label = "暖羊皮",
        backgroundColor = Color(0xFFF6F1E7),
        surfaceColor = Color(0xFFEEE8DC),
        textColor = Color(0xFF2C251E),
        secondaryTextColor = Color(0xFF6E5E4B),
        accentColor = Color(0xFF8C5319),
        lightStatusBars = true,
    ),
    EYE_CARE_GREEN(
        storageKey = "eye_care_green",
        label = "护眼绿",
        backgroundColor = Color(0xFFE8F3EA),
        surfaceColor = Color(0xFFD8E8DC),
        textColor = Color(0xFF1F2E22),
        secondaryTextColor = Color(0xFF536551),
        accentColor = Color(0xFF2F6F3E),
        lightStatusBars = true,
    ),
    NIGHT_DARK(
        storageKey = "night_dark",
        label = "夜间深灰",
        backgroundColor = Color(0xFF18191C),
        surfaceColor = Color(0xFF222327),
        textColor = Color(0xFFD8D9DE),
        secondaryTextColor = Color(0xFF8B929E),
        accentColor = Color(0xFF7AA2F7),
        lightStatusBars = false,
    ),
    PURE_BLACK(
        storageKey = "pure_black",
        label = "纯黑 OLED",
        backgroundColor = Color(0xFF000000),
        surfaceColor = Color(0xFF121214),
        textColor = Color(0xFFC8CCD4),
        secondaryTextColor = Color(0xFF7B808A),
        accentColor = Color(0xFF89B4FA),
        lightStatusBars = false,
    ),
    ;

    companion object {
        fun fromStorage(value: String?): ReaderTheme =
            entries.firstOrNull { it.storageKey == value } ?: WARM_PARCHMENT
    }
}

enum class ReaderPageMode(
    val storageKey: String,
    val label: String,
    val subtitle: String,
) {
    VERTICAL_SCROLL("vertical_scroll", "上下平滑滚动", "继续上下滑动即可换章"),
    TAP_SCROLL("tap_scroll", "点击翻屏", "点左右侧翻一屏，点中央打开菜单"),
    HORIZONTAL_PAGE("horizontal_page", "左右平移翻页", "按屏幕高度分页，点按左右侧或滑动翻页"),
    ;

    companion object {
        fun fromStorage(value: String?): ReaderPageMode =
            entries.firstOrNull { it.storageKey == value } ?: VERTICAL_SCROLL
    }
}

enum class ReaderTypeface(val label: String) {
    APP("跟随应用"), SERIF("系统衬线"), SANS("系统无衬线"),
    NOTO_SANS("清晰黑体"), NOTO_SERIF("文艺宋体"), WENKAI("轻松手写"), CUSTOM("导入字体"),
}

enum class ReaderIndent(val label: String) {
    NOVEL("轻小说缩进"), ALL("段首两格"), NONE("顶格"),
}

data class ReaderSettings(
    val theme: ReaderTheme = ReaderTheme.WARM_PARCHMENT,
    val pageMode: ReaderPageMode = ReaderPageMode.VERTICAL_SCROLL,
    val fontSizeSp: Int = 18,
    val lineHeightMultiplier: Float = 1.75f,
    val paragraphSpacingDp: Int = 12,
    val horizontalMarginDp: Int = 20,
    val indent: ReaderIndent = ReaderIndent.NOVEL,
    val typeface: ReaderTypeface = ReaderTypeface.APP,
    val volumeKeyPaging: Boolean = false,
    val keepScreenOn: Boolean = false,
    val autoSyncChapterProgress: Boolean = true,
    val autoCompleteOnLastChapter: Boolean = false,
    val customFontId: String? = null,
) {
    fun normalized(): ReaderSettings = copy(
        fontSizeSp = fontSizeSp.coerceIn(14, 30),
        lineHeightMultiplier = lineHeightMultiplier.coerceIn(1.3f, 2.3f),
        paragraphSpacingDp = paragraphSpacingDp.coerceIn(4, 28),
        horizontalMarginDp = horizontalMarginDp.coerceIn(12, 40),
    )
}

class ReaderPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    fun snapshot(): ReaderSettings = load()

    fun update(transform: (ReaderSettings) -> ReaderSettings) {
        val next = transform(load()).normalized()
        save(next)
    }

    fun save(value: ReaderSettings) {
        val clean = value.normalized()
        prefs.edit()
            .putString(KEY_THEME, clean.theme.storageKey)
            .putString(KEY_PAGE_MODE, clean.pageMode.storageKey)
            .putInt(KEY_FONT_SIZE, clean.fontSizeSp)
            .putFloat(KEY_LINE_HEIGHT, clean.lineHeightMultiplier)
            .putInt(KEY_PARAGRAPH_SPACING, clean.paragraphSpacingDp)
            .putInt(KEY_HORIZONTAL_MARGIN, clean.horizontalMarginDp)
            .putBoolean(KEY_FIRST_LINE_INDENT, clean.indent != ReaderIndent.NONE)
            .putString(KEY_INDENT_MODE, clean.indent.name)
            .putString(KEY_TYPEFACE, clean.typeface.name)
            .putString(KEY_CUSTOM_FONT_ID, clean.customFontId)
            .putString(if (clean.theme.lightStatusBars) KEY_DAY_THEME else KEY_NIGHT_THEME, clean.theme.storageKey)
            .putBoolean(KEY_VOLUME_KEY_PAGING, clean.volumeKeyPaging)
            .putBoolean(KEY_KEEP_SCREEN_ON, clean.keepScreenOn)
            .putBoolean(KEY_AUTO_SYNC_PROGRESS, clean.autoSyncChapterProgress)
            .putBoolean(KEY_AUTO_COMPLETE_LAST, clean.autoCompleteOnLastChapter)
            .apply()
        _settings.value = clean
    }

    fun toggleDayNight() {
        val current = _settings.value.theme
        val day = current.lightStatusBars
        val fallback = if (day) ReaderTheme.NIGHT_DARK else ReaderTheme.WARM_PARCHMENT
        val stored = prefs.getString(if (day) KEY_NIGHT_THEME else KEY_DAY_THEME, fallback.storageKey)
        val target = ReaderTheme.fromStorage(stored).takeIf { it.lightStatusBars != day } ?: fallback
        prefs.edit().putString(if (day) KEY_DAY_THEME else KEY_NIGHT_THEME, current.storageKey).apply()
        update { it.copy(theme = target) }
    }

    private fun load(): ReaderSettings = ReaderSettings(
        theme = ReaderTheme.fromStorage(prefs.getString(KEY_THEME, null)),
        pageMode = ReaderPageMode.fromStorage(prefs.getString(KEY_PAGE_MODE, null)),
        fontSizeSp = prefs.getInt(KEY_FONT_SIZE, 18),
        lineHeightMultiplier = prefs.getFloat(KEY_LINE_HEIGHT, 1.75f),
        paragraphSpacingDp = prefs.getInt(KEY_PARAGRAPH_SPACING, 12),
        horizontalMarginDp = prefs.getInt(KEY_HORIZONTAL_MARGIN, 20),
        indent = ReaderIndent.entries.firstOrNull { it.name == prefs.getString(KEY_INDENT_MODE, null) }
            ?: if (prefs.contains(KEY_FIRST_LINE_INDENT)) {
                if (prefs.getBoolean(KEY_FIRST_LINE_INDENT, true)) ReaderIndent.ALL else ReaderIndent.NONE
            } else ReaderIndent.NOVEL,
        typeface = ReaderTypeface.entries.firstOrNull { it.name == prefs.getString(KEY_TYPEFACE, null) }
            ?: ReaderTypeface.APP,
        volumeKeyPaging = prefs.getBoolean(KEY_VOLUME_KEY_PAGING, false),
        keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false),
        autoSyncChapterProgress = prefs.getBoolean(KEY_AUTO_SYNC_PROGRESS, true),
        autoCompleteOnLastChapter = prefs.getBoolean(KEY_AUTO_COMPLETE_LAST, false),
        customFontId = prefs.getString(KEY_CUSTOM_FONT_ID, null),
    ).normalized()

    private companion object {
        const val PREFS_NAME = "book_reader_preferences"
        const val KEY_THEME = "theme"
        const val KEY_PAGE_MODE = "page_mode"
        const val KEY_FONT_SIZE = "font_size_sp"
        const val KEY_LINE_HEIGHT = "line_height_multiplier"
        const val KEY_PARAGRAPH_SPACING = "paragraph_spacing_dp"
        const val KEY_HORIZONTAL_MARGIN = "horizontal_margin_dp"
        const val KEY_FIRST_LINE_INDENT = "first_line_indent"
        const val KEY_INDENT_MODE = "indent_mode"
        const val KEY_TYPEFACE = "typeface"
        const val KEY_CUSTOM_FONT_ID = "custom_font_id"
        const val KEY_DAY_THEME = "day_theme"
        const val KEY_NIGHT_THEME = "night_theme"
        const val KEY_VOLUME_KEY_PAGING = "volume_key_paging"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_AUTO_SYNC_PROGRESS = "auto_sync_chapter_progress"
        const val KEY_AUTO_COMPLETE_LAST = "auto_complete_last_chapter"
    }
}
