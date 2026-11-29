package com.nikhil.foldr

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightScheme = lightColorScheme(
    primary = Color(0xFF3B5BDB),
    onPrimary = Color.White,
    background = Color(0xFFF7F7F8),
    onBackground = Color(0xFF16171A),
    surface = Color.White,
    onSurface = Color(0xFF16171A),
    surfaceVariant = Color(0xFFEDEDF0),
    onSurfaceVariant = Color(0xFF6B6F76),
    error = Color(0xFFD6336C),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF91A7FF),
    onPrimary = Color(0xFF0B1033),
    background = Color(0xFF101114),
    onBackground = Color(0xFFECECEE),
    surface = Color(0xFF17181C),
    onSurface = Color(0xFFECECEE),
    surfaceVariant = Color(0xFF24262B),
    onSurfaceVariant = Color(0xFF9A9EA6),
    error = Color(0xFFFF8787),
)

@Composable
fun FoldrTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkScheme else LightScheme, content = content)
}
