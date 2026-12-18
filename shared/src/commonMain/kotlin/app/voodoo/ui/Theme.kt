package app.voodoo.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val VooPurple = Color(0xFFB388FF)
val VooMint = Color(0xFF7CFFCB)

private val scheme = darkColorScheme(
    primary = VooPurple,
    onPrimary = Color(0xFF1B0B33),
    primaryContainer = Color(0xFF3A2766),
    onPrimaryContainer = Color(0xFFE9DDFF),
    secondary = VooMint,
    onSecondary = Color(0xFF00382A),
    background = Color(0xFF0E0B14),
    onBackground = Color(0xFFE8E2F0),
    surface = Color(0xFF14101C),
    onSurface = Color(0xFFE8E2F0),
    surfaceVariant = Color(0xFF241D33),
    onSurfaceVariant = Color(0xFFC9C0D8),
    surfaceContainer = Color(0xFF1B1626),
    surfaceContainerHigh = Color(0xFF241D33),
    error = Color(0xFFFF8A80),
)

@Composable
fun VooDooTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
