@file:OptIn(ExperimentalObjCRefinement::class)

package org.groschen.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

// Original Groschen identity palette: Deep Alpine Pine & Minted Coin Gold
internal val AlpinePine900 = Color(0xFF122921)
internal val AlpinePine800 = Color(0xFF163329)
internal val AlpinePine700 = Color(0xFF1E4638)
internal val AlpinePine500 = Color(0xFF2B6450)
internal val AlpinePine100 = Color(0xFFD6E9E0)
internal val AlpinePine50 = Color(0xFFEDF6F2)

internal val MintedGold600 = Color(0xFFB37D2B)
internal val MintedGold500 = Color(0xFFC9923E)
internal val MintedGold300 = Color(0xFFE2B567)
internal val MintedGold100 = Color(0xFFF9EED7)

internal val ParchmentBg = Color(0xFFF7F4EC)
internal val ParchmentSurface = Color(0xFFFFFFFF)
internal val ParchmentVariant = Color(0xFFECE7DC)
internal val InkPrimary = Color(0xFF161D1A)
internal val InkSecondary = Color(0xFF47544E)

internal val DarkBg = Color(0xFF0F1513)
internal val DarkSurface = Color(0xFF17201C)
internal val DarkSurfaceVariant = Color(0xFF222E29)
internal val DarkInkPrimary = Color(0xFFEDF2EE)
internal val DarkInkSecondary = Color(0xFFAEBEB5)

internal val StatusSuccess = Color(0xFF1E7B4D)
internal val StatusWarning = Color(0xFFB96F12)
internal val StatusDanger = Color(0xFFBA2D2D)

// Familiar high-contrast checkout framing accent (neutral deep green, distinct from proprietary logos)
internal val CheckoutCardSurface = Color(0xFF1B4D3E)

private val GroschenLightColors = lightColorScheme(
    primary = AlpinePine700,
    onPrimary = Color.White,
    primaryContainer = AlpinePine100,
    onPrimaryContainer = AlpinePine900,
    secondary = MintedGold600,
    onSecondary = Color.White,
    secondaryContainer = MintedGold100,
    onSecondaryContainer = Color(0xFF3E2908),
    tertiary = AlpinePine500,
    onTertiary = Color.White,
    background = ParchmentBg,
    onBackground = InkPrimary,
    surface = ParchmentSurface,
    onSurface = InkPrimary,
    surfaceVariant = ParchmentVariant,
    onSurfaceVariant = InkSecondary,
    outline = Color(0xFFC3CCC6),
    error = StatusDanger,
    onError = Color.White,
)

private val GroschenDarkColors = darkColorScheme(
    primary = Color(0xFF7BC8A8),
    onPrimary = AlpinePine900,
    primaryContainer = AlpinePine700,
    onPrimaryContainer = AlpinePine50,
    secondary = MintedGold300,
    onSecondary = Color(0xFF2D1E04),
    secondaryContainer = Color(0xFF4B3612),
    onSecondaryContainer = MintedGold100,
    tertiary = Color(0xFF8FD6BA),
    onTertiary = AlpinePine900,
    background = DarkBg,
    onBackground = DarkInkPrimary,
    surface = DarkSurface,
    onSurface = DarkInkPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkSecondary,
    outline = Color(0xFF3E4C46),
    error = Color(0xFFF28B82),
    onError = Color(0xFF4F0E0E),
)

private val GroschenTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@HiddenFromObjC
@Composable
fun GroschenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) GroschenDarkColors else GroschenLightColors,
        typography = GroschenTypography,
        content = content,
    )
}
