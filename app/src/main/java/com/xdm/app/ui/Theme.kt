package com.xdm.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF0B8F8C), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F1EF), onPrimaryContainer = Color(0xFF00403E),
    secondary = Color(0xFF3F6B8F), onSecondary = Color.White,
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF14181C),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF14181C),
    surfaceVariant = Color(0xFFEEF1F3), onSurfaceVariant = Color(0xFF5B656E),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF7F9FA),
    surfaceContainer = Color(0xFFF1F4F6), surfaceContainerHigh = Color(0xFFEBEFF1),
    surfaceContainerHighest = Color(0xFFE5EAED),
    outline = Color(0xFFB9C2C9), outlineVariant = Color(0xFFE1E6EA),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF3CC7C1), onPrimary = Color(0xFF00201F),
    primaryContainer = Color(0xFF0F4846), onPrimaryContainer = Color(0xFFBFEFEC),
    secondary = Color(0xFF8DB8D8), onSecondary = Color(0xFF06222F),
    background = Color(0xFF0E1114), onBackground = Color(0xFFE6EAED),
    surface = Color(0xFF0E1114), onSurface = Color(0xFFE6EAED),
    surfaceVariant = Color(0xFF1C2227), onSurfaceVariant = Color(0xFF9AA5AE),
    surfaceContainerLowest = Color(0xFF0A0D0F), surfaceContainerLow = Color(0xFF12161A),
    surfaceContainer = Color(0xFF171C20), surfaceContainerHigh = Color(0xFF1C2227),
    surfaceContainerHighest = Color(0xFF22292F),
    outline = Color(0xFF3A444C), outlineVariant = Color(0xFF262E34),
    error = Color(0xFFF2B8B5),
)

/** Dark purple, used while an incognito tab is open. */
private val Incognito = darkColorScheme(
    primary = Color(0xFFB69CFF), onPrimary = Color(0xFF1B0F3A),
    primaryContainer = Color(0xFF3A2A66), onPrimaryContainer = Color(0xFFE6DCFF),
    secondary = Color(0xFFCBB8FF), onSecondary = Color(0xFF1B0F3A),
    background = Color(0xFF14101F), onBackground = Color(0xFFE9E4F5),
    surface = Color(0xFF14101F), onSurface = Color(0xFFE9E4F5),
    surfaceVariant = Color(0xFF241D36), onSurfaceVariant = Color(0xFFB3A9CC),
    surfaceContainerLowest = Color(0xFF0F0B19), surfaceContainerLow = Color(0xFF191426),
    surfaceContainer = Color(0xFF1E182E), surfaceContainerHigh = Color(0xFF241D36),
    surfaceContainerHighest = Color(0xFF2B2340),
    outline = Color(0xFF4A4066), outlineVariant = Color(0xFF2E2646),
    error = Color(0xFFF2B8B5),
)

@Composable
fun CometTheme(incognito: Boolean = false, content: @Composable () -> Unit) {
    val scheme = when {
        incognito -> Incognito
        isSystemInDarkTheme() -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

private val tilePalette = listOf(
    Color(0xFFD9534F), Color(0xFFE8833A), Color(0xFF2E9E6B),
    Color(0xFF2F7FD1), Color(0xFF7A5BD6), Color(0xFFC2457F), Color(0xFF0B8F8C),
)

/** A steady colour for a site tile, picked from its name so it never changes. */
fun tileColor(seed: String): Color =
    tilePalette[(seed.lowercase().hashCode() and 0x7fffffff) % tilePalette.size]
