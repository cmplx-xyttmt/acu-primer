package xyz.cmplx.recall.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The Notebook palette from Isaac's blog. One accent (vermilion); green only for "right". */
@Immutable
data class Notebook(
    val page: Color,
    val panel: Color,
    val code: Color,
    val ink: Color,
    val text: Color,
    val muted: Color,
    val line: Color,
    val border: Color,
    val accent: Color,
    val onAccent: Color,
    val right: Color,
)

private val Light = Notebook(
    page = Color(0xFFFBFAF7), panel = Color(0xFFFFFFFF), code = Color(0xFFF3F1EC),
    ink = Color(0xFF1B1B1B), text = Color(0xFF262626), muted = Color(0xFF6B6B6B),
    line = Color(0xFFE6E2D9), border = Color(0xFFD9D5CC),
    accent = Color(0xFFC2410C), onAccent = Color.White, right = Color(0xFF15803D),
)

private val Dark = Notebook(
    page = Color(0xFF181715), panel = Color(0xFF1E1C1A), code = Color(0xFF211F1C),
    ink = Color(0xFFECE8E1), text = Color(0xFFDDD8CF), muted = Color(0xFF9A948A),
    line = Color(0xFF2C2925), border = Color(0xFF3A3631),
    accent = Color(0xFFF0794A), onAccent = Color(0xFF1A0F08), right = Color(0xFF6FCF97),
)

/**
 * A CompositionLocal passes a value down the UI tree without threading it through every function's
 * parameters. Any composable below RecallTheme can read the palette as `Notes.current`.
 */
val Notes = staticCompositionLocalOf { Light }

@Composable
fun RecallTheme(content: @Composable () -> Unit) {
    val n = if (isSystemInDarkTheme()) Dark else Light
    // Material components (text fields, dialogs) read MaterialTheme.colorScheme, so map the palette onto it too.
    val scheme = if (n === Dark) {
        darkColorScheme(
            primary = n.accent, onPrimary = n.onAccent, background = n.page, onBackground = n.text,
            surface = n.panel, onSurface = n.ink, surfaceVariant = n.code, onSurfaceVariant = n.muted,
            surfaceContainerHigh = n.panel, outline = n.border, outlineVariant = n.line, error = n.accent,
        )
    } else {
        lightColorScheme(
            primary = n.accent, onPrimary = n.onAccent, background = n.page, onBackground = n.text,
            surface = n.panel, onSurface = n.ink, surfaceVariant = n.code, onSurfaceVariant = n.muted,
            surfaceContainerHigh = n.panel, outline = n.border, outlineVariant = n.line, error = n.accent,
        )
    }
    CompositionLocalProvider(Notes provides n) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
