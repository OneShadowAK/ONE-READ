package com.oneread.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneread.database.FontFamilyChoice
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.ThemeMode

private val OneReadDarkColors = darkColorScheme(
    primary = Color(0xFFE6B570),
    onPrimary = Color(0xFF281B08),
    primaryContainer = Color(0xFF3E2D14),
    onPrimaryContainer = Color(0xFFFBE2BD),
    secondary = Color(0xFF8AB4B2),
    onSecondary = Color(0xFF0E2524),
    secondaryContainer = Color(0xFF1F3837),
    onSecondaryContainer = Color(0xFFCDE9E7),
    background = Color(0xFF101216),
    onBackground = Color(0xFFEDEAE4),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFEDEAE4),
    surfaceVariant = Color(0xFF21252D),
    onSurfaceVariant = Color(0xFFA7ACB8),
    outline = Color(0xFF2E3440),
    outlineVariant = Color(0xFF242933),
    error = Color(0xFFE57373),
    onError = Color(0xFF2C0909)
)

private val OneReadBlackOledColors = darkColorScheme(
    primary = Color(0xFFE6B570),
    onPrimary = Color(0xFF241705),
    primaryContainer = Color(0xFF2D2110),
    onPrimaryContainer = Color(0xFFFCE4C0),
    secondary = Color(0xFF88B6B4),
    onSecondary = Color(0xFF0B1F1E),
    secondaryContainer = Color(0xFF152726),
    onSecondaryContainer = Color(0xFFCDE9E7),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF0ECE4),
    surface = Color(0xFF08090C),
    onSurface = Color(0xFFF0ECE4),
    surfaceVariant = Color(0xFF14161B),
    onSurfaceVariant = Color(0xFFA3A8B4),
    outline = Color(0xFF242830),
    outlineVariant = Color(0xFF191C22),
    error = Color(0xFFE57373),
    onError = Color(0xFF2C0909)
)

private val OneReadSlateColors = darkColorScheme(
    primary = Color(0xFF93B8E8),
    onPrimary = Color(0xFF0D2038),
    primaryContainer = Color(0xFF213752),
    onPrimaryContainer = Color(0xFFD6E6FA),
    secondary = Color(0xFFA5C7B8),
    onSecondary = Color(0xFF12271E),
    secondaryContainer = Color(0xFF233930),
    onSecondaryContainer = Color(0xFFD9EDE4),
    background = Color(0xFF1C232D),
    onBackground = Color(0xFFE8EDF4),
    surface = Color(0xFF232B37),
    onSurface = Color(0xFFE8EDF4),
    surfaceVariant = Color(0xFF2D3745),
    onSurfaceVariant = Color(0xFFAEB9C7),
    outline = Color(0xFF3C495B),
    outlineVariant = Color(0xFF313B4A),
    error = Color(0xFFEB7C7C),
    onError = Color(0xFF2C0909)
)

