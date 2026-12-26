package cn.fzu.rollcall.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 晚点名语义状态色板（成功 / 失败 / 等待 / 跳过），用于浅色与深色主题下的状态胶囊与图标。
 */
@Immutable
data class RollcallStatusColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val failed: Color,
    val failedContainer: Color,
    val onFailedContainer: Color,
    val waiting: Color,
    val waitingContainer: Color,
    val onWaitingContainer: Color,
    val skipped: Color,
    val skippedContainer: Color,
    val onSkippedContainer: Color,
)

private val LightStatusColors = RollcallStatusColors(
    success = SuccessGreenLight,
    successContainer = SuccessContainerLight,
    onSuccessContainer = OnSuccessContainerLight,
    failed = FailedRedLight,
    failedContainer = FailedContainerLight,
    onFailedContainer = OnFailedContainerLight,
    waiting = WaitingAmberLight,
    waitingContainer = WaitingContainerLight,
    onWaitingContainer = OnWaitingContainerLight,
    skipped = SkippedGrayLight,
    skippedContainer = SkippedContainerLight,
    onSkippedContainer = OnSkippedContainerLight,
)

private val DarkStatusColors = RollcallStatusColors(
    success = SuccessGreenDark,
    successContainer = SuccessContainerDark,
    onSuccessContainer = OnSuccessContainerDark,
    failed = FailedRedDark,
    failedContainer = FailedContainerDark,
    onFailedContainer = OnFailedContainerDark,
    waiting = WaitingAmberDark,
    waitingContainer = WaitingContainerDark,
    onWaitingContainer = OnWaitingContainerDark,
    skipped = SkippedGrayDark,
    skippedContainer = SkippedContainerDark,
    onSkippedContainer = OnSkippedContainerDark,
)

/** 全局状态色板 CompositionLocal。 */
val LocalRollcallStatusColors = staticCompositionLocalOf { LightStatusColors }
private val LocalRollcallDarkTheme = staticCompositionLocalOf { false }

/** 浅色模式下的暖瓷渐变页面背景画刷。 */
val PorcelainPageBrush: Brush = Brush.verticalGradient(
    0.0f to PorcelainBgTop,
    0.42f to PorcelainBgMid,
    1.0f to PorcelainBgBottom,
)

private val LightColorScheme = lightColorScheme(
    primary = CampusBluePrimary,
    onPrimary = CampusBlueOnPrimary,
    primaryContainer = CampusBluePrimaryContainer,
    onPrimaryContainer = CampusBlueOnPrimaryContainer,
    secondary = CampusSecondary,
    onSecondary = CampusOnSecondary,
    secondaryContainer = CampusSecondaryContainer,
    onSecondaryContainer = CampusOnSecondaryContainer,
    tertiary = CampusTertiary,
    onTertiary = CampusOnTertiary,
    tertiaryContainer = CampusTertiaryContainer,
    onTertiaryContainer = CampusOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = LightSurfaceContainerLowest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkCampusBluePrimary,
    onPrimary = DarkCampusBlueOnPrimary,
    primaryContainer = DarkCampusBluePrimaryContainer,
    onPrimaryContainer = DarkCampusBlueOnPrimaryContainer,
    secondary = DarkCampusSecondary,
    onSecondary = DarkCampusOnSecondary,
    secondaryContainer = DarkCampusSecondaryContainer,
    onSecondaryContainer = DarkCampusOnSecondaryContainer,
    tertiary = DarkCampusTertiary,
    onTertiary = DarkCampusOnTertiary,
    tertiaryContainer = DarkCampusTertiaryContainer,
    onTertiaryContainer = DarkCampusOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = DarkSurfaceContainerLowest,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
)

private val RollcallShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(22.dp),
)

/**
 * 应用主题快捷访问入口，提供状态色板、深浅模式标记及细描边分割线颜色。
 */
object RollcallTheme {
    val statusColors: RollcallStatusColors
        @Composable
        get() = LocalRollcallStatusColors.current

    val isDark: Boolean
        @Composable
        get() = LocalRollcallDarkTheme.current

    val hairline: Color
        @Composable
        get() = if (LocalRollcallDarkTheme.current) DarkOutlineVariant else InkHairlineLight

    val cardShadowElevation
        @Composable
        get() = if (LocalRollcallDarkTheme.current) 0.dp else 5.dp

    val cardShadowAmbient: Color
        @Composable
        get() = if (LocalRollcallDarkTheme.current) Color.Transparent else Color(0x14171719)

    val cardShadowSpot: Color
        @Composable
        get() = if (LocalRollcallDarkTheme.current) Color.Transparent else Color(0x18171719)
}

/**
 * 晚点名助手根主题容器（浅色与暗色自适应）。
 */
@Composable
fun RollcallTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors

    CompositionLocalProvider(
        LocalRollcallStatusColors provides statusColors,
        LocalRollcallDarkTheme provides darkTheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RollcallTypography,
            shapes = RollcallShapes,
            content = content,
        )
    }
}
