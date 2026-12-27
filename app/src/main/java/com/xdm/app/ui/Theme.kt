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

/** Comet is purple and dark, like a comet against a violet night sky. */
private val Space = darkColorScheme(
    primary = Color(0xFFB794FF), onPrimary = Color(0xFF260A5C),
    primaryContainer = Color(0xFF3B2478), onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFD7B8FF), onSecondary = Color(0xFF2E1058),
    tertiary = Color(0xFFF0A8FF), onTertiary = Color(0xFF3B0A52),
    background = Color(0xFF0A0614), onBackground = Color(0xFFEDE7F8),
    surface = Color(0xFF0A0614), onSurface = Color(0xFFEDE7F8),
    surfaceVariant = Color(0xFF1C1432), onSurfaceVariant = Color(0xFF9D90BC),
    surfaceContainerLowest = Color(0xFF06030E), surfaceContainerLow = Color(0xFF100A1E),
    surfaceContainer = Color(0xFF160F29), surfaceContainerHigh = Color(0xFF1E1535),
    surfaceContainerHighest = Color(0xFF281D44),
    outline = Color(0xFF45386A), outlineVariant = Color(0xFF261C40),
    error = Color(0xFFFFB4AB),
)

/** A quieter, greyer violet, used while an incognito tab is open so it still looks different. */
private val Incognito = darkColorScheme(
    primary = Color(0xFFCFC6E6), onPrimary = Color(0xFF1B1530),
    primaryContainer = Color(0xFF2E2745), onPrimaryContainer = Color(0xFFE9E3F7),
    secondary = Color(0xFFBDB3D6), onSecondary = Color(0xFF1B1530),
    background = Color(0xFF050409), onBackground = Color(0xFFE6E2EE),
    surface = Color(0xFF050409), onSurface = Color(0xFFE6E2EE),
    surfaceVariant = Color(0xFF15121F), onSurfaceVariant = Color(0xFF9A93AD),
    surfaceContainerLowest = Color(0xFF020205), surfaceContainerLow = Color(0xFF0B0911),
    surfaceContainer = Color(0xFF110E19), surfaceContainerHigh = Color(0xFF181423),
    surfaceContainerHighest = Color(0xFF201B2D),
    outline = Color(0xFF3A3450), outlineVariant = Color(0xFF211D30),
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

/** Highlight colours to choose from (all purple-family). Comet stays dark whichever is picked. */
val accentChoices = linkedMapOf(
    "space" to Color(0xFFB794FF), "amber" to Color(0xFFE6A0FF), "violet" to Color(0xFF9B7BFF),
    "mint" to Color(0xFF7F8CFF), "rose" to Color(0xFFFF8AD0),
)

private fun accented(name: String) = accentChoices[name].let { a ->
    if (a == null || name == "space") Space else Space.copy(
        primary = a, onPrimary = Color(0xFF1A0B3B),
        primaryContainer = lerp(Color(0xFF160F29), a, 0.28f), onPrimaryContainer = lerp(a, Color.White, 0.6f),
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
    Color(0xFF3E6FB0), Color(0xFF8A5CC2), Color(0xFF2F8C86),
    Color(0xFFB0643E), Color(0xFF5C6BC2), Color(0xFF9C4A6E), Color(0xFF4C8A5A),
)

/** A steady colour for a site tile, picked from its name so it never changes. */
fun tileColor(seed: String): Color =
    tilePalette[(seed.lowercase().hashCode() and 0x7fffffff) % tilePalette.size]
