package io.github.notifytv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/** Google TV-like dark scheme with the blue accent also used on overlay cards. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NotifyTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF8AB4F8),
            onPrimary = Color(0xFF202124),
            primaryContainer = Color(0xFF284B7A),
            onPrimaryContainer = Color(0xFFD2E3FC),
            secondary = Color(0xFFA8C7FA),
            background = Color(0xFF121314),
            onBackground = Color(0xFFE8EAED),
            surface = Color(0xFF1F2023),
            onSurface = Color(0xFFE8EAED),
            surfaceVariant = Color(0xFF2D2F33),
            onSurfaceVariant = Color(0xFFBDC1C6),
            error = Color(0xFFF28B82),
            onError = Color(0xFF202124),
        ),
        content = content,
    )
}
