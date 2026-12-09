package com.hb.infinitedictionary

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.sp

private val Page = Color(0xFFF3F5F2)
private val Ink = Color(0xFF1C2230)

private val LightColors = lightColorScheme(
    background = Page,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Color(0xFF59616C),
    outline = Color(0xFFAEB6B8),
    primary = Ink,
)

private val DarkColors = darkColorScheme(
    background = Ink,
    onBackground = Page,
    surface = Color(0xFF2A3242),
    onSurface = Page,
    onSurfaceVariant = Color(0xFFA9B1BA),
    outline = Color(0xFF66707D),
    primary = Page,
)

// Gentium has the macrons, underdots and IPA that etymologies and pronunciations need.
private val Gentium = FontFamily(
    Font(R.font.gentium_book_plus_regular),
    Font(R.font.gentium_book_plus_italic, style = FontStyle.Italic),
)

private fun style(size: Int, lineHeight: Int, italic: Boolean = false) = TextStyle(
    fontFamily = Gentium,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
)

private val LineageTypography = Typography(
    displayLarge = style(50, 56),
    headlineLarge = style(36, 42),
    headlineMedium = style(24, 30, italic = true),
    titleLarge = style(26, 30),
    titleMedium = style(20, 24, italic = true),
    bodyLarge = style(18, 24),
    bodyMedium = style(16, 21),
    bodySmall = style(14, 19),
    labelLarge = style(17, 22, italic = true),
)

/** The binding cloth for each part of speech. All carry white text legibly. */
fun clothFor(partOfSpeech: String): Color = when (partOfSpeech) {
    "noun" -> Color(0xFF6E2A3B)
    "verb" -> Color(0xFF1F5147)
    "adjective" -> Color(0xFF243E6B)
    "adverb" -> Color(0xFF7A591C)
    "conjunction" -> Color(0xFF513A68)
    "interjection" -> Color(0xFF8A3A62)
    "pronoun" -> Color(0xFF5A4636)
    "preposition" -> Color(0xFF3C4850)
    "article", "determiner" -> Color(0xFF2F5C6B)
    "numeral" -> Color(0xFF4F5A2A)
    "phrase", "proverb" -> Color(0xFF5B3F2E)
    "prefix", "suffix" -> Color(0xFF4A4A6A)
    "contraction", "particle" -> Color(0xFF61434F)
    else -> Color(0xFF3C4850)
}

/** Narrower than most current phones (e.g. 360 dp on a Moto G): layouts stack instead of sitting side by side. */
val LocalNarrow = staticCompositionLocalOf { false }

private val NarrowTypography = LineageTypography.copy(
    displayLarge = style(40, 46),
    headlineLarge = style(30, 36),
    headlineMedium = style(22, 28, italic = true),
)

@Composable
fun LineageTheme(content: @Composable () -> Unit) {
    val narrow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < 400.dp
    CompositionLocalProvider(LocalNarrow provides narrow) {
        MaterialTheme(
            colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
            typography = if (narrow) NarrowTypography else LineageTypography,
            content = content,
        )
    }
}
