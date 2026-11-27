package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ShinobiDarkColorScheme = darkColorScheme(
    primary = ShinobiAmber,
    onPrimary = ShinobiBgDeep,
    secondary = ShinobiSky,
    onSecondary = ShinobiBgDeep,
    tertiary = ShinobiOrange,
    background = ShinobiBg,
    onBackground = ShinobiTextPrimary,
    surface = ShinobiSurface,
    onSurface = ShinobiTextPrimary,
    surfaceVariant = ShinobiSurfaceElevated,
    onSurfaceVariant = ShinobiTextSecondary,
    outline = ShinobiBorderLight,
    error = ShinobiRose,
)

@Composable
fun ShinobiArtilleryTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = ShinobiDarkColorScheme,
        typography = ShinobiTypography,
        content = content,
    )
}
