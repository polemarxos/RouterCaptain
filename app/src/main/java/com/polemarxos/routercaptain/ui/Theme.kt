package com.polemarxos.routercaptain.ui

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
import com.polemarxos.routercaptain.data.ThemeMode

// The icon's colours: deep blue, white, orange arrow.
private val Light = lightColorScheme(
    primary = Color(0xFF1565C0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E4FF), onPrimaryContainer = Color(0xFF001C3B),
    secondary = Color(0xFF50606F), secondaryContainer = Color(0xFFD6E4F5), onSecondaryContainer = Color(0xFF0D1D2A),
    tertiary = Color(0xFF8A5000), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFB020), onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFF7F9FD), surface = Color(0xFFF7F9FD), onSurface = Color(0xFF16202B), onSurfaceVariant = Color(0xFF4A5765),
    surfaceContainer = Color(0xFFEAEFF6), surfaceContainerHigh = Color(0xFFE2E8F1), surfaceContainerLow = Color(0xFFF1F4FA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9CC8FF), onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF164A83), onPrimaryContainer = Color(0xFFD5E4FF),
    secondary = Color(0xFFB9C8DA), secondaryContainer = Color(0xFF2C3E50), onSecondaryContainer = Color(0xFFD6E4F5),
    tertiary = Color(0xFFFFC05A), onTertiary = Color(0xFF452B00), tertiaryContainer = Color(0xFFFFB020), onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFF0B1420), surface = Color(0xFF0B1420), onSurface = Color(0xFFE2E8F0), onSurfaceVariant = Color(0xFFB3C0CE),
    surfaceContainer = Color(0xFF152231), surfaceContainerHigh = Color(0xFF1E2D3E), surfaceContainerLow = Color(0xFF101B28),
)

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun CaptainTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val context = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
