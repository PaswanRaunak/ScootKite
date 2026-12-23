package io.ather.pro.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Shared by the app and Android widgets.
private val Mint = Color(0xFF78E8C1)
private val Jade = Color(0xFF006549)

private val AtherDarkColors = darkColorScheme(
    primary = Mint,
    surfaceTint = Mint,
    surfaceBright = Color(0xFF35403B),
    surfaceDim = Color(0xFF101513),
    onPrimary = Color(0xFF052E23),
    primaryContainer = Color(0xFF124737),
    onPrimaryContainer = Color(0xFFB3F7DA),
    secondary = Color(0xFF9FD6C1),
    onSecondary = Color(0xFF0A352A),
    secondaryContainer = Color(0xFF293D37),
    onSecondaryContainer = Color(0xFFC6F0E0),
    tertiary = Color(0xFFFFC78B),
    onTertiary = Color(0xFF422502),
    tertiaryContainer = Color(0xFF4C341D),
    onTertiaryContainer = Color(0xFFFFE1B8),
    background = Color(0xFF0E1111),
    onBackground = Color(0xFFF3F7F5),
    surface = Color(0xFF191D1D),
    onSurface = Color(0xFFF3F7F5),
    surfaceVariant = Color(0xFF303735),
    onSurfaceVariant = Color(0xFFB6C3BE),
    surfaceContainerLowest = Color(0xFF090C0B),
    surfaceContainerLow = Color(0xFF161B19),
    surfaceContainer = Color(0xFF1D2321),
    surfaceContainerHigh = Color(0xFF252D2A),
    surfaceContainerHighest = Color(0xFF303B37),
    outline = Color(0xFF8D9E97),
    outlineVariant = Color(0xFF404C47),
    error = Color(0xFFFFAAA9),
    onError = Color(0xFF650F18),
    errorContainer = Color(0xFF542328),
    onErrorContainer = Color(0xFFFFDBD8),
    inverseSurface = Color(0xFFEFF4F1),
    inverseOnSurface = Color(0xFF161E1B),
    inversePrimary = Jade,
    scrim = Color.Black
)

private val AtherLightColors = lightColorScheme(
    primary = Jade,
    surfaceTint = Jade,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFD7E1DB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6F5E2),
    onPrimaryContainer = Color(0xFF003D2C),
    secondary = Color(0xFF305D50),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAE9E2),
    onSecondaryContainer = Color(0xFF163E32),
    tertiary = Color(0xFF804306),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE7C5),
    onTertiaryContainer = Color(0xFF4E2900),
    background = Color(0xFFF1F4F2),
    onBackground = Color(0xFF111E1A),
    surface = Color(0xFFFAFCFB),
    onSurface = Color(0xFF111E1A),
    surfaceVariant = Color(0xFFE3EBE7),
    onSurfaceVariant = Color(0xFF46564F),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF3F7F5),
    surfaceContainer = Color(0xFFEBF0ED),
    surfaceContainerHigh = Color(0xFFE5ECE8),
    surfaceContainerHighest = Color(0xFFDCE5E0),
    outline = Color(0xFF6D7F77),
    outlineVariant = Color(0xFFC4D1CA),
    error = Color(0xFFAC2433),
    onError = Color.White,
    errorContainer = Color(0xFFFFE2E2),
    onErrorContainer = Color(0xFF560E18),
    inverseSurface = Color(0xFF18241F),
    inverseOnSurface = Color(0xFFFFFFFF),
    inversePrimary = Mint,
    scrim = Color.Black
)

private val AtherShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

/** Brand palette for non-compose surfaces (home-screen widget). */
fun materialColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) AtherDarkColors else AtherLightColors

@Composable
fun AtherProTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) AtherDarkColors else AtherLightColors,
        typography = AtherTypography,
        shapes = AtherShapes,
        content = content
    )
}
