package com.shiye.reader.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shiye.reader.data.ThemeMode

/**
 * 靛蓝主色 + 冷调白底。
 *
 * 色值直接取自你给的界面截图：primary=#4E5E8B、primaryContainer=#AFC0F4、
 * surface=#FAF8FE、surfaceContainer=#EEEDF6。当时那套界面是 Material You 从模拟器
 * 壁纸采样出来的，这里把它固化成设计色，换壁纸也不会变。
 */
private val Indigo = Color(0xFF4E5E8B)
private val PaperLight = Color(0xFFFAF8FE)
private val PaperDark = Color(0xFF121318)

private val LightColors = lightColorScheme(
    primary = Indigo,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFAFC0F4),
    onPrimaryContainer = Color(0xFF0B1B3F),
    secondary = Color(0xFF5A6187),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDE2F9),
    onSecondaryContainer = Color(0xFF151B34),
    tertiary = Color(0xFF8F4A5F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD9E2),
    onTertiaryContainer = Color(0xFF3A0719),
    background = PaperLight,
    onBackground = Color(0xFF1A1B21),
    surface = PaperLight,
    onSurface = Color(0xFF1A1B21),
    surfaceVariant = Color(0xFFE3E1EC),
    onSurfaceVariant = Color(0xFF45464F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F2FA),
    surfaceContainer = Color(0xFFEEEDF6),
    surfaceContainerHigh = Color(0xFFE9E7F1),
    surfaceContainerHighest = Color(0xFFE3E1EC),
    outline = Color(0xFF767680),
    outlineVariant = Color(0xFFC7C5D0),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB7C5F6),
    onPrimary = Color(0xFF20305C),
    primaryContainer = Color(0xFF35456F),
    onPrimaryContainer = Color(0xFFDCE1FF),
    secondary = Color(0xFFC2C6E1),
    onSecondary = Color(0xFF2B3049),
    secondaryContainer = Color(0xFF414760),
    onSecondaryContainer = Color(0xFFDEE1F9),
    tertiary = Color(0xFFF0B7C8),
    onTertiary = Color(0xFF4A1129),
    tertiaryContainer = Color(0xFF6B2A3F),
    onTertiaryContainer = Color(0xFFFFD9E2),
    background = PaperDark,
    onBackground = Color(0xFFE3E1E9),
    surface = PaperDark,
    onSurface = Color(0xFFE3E1E9),
    surfaceVariant = Color(0xFF45464F),
    onSurfaceVariant = Color(0xFFC6C5D0),
    surfaceContainerLowest = Color(0xFF0D0E13),
    surfaceContainerLow = Color(0xFF1A1B21),
    surfaceContainer = Color(0xFF1E1F25),
    surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33343A),
    outline = Color(0xFF90909A),
    outlineVariant = Color(0xFF45464F),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

/** 标题统一 Medium 字重 + 收紧字距；数字用 tnum 等宽 */
private val ShiyeTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.3).sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.copy(letterSpacing = 0.1.sp),
        bodyMedium = base.bodyMedium.copy(letterSpacing = 0.1.sp),
        labelMedium = base.labelMedium.copy(fontFeatureSettings = "tnum"),
        labelSmall = base.labelSmall.copy(fontFeatureSettings = "tnum")
    )
}

private val ShiyeShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ShiyeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // 固定用靛蓝 + 冷调白，不跟随 Material You 壁纸取色：
    // 一旦跟着壁纸走，同一份 APK 在不同机器上会长成两副样子（壁纸偏暖就变豆沙红）。
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = ShiyeTypography,
        shapes = ShiyeShapes,
        content = content
    )
}

/** 正文阅读样式：行高 1.7em，由设置里的字号控制 */
fun readingStyle(fontSizeSp: Float): TextStyle = TextStyle(
    fontSize = fontSizeSp.sp,
    lineHeight = (fontSizeSp * 1.7f).sp,
    letterSpacing = 0.2.sp,
    fontWeight = FontWeight.Normal
)

/**
 * 正文的 1em 在 dp 下的长度，段间距统一按它派发。
 *
 * 原先各块写死 12dp：默认 17sp 下只相当于 0.4 行（行高 28.9dp），段落之间几乎没有
 * 分隔感；而且写死后切到「大」号字时段间距不会跟着放大，看着更挤。改成 1em 之后，
 * 段间距始终约等于 0.6 行，三档字号下的疏密一致。
 */
@Composable
fun readingGap(style: TextStyle): Dp = with(LocalDensity.current) { style.fontSize.toDp() }
