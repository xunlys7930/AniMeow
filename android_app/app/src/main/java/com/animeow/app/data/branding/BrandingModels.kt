package com.animeow.app.data.branding

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import com.animeow.app.R

enum class SplashScaleMode(
    val storageKey: String,
    val displayName: String,
    val description: String,
) {
    COVER("cover", "铺满", "裁切边缘并铺满屏幕，适合竖版封面"),
    CONTAIN("contain", "完整显示", "保留整张图片，空白区域使用所选背景"),
    STRETCH("stretch", "拉伸", "忽略原比例并填满屏幕"),
    ;

    companion object {
        fun fromStorage(value: String?): SplashScaleMode =
            entries.firstOrNull { it.storageKey == value } ?: COVER
    }
}

enum class SplashBackgroundMode(
    val storageKey: String,
    val displayName: String,
) {
    THEME("theme", "跟随主题"),
    BLACK("black", "纯黑"),
    WHITE("white", "纯白"),
    ACCENT("accent", "强调色"),
    ;

    companion object {
        fun fromStorage(value: String?): SplashBackgroundMode =
            entries.firstOrNull { it.storageKey == value } ?: THEME
    }
}

enum class LauncherIcon(
    val storageKey: String,
    val displayName: String,
    val aliasName: String,
    @param:DrawableRes val previewResource: Int,
    val enabledByDefault: Boolean = false,
    @param:ColorRes val backgroundResource: Int? = null,
) {
    DEFAULT("default", "默认白底", "icon_default", R.drawable.app_icon, enabledByDefault = true),
    MINT_GREEN("mint_green", "薄荷绿", "icon_mint_green", R.drawable.app_icon_cat,
        backgroundResource = R.color.launcher_mint_green),
    MIST_BLUE("mist_blue", "雾蓝", "icon_mist_blue", R.drawable.app_icon_cat,
        backgroundResource = R.color.launcher_mist_blue),
    LAVENDER("lavender", "浅薰衣草紫", "icon_lavender", R.drawable.app_icon_cat,
        backgroundResource = R.color.launcher_lavender),
    ORIGINAL("original", "旧版图标", "icon_original", R.drawable.app_icon_original),
    ;

    companion object {
        fun fromStorage(value: String?): LauncherIcon =
            entries.firstOrNull { it.storageKey == value } ?: DEFAULT

        fun fromLegacyAlias(value: String?): LauncherIcon =
            entries.firstOrNull { it.aliasName == value } ?: fromStorage(value)
    }
}

data class BrandingSettings(
    val customSplashEnabled: Boolean = false,
    val splashImagePath: String? = null,
    val splashDurationMillis: Int = 1_000,
    val splashScaleMode: SplashScaleMode = SplashScaleMode.COVER,
    val splashBackgroundMode: SplashBackgroundMode = SplashBackgroundMode.THEME,
    val splashFocalX: Float = 0.5f,
    val splashFocalY: Float = 0.5f,
    val tapToSkip: Boolean = true,
    val launcherIcon: LauncherIcon = LauncherIcon.DEFAULT,
    val customIconPath: String? = null,
) {
    fun normalized(): BrandingSettings = copy(
        customSplashEnabled = customSplashEnabled && !splashImagePath.isNullOrBlank(),
        splashImagePath = splashImagePath?.trim()?.takeIf(String::isNotBlank),
        customIconPath = customIconPath?.trim()?.takeIf { it.startsWith("branding/icon_") && !it.contains("..") && !it.contains('\\') },
        splashDurationMillis = splashDurationMillis.coerceIn(500, 5_000),
        splashFocalX = splashFocalX.coerceIn(0f, 1f),
        splashFocalY = splashFocalY.coerceIn(0f, 1f),
    )
}
