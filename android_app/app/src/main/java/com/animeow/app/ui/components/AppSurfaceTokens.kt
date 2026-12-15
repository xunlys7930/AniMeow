package com.animeow.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.theme.AppStyle
import com.animeow.app.ui.theme.LocalAppStyle
import com.animeow.app.ui.theme.LocalHighContrast

/**
 * 四级界面表面语义角色，用于收敛页面画布、主卡片、次级容器与浮层底色。
 */
enum class AppSurfaceRole {
    CANVAS,
    PRIMARY_CARD,
    SECONDARY_CONTAINER,
    ELEVATED_SHEET,
}

@Composable
fun appSurfaceColor(role: AppSurfaceRole): Color = when (role) {
    AppSurfaceRole.CANVAS -> MaterialTheme.colorScheme.background
    AppSurfaceRole.PRIMARY_CARD -> MaterialTheme.colorScheme.surface
    AppSurfaceRole.SECONDARY_CONTAINER -> MaterialTheme.colorScheme.surfaceContainerLow
    AppSurfaceRole.ELEVATED_SHEET -> MaterialTheme.colorScheme.surfaceContainerHigh
}

@Composable
fun appHairlineBorder(role: AppSurfaceRole = AppSurfaceRole.PRIMARY_CARD): BorderStroke {
    val highContrast = LocalHighContrast.current
    val appStyle = LocalAppStyle.current
    val width = when {
        highContrast -> 1.dp
        appStyle == AppStyle.RETRO_PIXEL -> 1.dp
        else -> 0.75.dp
    }
    val color = when {
        highContrast -> MaterialTheme.colorScheme.outline
        appStyle == AppStyle.RETRO_PIXEL -> MaterialTheme.colorScheme.outline
        role == AppSurfaceRole.ELEVATED_SHEET -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    return BorderStroke(width, color)
}

@Composable
internal fun collectionCardColors(selected: Boolean, tracker: com.animeow.app.data.preferences.TrackerSettings) =
    if (selected || tracker.cardSurfaceOpacity == 1f) appCardColors(selected)
    else CardDefaults.elevatedCardColors(
        containerColor = appSurfaceColor(AppSurfaceRole.PRIMARY_CARD).copy(alpha = tracker.cardSurfaceOpacity),
        contentColor = MaterialTheme.colorScheme.onSurface,
    )

@Composable
internal fun collectionCardElevation(selected: Boolean, tracker: com.animeow.app.data.preferences.TrackerSettings) =
    if (selected || tracker.cardSurfaceOpacity == 1f) CardDefaults.elevatedCardElevation()
    else CardDefaults.elevatedCardElevation(defaultElevation = 0.dp)

@Composable
fun appCardColors(
    selected: Boolean = false,
    role: AppSurfaceRole = AppSurfaceRole.PRIMARY_CARD,
): CardColors = CardDefaults.elevatedCardColors(
    containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        appSurfaceColor(role)
    },
    contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    },
)

@Composable
fun AppSurfaceCard(
    modifier: Modifier = Modifier,
    role: AppSurfaceRole = AppSurfaceRole.PRIMARY_CARD,
    shape: Shape = MaterialTheme.shapes.large,
    selected: Boolean = false,
    bordered: Boolean = true,
    shadowElevation: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        appSurfaceColor(role)
    }
    val border = if (bordered) appHairlineBorder(role) else null
    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = border,
        shadowElevation = shadowElevation,
    ) {
        androidx.compose.foundation.layout.Column(content = content)
    }
}
