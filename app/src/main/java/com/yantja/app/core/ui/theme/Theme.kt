package com.yantja.app.core.ui.theme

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

// Fallback palette for devices without dynamic colour (Android 11 and older): a warm ink-and-paper scheme.
private val LightColors = lightColorScheme(
    primary = Color(0xFF6B4F2A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF6DDB8),
    onPrimaryContainer = Color(0xFF251A00),
    secondary = Color(0xFF6A5D4D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF3E0CA),
    onSecondaryContainer = Color(0xFF241A0E),
    background = Color(0xFFFFF8F3),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFFF8F3),
    onSurface = Color(0xFF1F1B16),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFDAC29E),
    onPrimary = Color(0xFF3C2E13),
    primaryContainer = Color(0xFF534427),
    onPrimaryContainer = Color(0xFFF6DDB8),
    secondary = Color(0xFFD6C4AE),
    onSecondary = Color(0xFF3A2F22),
    secondaryContainer = Color(0xFF524537),
    onSecondaryContainer = Color(0xFFF3E0CA),
    background = Color(0xFF17130E),
    onBackground = Color(0xFFEBE1D9),
    surface = Color(0xFF17130E),
    onSurface = Color(0xFFEBE1D9),
)

@Composable
fun YantjaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(colorScheme = colorScheme, content = content)
}
