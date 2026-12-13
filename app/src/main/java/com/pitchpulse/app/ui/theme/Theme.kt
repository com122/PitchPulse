package com.pitchpulse.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

data class PitchPulsePalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardHigh: Color,
    val border: Color,
    val hairline: Color,
    val segmentTrack: Color,
    val segmentPill: Color,
    val segmentPillBorder: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glassTint: Color,
    val glassRimTop: Color,
    val glassRimBottom: Color,
    val glassShadow: Color,
    val grass: Color,
    val grassDim: Color,
    val onGrass: Color,
    val sky: Color,
    val cyan: Color,
    val amber: Color,
    val orange: Color,
    val red: Color,
    val heart: Color,
    val text: Color,
    val textSecondary: Color,
    val muted: Color,
    val pitchDark: Color,
    val pitchLight: Color,
)

private val DarkPalette = PitchPulsePalette(
    isDark = true,
    background = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    cardHigh = Color(0xFF2C2C2E),
    border = Color(0xFF2C2C2E),
    hairline = Color(0x1FFFFFFF),
    segmentTrack = Color(0xFF242426),
    segmentPill = Color(0xFF3A3A3D),
    segmentPillBorder = Color(0x33FFFFFF),
    glassTop = Color(0x8F28282E),
    glassBottom = Color(0x6E141418),
    glassTint = Color(0x6E18181C),
    glassRimTop = Color(0x52FFFFFF),
    glassRimBottom = Color(0x18FFFFFF),
    glassShadow = Color(0x88000000),
    grass = Color(0xFF30D158),
    grassDim = Color(0xFF133820),
    onGrass = Color(0xFF000000),
    sky = Color(0xFF0A84FF),
    cyan = Color(0xFF64D2FF),
    amber = Color(0xFFFFD60A),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    heart = Color(0xFFFF375F),
    text = Color(0xFFFFFFFF),
    textSecondary = Color(0xB8EBEBF5),
    muted = Color(0xFF8E8E93),
    pitchDark = Color(0xFF0A1911),
    pitchLight = Color(0xFF0F2318),
)

private val LightPalette = PitchPulsePalette(
    isDark = false,
    background = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    cardHigh = Color(0xFFE8E8EE),
    border = Color(0xFFE2E2EA),
    hairline = Color(0x18000000),
    segmentTrack = Color(0xFFE5E5EA),
    segmentPill = Color(0xFFFFFFFF),
    segmentPillBorder = Color(0x1C000000),
    glassTop = Color(0xA6FFFFFF),
    glassBottom = Color(0x7CF4F5F9),
    glassTint = Color(0x82FFFFFF),
    glassRimTop = Color(0xEEFFFFFF),
    glassRimBottom = Color(0x1A000000),
    glassShadow = Color(0x22000000),
    grass = Color(0xFF22B849),
    grassDim = Color(0xFFDCF6E3),
    onGrass = Color(0xFFFFFFFF),
    sky = Color(0xFF007AFF),
    cyan = Color(0xFF009ED6),
    amber = Color(0xFFD69600),
    orange = Color(0xFFF57C00),
    red = Color(0xFFFF3B30),
    heart = Color(0xFFFF2D55),
    text = Color(0xFF111114),
    textSecondary = Color(0xD93C3C43),
    muted = Color(0xFF6C6C73),
    pitchDark = Color(0xFF0A1911),
    pitchLight = Color(0xFF0F2318),
)

/** Snapshot-reactive Apple Fitness Dark/Light + Liquid Glass design tokens. */
object PP {
    internal var activePalette by mutableStateOf(DarkPalette)

    val isDark: Boolean get() = activePalette.isDark
    val Background: Color get() = activePalette.background
    val Card: Color get() = activePalette.card
    val CardHigh: Color get() = activePalette.cardHigh
    val Border: Color get() = activePalette.border
    val Hairline: Color get() = activePalette.hairline
    val SegmentTrack: Color get() = activePalette.segmentTrack
    val SegmentPill: Color get() = activePalette.segmentPill
    val SegmentPillBorder: Color get() = activePalette.segmentPillBorder

