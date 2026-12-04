package com.aral.vpn.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aral.vpn.R

/**
 * Z typography.
 *
 * The reference direction (Nixtio's monochrome world-time UI) builds its whole
 * character on a modern grotesk: tight display sizes, generous negative
 * tracking on headings and very wide, small uppercase labels. Space Grotesk
 * carries that voice — geometric skeleton with distinct, slightly quirky
 * terminals — and it ships real numeric shapes, which matters because the
 * globe's live speed readout is the loudest element on screen.
 *
 * Persian cannot use a Latin-only face, so the Persian scale is Vazirmatn:
 * the closest Persian sibling to a neutral grotesk (same low-contrast strokes,
 * similar x-height and open counters), which keeps both languages on one voice.
 *
 * Both families are bundled in res/font — no network, no runtime download.
 */
val ZGrotesk = FontFamily(
    Font(R.font.z_grotesk_light, FontWeight.Light),
    Font(R.font.z_grotesk_regular, FontWeight.Normal),
    Font(R.font.z_grotesk_medium, FontWeight.Medium),
    Font(R.font.z_grotesk_bold, FontWeight.Bold)
)

val ZVazir = FontFamily(
    Font(R.font.z_vazir_regular, FontWeight.Normal),
    Font(R.font.z_vazir_medium, FontWeight.Medium),
    Font(R.font.z_vazir_bold, FontWeight.Bold)
)

/** Tabular figures so live speeds and timers never jitter while they change. */
const val Z_TABULAR = "tnum"

/**
 * Builds the Z scale around one family.
 *
 * Display sizes are Light: at 40sp+ a light grotesk reads as precision rather
 * than shouting, and the reference UI leans on exactly that. Labels are Medium
 * and widely tracked, which is what makes the small metadata feel designed.
 */
fun zTypography(display: FontFamily = ZGrotesk): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Light,
        fontSize = 52.sp,
        lineHeight = 56.sp,
        letterSpacing = (-1.6).sp,
        fontFeatureSettings = Z_TABULAR
    ),
    displayMedium = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Light,
        fontSize = 40.sp,
        lineHeight = 44.sp,
        letterSpacing = (-1.2).sp,
        fontFeatureSettings = Z_TABULAR
    ),
    displaySmall = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Normal,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.8).sp,
        fontFeatureSettings = Z_TABULAR
    ),
    headlineLarge = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp
    ),
    titleSmall = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodySmall = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.15.sp
    ),
    labelLarge = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.2.sp,
        fontFeatureSettings = Z_TABULAR
    ),
    labelMedium = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.4.sp,
        fontFeatureSettings = Z_TABULAR
    ),
    labelSmall = TextStyle(
        fontFamily = display,
        fontWeight = FontWeight.Medium,
        fontSize = 9.5.sp,
        lineHeight = 13.sp,
        letterSpacing = 1.6.sp,
        fontFeatureSettings = Z_TABULAR
    )
)

/** Latin scale. */
val ZTypography: Typography = zTypography(ZGrotesk)

/** Persian scale: Vazirmatn renders Arabic script correctly at every size. */
val ZTypographyFa: Typography = zTypography(ZVazir)