private val OneReadLightColors = lightColorScheme(
    primary = Color(0xFF8B5A2B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF3E2CC),
    onPrimaryContainer = Color(0xFF331D06),
    secondary = Color(0xFF2E6B69),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5ECEA),
    onSecondaryContainer = Color(0xFF0B2928),
    background = Color(0xFFF8F6F1),
    onBackground = Color(0xFF1D1B18),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1D1B18),
    surfaceVariant = Color(0xFFEEEAE1),
    onSurfaceVariant = Color(0xFF5D584F),
    outline = Color(0xFFDCD6C9),
    outlineVariant = Color(0xFFE8E3D8),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadSepiaColors = lightColorScheme(
    primary = Color(0xFF7D4E24),
    onPrimary = Color(0xFFFFFBF4),
    primaryContainer = Color(0xFFEAD9BF),
    onPrimaryContainer = Color(0xFF341E09),
    secondary = Color(0xFF47695E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E5DF),
    onSecondaryContainer = Color(0xFF162A24),
    background = Color(0xFFF3EAD8),
    onBackground = Color(0xFF34271B),
    surface = Color(0xFFF9F2E4),
    onSurface = Color(0xFF34271B),
    surfaceVariant = Color(0xFFE9DEC7),
    onSurfaceVariant = Color(0xFF665340),
    outline = Color(0xFFD5C5AA),
    outlineVariant = Color(0xFFE2D4BC),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadMistColors = lightColorScheme(
    primary = Color(0xFF49627B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE6F0),
    onPrimaryContainer = Color(0xFF162635),
    secondary = Color(0xFF586E68),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE6E2),
    onSecondaryContainer = Color(0xFF182824),
    background = Color(0xFFEDF1F4),
    onBackground = Color(0xFF1D242B),
    surface = Color(0xFFF7F9FB),
    onSurface = Color(0xFF1D242B),
    surfaceVariant = Color(0xFFE1E8EE),
    onSurfaceVariant = Color(0xFF55606B),
    outline = Color(0xFFC9D4DF),
    outlineVariant = Color(0xFFDCE3EB),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadSageColors = lightColorScheme(
    primary = Color(0xFF386649),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4E8DA),
    onPrimaryContainer = Color(0xFF102A1B),
    secondary = Color(0xFF5D6B4A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE1E8D5),
    onSecondaryContainer = Color(0xFF1E2614),
    background = Color(0xFFE9F0EA),
    onBackground = Color(0xFF1C271E),
    surface = Color(0xFFF3F8F4),
    onSurface = Color(0xFF1C271E),
    surfaceVariant = Color(0xFFDDE7DE),
    onSurfaceVariant = Color(0xFF4F5E52),
    outline = Color(0xFFC4D4C6),
    outlineVariant = Color(0xFFD6E2D8),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadAzureColors = lightColorScheme(
    primary = Color(0xFF285F8A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1E5F5),
    onPrimaryContainer = Color(0xFF0A2438),
    secondary = Color(0xFF356A75),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD4EAEF),
    onSecondaryContainer = Color(0xFF0E2930),
    background = Color(0xFFEAF2F8),
    onBackground = Color(0xFF162430),
    surface = Color(0xFFF4F9FC),
    onSurface = Color(0xFF162430),
    surfaceVariant = Color(0xFFDCE8F2),
    onSurfaceVariant = Color(0xFF4B5E6F),
    outline = Color(0xFFC1D4E5),
    outlineVariant = Color(0xFFD5E2EE),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadBlushColors = lightColorScheme(
    primary = Color(0xFF8C4658),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF5D8DF),
    onPrimaryContainer = Color(0xFF36101B),
    secondary = Color(0xFF6B5A6E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DFE9),
    onSecondaryContainer = Color(0xFF261C29),
    background = Color(0xFFF7ECEE),
    onBackground = Color(0xFF2E1E22),
    surface = Color(0xFFFDF6F7),
    onSurface = Color(0xFF2E1E22),
    surfaceVariant = Color(0xFFEDDDE0),
    onSurfaceVariant = Color(0xFF684F55),
    outline = Color(0xFFDCC3C9),
    outlineVariant = Color(0xFFEBD9DD),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadLavenderColors = lightColorScheme(
    primary = Color(0xFF5D4B8A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE2DAF4),
    onPrimaryContainer = Color(0xFF20153A),
    secondary = Color(0xFF4D637A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E3EE),
    onSecondaryContainer = Color(0xFF162330),
    background = Color(0xFFF0EDF7),
    onBackground = Color(0xFF231E30),
    surface = Color(0xFFF8F6FC),
    onSurface = Color(0xFF231E30),
    surfaceVariant = Color(0xFFE4DFF0),
    onSurfaceVariant = Color(0xFF58516B),
    outline = Color(0xFFCEC6E0),
    outlineVariant = Color(0xFFE0DAEC),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadHoneyColors = lightColorScheme(
    primary = Color(0xFF8C5B19),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF5E0BF),
    onPrimaryContainer = Color(0xFF331E03),
    secondary = Color(0xFF6D6238),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAE3CA),
    onSecondaryContainer = Color(0xFF26200D),
    background = Color(0xFFF8F0DB),
    onBackground = Color(0xFF2F2513),
    surface = Color(0xFFFCF7EA),
    onSurface = Color(0xFF2F2513),
    surfaceVariant = Color(0xFFEFE4C8),
    onSurfaceVariant = Color(0xFF66563B),
    outline = Color(0xFFDCCB9F),
    outlineVariant = Color(0xFFEAE0BE),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val OneReadTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

private val OneReadShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp)
)

