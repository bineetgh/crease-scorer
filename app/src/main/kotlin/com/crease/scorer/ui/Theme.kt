package com.crease.scorer.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The painted scoreboard: the same dark board in both themes, so it stays readable in sunlight. */
object Board {
    val Background = Color(0xFF16302A)
    val Text = Color(0xFFF4F1E6)
    val Muted = Color(0xFFB4C4BC)
    val Alert = Color(0xFFFFC857)
}

/** Ball colours used in the over strip and commentary. Each is always paired with its text label. */
object BallColours {
    val Wicket = Color(0xFFB3261E)
    val Four = Color(0xFF1F5FA8)
    val Six = Color(0xFF6B3FA0)
}

private val Light = lightColorScheme(
    primary = Color(0xFF1E5B47), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE6DA), onPrimaryContainer = Color(0xFF0B2A20),
    secondary = Color(0xFF55645C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE6E0), onSecondaryContainer = Color(0xFF1B2620),
    background = Color(0xFFF5F7F4), onBackground = Color(0xFF18211C),
    surface = Color(0xFFF5F7F4), onSurface = Color(0xFF18211C),
    surfaceVariant = Color(0xFFE3EAE5), onSurfaceVariant = Color(0xFF47534C),
    error = Color(0xFFB3261E), onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF93D1B7), onPrimary = Color(0xFF08372A),
    primaryContainer = Color(0xFF1E5B47), onPrimaryContainer = Color(0xFFD6F0E3),
    secondary = Color(0xFFB9C9C0), onSecondary = Color(0xFF24332B),
    secondaryContainer = Color(0xFF35453C), onSecondaryContainer = Color(0xFFDDE9E2),
    background = Color(0xFF101613), onBackground = Color(0xFFE2E8E4),
    surface = Color(0xFF101613), onSurface = Color(0xFFE2E8E4),
    surfaceVariant = Color(0xFF28322D), onSurfaceVariant = Color(0xFFBAC6BF),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
)

/** Tabular figures stop numbers shifting sideways as the score changes. */
val Figures = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium)
val BoardScore = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.Black, fontSize = 52.sp, lineHeight = 56.sp)

@Composable
fun CreaseTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
