package com.aral.vpn.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

private val ZDarkColors = darkColorScheme(
    primary = ZWhite,
    onPrimary = ZBlack,
    primaryContainer = ZSurfaceRaised,
    onPrimaryContainer = ZWhite,
    secondary = ZGray300,
    onSecondary = ZBlack,
    secondaryContainer = ZSurfaceRaised,
    onSecondaryContainer = ZGray100,
    tertiary = ZGray300,
    onTertiary = ZBlack,
    background = ZInk,
    onBackground = ZWhite,
    surface = ZSurface,
    onSurface = ZWhite,
    surfaceVariant = ZSurfaceRaised,
    onSurfaceVariant = ZGray300,
    error = ZPingSlow,
    onError = ZBlack,
    errorContainer = ZLine,
    onErrorContainer = ZPingSlow,
    outline = ZLine,
    outlineVariant = ZLineSoft,
    surfaceTint = androidx.compose.ui.graphics.Color.Transparent,
    scrim = ZBlack
)

private val ZLightColors = lightColorScheme(
    primary = ZPaperInk,
    onPrimary = ZWhite,
    primaryContainer = ZPaperRaised,
    onPrimaryContainer = ZPaperInk,
    secondary = ZGray500,
    onSecondary = ZWhite,
    secondaryContainer = ZPaperRaised,
    onSecondaryContainer = ZPaperInk,
    background = ZPaper,
    onBackground = ZPaperInk,
    surface = ZPaperSurface,
    onSurface = ZPaperInk,
    surfaceVariant = ZPaperRaised,
    onSurfaceVariant = ZGray500,
    error = android.graphics.Color.parseColor("#B3261E").let {
        androidx.compose.ui.graphics.Color(it)
    },
    onError = ZWhite,
    outline = ZPaperLine,
    outlineVariant = ZPaperLine,
    surfaceTint = androidx.compose.ui.graphics.Color.Transparent,
    scrim = ZPaperInk
)

/**
 * Z theme. Dark is the identity; the light scheme is the same design inverted
 * (paper, not a different look), so both stay inside the monochrome system.
 */
@Composable
fun ZTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    val language = LocalConfiguration.current.locales[0].language
    val typography = if (language.startsWith("en")) ZTypography else ZTypographyFa
    MaterialTheme(
        colorScheme = if (darkTheme) ZDarkColors else ZLightColors,
        typography = typography,
        content = content
    )
}
