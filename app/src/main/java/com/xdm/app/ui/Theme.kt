package com.xdm.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.xdm.app.Settings
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.xdm.app.R

/** Comet is dark everywhere, like a comet against the night sky. */
private val Space = darkColorScheme(
    primary = Color(0xFFB88FFF), onPrimary = Color(0xFF15003A),
    primaryContainer = Color(0xFF28134C), onPrimaryContainer = Color(0xFFE2D2FF),
    secondary = Color(0xFFB58AFF), onSecondary = Color(0xFF3A2100),
    tertiary = Color(0xFFD3B9FF), onTertiary = Color(0xFF281052),
    background = Color(0xFF0B0711), onBackground = Color(0xFFEBE7F3),
    surface = Color(0xFF0B0711), onSurface = Color(0xFFEBE7F3),
    surfaceVariant = Color(0xFF1B1428), onSurfaceVariant = Color(0xFF998CB0),
    surfaceContainerLowest = Color(0xFF07040B), surfaceContainerLow = Color(0xFF100B18),
    surfaceContainer = Color(0xFF161021), surfaceContainerHigh = Color(0xFF1E162B),
    surfaceContainerHighest = Color(0xFF261D36),
    outline = Color(0xFF392C50), outlineVariant = Color(0xFF231A33),
    error = Color(0xFFFFB4AB),
)

/** Slightly purple, used while an incognito tab is open. */
private val Incognito = darkColorScheme(
    primary = Color(0xFFB9A6FF), onPrimary = Color(0xFF1B0F3A),
    primaryContainer = Color(0xFF30235A), onPrimaryContainer = Color(0xFFE6DCFF),
    secondary = Color(0xFFCBB8FF), onSecondary = Color(0xFF1B0F3A),
    background = Color(0xFF0B0814), onBackground = Color(0xFFE9E4F5),
    surface = Color(0xFF0B0814), onSurface = Color(0xFFE9E4F5),
    surfaceVariant = Color(0xFF1A1428), onSurfaceVariant = Color(0xFFA99FC4),
    surfaceContainerLowest = Color(0xFF070510), surfaceContainerLow = Color(0xFF110C1E),
    surfaceContainer = Color(0xFF171128), surfaceContainerHigh = Color(0xFF1E1733),
    surfaceContainerHighest = Color(0xFF261D40),
    outline = Color(0xFF42385F), outlineVariant = Color(0xFF261E3D),
    error = Color(0xFFFFB4AB),
)

private val Poppins = FontFamily(
    Font(R.font.poppins_light, FontWeight.Light),
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_medium, FontWeight.SemiBold),
    Font(R.font.poppins_bold, FontWeight.Bold),
)

private fun typography(): Typography {
    val t = Typography()
    return t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = Poppins),
        displayMedium = t.displayMedium.copy(fontFamily = Poppins),
        displaySmall = t.displaySmall.copy(fontFamily = Poppins),
        headlineLarge = t.headlineLarge.copy(fontFamily = Poppins),
        headlineMedium = t.headlineMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        headlineSmall = t.headlineSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        titleLarge = t.titleLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        titleMedium = t.titleMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        titleSmall = t.titleSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        bodyLarge = t.bodyLarge.copy(fontFamily = Poppins),
        bodyMedium = t.bodyMedium.copy(fontFamily = Poppins),
        bodySmall = t.bodySmall.copy(fontFamily = Poppins),
        labelLarge = t.labelLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        labelMedium = t.labelMedium.copy(fontFamily = Poppins),
        labelSmall = t.labelSmall.copy(fontFamily = Poppins),
    )
}

/** Highlight colours to choose from. Comet stays dark whichever is picked. */
val accentChoices = linkedMapOf(
    "space" to Color(0xFFB88FFF), "amber" to Color(0xFFB58AFF), "violet" to Color(0xFFB79CFF),
    "mint" to Color(0xFF7EE0B0), "rose" to Color(0xFFFF9AA8),
)

private fun accented(name: String) = accentChoices[name].let { a ->
    if (a == null || name == "space") Space else Space.copy(
        primary = a, onPrimary = Color(0xFF0B0418),
        primaryContainer = lerp(Color(0xFF161021), a, 0.28f), onPrimaryContainer = lerp(a, Color.White, 0.6f),
    )
}

@Composable
fun CometTheme(incognito: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (incognito) Incognito else accented(Settings.accent),
        typography = typography(),
        content = content,
    )
}

private val tilePalette = listOf(
    Color(0xFF683EB0), Color(0xFF8A5CC2), Color(0xFF512F8C),
    Color(0xFFB0643E), Color(0xFF815CC2), Color(0xFF9C4A6E), Color(0xFF4C8A5A),
)

/** A steady colour for a site tile, picked from its name so it never changes. */
fun tileColor(seed: String): Color =
    tilePalette[(seed.lowercase().hashCode() and 0x7fFFFFFF) % tilePalette.size]
