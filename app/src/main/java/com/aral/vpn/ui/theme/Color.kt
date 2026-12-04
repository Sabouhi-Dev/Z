package com.aral.vpn.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Z — brand palette.
 *
 * The identity is strictly monochrome: deep black, pure white and a narrow
 * gray ramp. Nothing else is allowed in the chrome, so hierarchy is carried by
 * typography, spacing and contrast rather than colour.
 */
val ZBlack = Color(0xFF000000)
val ZInk = Color(0xFF070708)
val ZSurface = Color(0xFF0E0E11)
val ZSurfaceRaised = Color(0xFF16161A)
val ZLine = Color(0xFF23232B)
val ZLineSoft = Color(0xFF1A1A20)

val ZWhite = Color(0xFFFFFFFF)
val ZGray100 = Color(0xFFEDEDF0)
val ZGray300 = Color(0xFFA6A6AE)
val ZGray500 = Color(0xFF6C6C76)
val ZGray700 = Color(0xFF3B3B44)

// Light theme counterparts (the Z identity also works inverted).
val ZPaper = Color(0xFFFFFFFF)
val ZPaperSurface = Color(0xFFF5F5F7)
val ZPaperRaised = Color(0xFFEFEFF2)
val ZPaperLine = Color(0xFFE1E1E6)
val ZPaperInk = Color(0xFF08080A)

/**
 * Functional signal tones. Used *only* where colour carries data (ping quality,
 * connection health). Deliberately desaturated so they never break the
 * monochrome shell.
 */
val ZSignalText = Color(0xFFF3F3F5)
val ZPingFast = Color(0xFF8FE3B0)
val ZPingMid = Color(0xFFE8CE8A)
val ZPingSlow = Color(0xFFE79A8C)
val ZPingUnknown = Color(0xFF6C6C76)

/** Hairline white used for the globe rim and dials. */
val ZHairline = Color(0x33FFFFFF)
