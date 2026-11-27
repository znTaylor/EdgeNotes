package com.nullptr.evernotes.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val Brand = Color(0xFF1FB574)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8F3DD),
    onPrimaryContainer = Color(0xFF00391F),
    secondary = Color(0xFF4E6356),
    // Matches the editor page background so notes and app chrome read as one surface.
    surface = Color.White,
    background = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6EDBA4),
    onPrimary = Color(0xFF003920),
    primaryContainer = Color(0xFF005231),
    onPrimaryContainer = Color(0xFF8AF8BF),
    secondary = Color(0xFFB4CCBC),
    // Editor dark background (#0f172a) so the WebView blends in.
    surface = Color(0xFF0F172A),
    background = Color(0xFF0F172A),
)

@Composable
fun EdgeNotesTheme(dynamicColor: Boolean = false, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