    val GlassTop: Color get() = activePalette.glassTop
    val GlassBottom: Color get() = activePalette.glassBottom
    val GlassTint: Color get() = activePalette.glassTint
    val GlassRimTop: Color get() = activePalette.glassRimTop
    val GlassRimBottom: Color get() = activePalette.glassRimBottom
    val GlassShadow: Color get() = activePalette.glassShadow

    val Grass: Color get() = activePalette.grass
    val GrassDim: Color get() = activePalette.grassDim
    val OnGrass: Color get() = activePalette.onGrass
    val Sky: Color get() = activePalette.sky
    val Cyan: Color get() = activePalette.cyan
    val Amber: Color get() = activePalette.amber
    val Orange: Color get() = activePalette.orange
    val Red: Color get() = activePalette.red
    val Heart: Color get() = activePalette.heart

    val Text: Color get() = activePalette.text
    val TextSecondary: Color get() = activePalette.textSecondary
    val Muted: Color get() = activePalette.muted

    val PitchDark: Color get() = activePalette.pitchDark
    val PitchLight: Color get() = activePalette.pitchLight

    val ZoneColors: List<Color> get() = listOf(Cyan, Grass, Amber, Orange, Heart)
}

private val DarkColorScheme = darkColorScheme(
    primary = DarkPalette.grass,
    onPrimary = DarkPalette.onGrass,
    primaryContainer = DarkPalette.grassDim,
    onPrimaryContainer = DarkPalette.text,
    secondary = DarkPalette.sky,
    onSecondary = Color.White,
    tertiary = DarkPalette.amber,
    background = DarkPalette.background,
    onBackground = DarkPalette.text,
    surface = DarkPalette.background,
    onSurface = DarkPalette.text,
    surfaceVariant = DarkPalette.card,
    onSurfaceVariant = DarkPalette.muted,
    surfaceContainer = DarkPalette.card,
    surfaceContainerHigh = DarkPalette.cardHigh,
    surfaceContainerHighest = DarkPalette.cardHigh,
    surfaceContainerLow = DarkPalette.card,
    surfaceContainerLowest = DarkPalette.background,
    outline = DarkPalette.border,
    outlineVariant = DarkPalette.hairline,
    error = DarkPalette.red,
)

private val LightColorScheme = lightColorScheme(
    primary = LightPalette.grass,
    onPrimary = LightPalette.onGrass,
    primaryContainer = LightPalette.grassDim,
    onPrimaryContainer = LightPalette.text,
    secondary = LightPalette.sky,
    onSecondary = Color.White,
    tertiary = LightPalette.amber,
    background = LightPalette.background,
    onBackground = LightPalette.text,
    surface = LightPalette.background,
    onSurface = LightPalette.text,
    surfaceVariant = LightPalette.card,
    onSurfaceVariant = LightPalette.muted,
    surfaceContainer = LightPalette.card,
    surfaceContainerHigh = LightPalette.cardHigh,
    surfaceContainerHighest = LightPalette.cardHigh,
    surfaceContainerLow = LightPalette.card,
    surfaceContainerLowest = LightPalette.background,
    outline = LightPalette.border,
    outlineVariant = LightPalette.hairline,
    error = LightPalette.red,
)

/** Tabular sans-serif styles for Apple Fitness numeric readouts (plus monospace code style). */
object NumberStyle {
    val Hero = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        letterSpacing = (-0.8).sp,
        fontFeatureSettings = "tnum",
    )
    val Large = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum",
    )
    val Medium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        letterSpacing = (-0.2).sp,
        fontFeatureSettings = "tnum",
    )
    val Small = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        fontFeatureSettings = "tnum",
    )
    val Code = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
    )
}

private val AppleTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.6).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

@Composable
fun PitchPulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    PP.activePalette = if (darkTheme) DarkPalette else LightPalette
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = AppleTypography,
        content = content,
    )
}