fun buildCustomColorScheme(
    bgArgb: Long,
    textArgb: Long,
    accentArgb: Long
): ColorScheme {
    val bg = if (bgArgb != 0L) Color(bgArgb.toInt()) else Color(0xFFF8F6F1)
    val fg = if (textArgb != 0L) Color(textArgb.toInt()) else Color(0xFF1D1B18)
    val accent = if (accentArgb != 0L) Color(accentArgb.toInt()) else Color(0xFF8B5A2B)
    val isDark = bg.luminance() < 0.45f
    return if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = if (accent.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White,
            primaryContainer = accent.copy(alpha = 0.24f),
            onPrimaryContainer = fg,
            secondary = accent.copy(alpha = 0.85f),
            background = bg,
            onBackground = fg,
            surface = Color(
                red = (bg.red + 0.04f).coerceAtMost(1f),
                green = (bg.green + 0.04f).coerceAtMost(1f),
                blue = (bg.blue + 0.04f).coerceAtMost(1f)
            ),
            onSurface = fg,
            surfaceVariant = Color(
                red = (bg.red + 0.08f).coerceAtMost(1f),
                green = (bg.green + 0.08f).coerceAtMost(1f),
                blue = (bg.blue + 0.08f).coerceAtMost(1f)
            ),
            onSurfaceVariant = fg.copy(alpha = 0.72f),
            outline = fg.copy(alpha = 0.22f),
            outlineVariant = fg.copy(alpha = 0.14f)
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = if (accent.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White,
            primaryContainer = accent.copy(alpha = 0.18f),
            onPrimaryContainer = fg,
            secondary = accent.copy(alpha = 0.85f),
            background = bg,
            onBackground = fg,
            surface = Color(
                red = (bg.red + 0.03f).coerceAtMost(1f),
                green = (bg.green + 0.03f).coerceAtMost(1f),
                blue = (bg.blue + 0.03f).coerceAtMost(1f)
            ),
            onSurface = fg,
            surfaceVariant = Color(
                red = (bg.red - 0.05f).coerceAtLeast(0f),
                green = (bg.green - 0.05f).coerceAtLeast(0f),
                blue = (bg.blue - 0.05f).coerceAtLeast(0f)
            ),
            onSurfaceVariant = fg.copy(alpha = 0.72f),
            outline = fg.copy(alpha = 0.22f),
            outlineVariant = fg.copy(alpha = 0.14f)
        )
    }
}

fun resolveColorScheme(
    themeMode: ThemeMode,
    systemDark: Boolean,
    customBgColor: Long = 0L,
    customTextColor: Long = 0L,
    customAccentColor: Long = 0L
): ColorScheme = when (themeMode) {
    ThemeMode.DARK -> OneReadDarkColors
    ThemeMode.LIGHT -> OneReadLightColors
    ThemeMode.BLACK_OLED -> OneReadBlackOledColors
    ThemeMode.SEPIA -> OneReadSepiaColors
    ThemeMode.MIST -> OneReadMistColors
    ThemeMode.SAGE -> OneReadSageColors
    ThemeMode.AZURE -> OneReadAzureColors
    ThemeMode.BLUSH -> OneReadBlushColors
    ThemeMode.LAVENDER -> OneReadLavenderColors
    ThemeMode.HONEY -> OneReadHoneyColors
    ThemeMode.SLATE -> OneReadSlateColors
    ThemeMode.CUSTOM -> buildCustomColorScheme(customBgColor, customTextColor, customAccentColor)
    ThemeMode.SYSTEM -> if (systemDark) OneReadDarkColors else OneReadLightColors
}

@Composable
fun OneReadTheme(
    themeMode: ThemeMode,
    customBgColor: Long = 0L,
    customTextColor: Long = 0L,
    customAccentColor: Long = 0L,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val colorScheme = resolveColorScheme(themeMode, systemDark, customBgColor, customTextColor, customAccentColor)
    MaterialTheme(
        colorScheme = colorScheme,
        typography = OneReadTypography,
        shapes = OneReadShapes,
        content = content
    )
}

@Composable
fun OneReadTheme(
    settings: ReadingSettingsRecord,
    content: @Composable () -> Unit
) {
    OneReadTheme(
        themeMode = settings.themeMode,
        customBgColor = settings.readerBgColor,
        customTextColor = settings.readerTextColor,
        customAccentColor = settings.readerAccentColor,
        content = content
    )
}

fun FontFamilyChoice.toComposeFontFamily(): FontFamily = when (this) {
    FontFamilyChoice.SYSTEM -> FontFamily.Default
    FontFamilyChoice.SERIF -> FontFamily.Serif
    FontFamilyChoice.SANS_SERIF -> FontFamily.SansSerif
    FontFamilyChoice.MONO -> FontFamily.Monospace
    FontFamilyChoice.DEVANAGARI_SERIF -> FontFamily.Serif
    FontFamilyChoice.CUSTOM_FILE -> FontFamily.Serif
}

@Composable
expect fun rememberCustomFontFamily(fontChoice: FontFamilyChoice, customFontPath: String?): FontFamily
