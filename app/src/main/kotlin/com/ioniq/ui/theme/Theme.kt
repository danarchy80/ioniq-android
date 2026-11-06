package com.ioniq.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ioniq.R

// ─────────────────── Cyan Kinetic M3 tonal palette ───────────────────
// Material Design 3 dark color scheme derived from a cyan/teal seed.
// Tonal surface architecture replaces the old navy cockpit palette.

val IoniqBg = Color(0xFF121414)              // surface / background
val IoniqSurface = Color(0xFF1E2020)          // surfaceContainer
val IoniqSurfaceHigh = Color(0xFF282A2A)      // surfaceContainerHigh
val IoniqSurfaceHighest = Color(0xFF333535)   // surfaceContainerHighest
val IoniqSurfaceLow = Color(0xFF1A1C1C)       // surfaceContainerLow
val IoniqSurfaceLowest = Color(0xFF0D0F0F)   // surfaceContainerLowest
val IoniqSurfaceBright = Color(0xFF383939)    // surfaceBright
val IoniqBorder = Color(0xFF3D494B)           // outlineVariant
val IoniqCyan = Color(0xFF6FECFE)             // primary
val IoniqEmerald = Color(0xFF6CF3B1)          // tertiary (healthy / charging)
val IoniqAmber = Color(0xFFFFD54F)            // warning
val IoniqCrimson = Color(0xFFFFB4AB)          // error
val IoniqTextHi = Color(0xFFE2E2E2)          // onSurface
val IoniqTextMid = Color(0xFFBCC9CB)         // onSurfaceVariant
val IoniqTextLow = Color(0xFF869395)         // outline

// ── M3 role-specific vals (for non-composable contexts) ──
val IoniqOnPrimary = Color(0xFF00363C)
val IoniqPrimaryContainer = Color(0xFF4DD0E1)
val IoniqOnPrimaryContainer = Color(0xFF00565F)
val IoniqOnTertiary = Color(0xFF003822)
val IoniqTertiaryContainer = Color(0xFF4CD696)
val IoniqOnTertiaryContainer = Color(0xFF005938)
val IoniqOutline = Color(0xFF869395)
val IoniqSurfaceTint = Color(0xFF56D7E9)
val IoniqOnError = Color(0xFF690005)
val IoniqErrorContainer = Color(0xFF93000A)
val IoniqOnErrorContainer = Color(0xFFFFDAD6)
val IoniqInverseSurface = Color(0xFFE2E2E2)
val IoniqInverseOnSurface = Color(0xFF2F3131)
val IoniqInversePrimary = Color(0xFF006973)

// ─────────────────── Fonts ───────────────────

val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_bold, FontWeight.Bold),
)

// ─────────────────── Typography ───────────────────

private val IoniqTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold,
        fontSize = 56.sp, lineHeight = 64.sp, letterSpacing = (-1.5).sp
    ),
    displayMedium = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold,
        fontSize = 40.sp, lineHeight = 48.sp, letterSpacing = (-1).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold,
        fontSize = 28.sp, lineHeight = 36.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold,
        fontSize = 22.sp, lineHeight = 28.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium,
        fontSize = 18.sp, lineHeight = 24.sp
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold,
        fontSize = 22.sp, lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium,
        fontSize = 16.sp, lineHeight = 24.sp
    ),
    titleSmall = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium,
        fontSize = 14.sp, lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Normal,
        fontSize = 16.sp, lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium,
        fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 1.sp
    ),
)

// ─────────────────── Cyan Kinetic color scheme ───────────────────

private val CyanKineticColorScheme = darkColorScheme(
    primary = IoniqCyan,
    onPrimary = IoniqOnPrimary,
    primaryContainer = IoniqPrimaryContainer,
    onPrimaryContainer = IoniqOnPrimaryContainer,
    inversePrimary = IoniqInversePrimary,
    secondary = Color(0xFFBDF4FF),
    onSecondary = Color(0xFF00363D),
    secondaryContainer = Color(0xFF00E3FD),
    onSecondaryContainer = Color(0xFF00616D),
    tertiary = IoniqEmerald,
    onTertiary = IoniqOnTertiary,
    tertiaryContainer = IoniqTertiaryContainer,
    onTertiaryContainer = IoniqOnTertiaryContainer,
    error = IoniqCrimson,
    onError = IoniqOnError,
    errorContainer = IoniqErrorContainer,
    onErrorContainer = IoniqOnErrorContainer,
    background = IoniqBg,
    onBackground = IoniqTextHi,
    surface = IoniqBg,
    onSurface = IoniqTextHi,
    surfaceVariant = IoniqSurfaceHighest,
    onSurfaceVariant = IoniqTextMid,
    surfaceDim = IoniqBg,
    surfaceBright = IoniqSurfaceBright,
    surfaceContainerLowest = IoniqSurfaceLowest,
    surfaceContainerLow = IoniqSurfaceLow,
    surfaceContainer = IoniqSurface,
    surfaceContainerHigh = IoniqSurfaceHigh,
    surfaceContainerHighest = IoniqSurfaceHighest,
    surfaceTint = IoniqSurfaceTint,
    outline = IoniqOutline,
    outlineVariant = IoniqBorder,
    inverseSurface = IoniqInverseSurface,
    inverseOnSurface = IoniqInverseOnSurface,
)

@Composable
fun IoniqTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CyanKineticColorScheme,
        typography = IoniqTypography,
        content = content
    )
}
