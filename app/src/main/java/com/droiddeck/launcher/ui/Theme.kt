package com.droiddeck.launcher.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R

class Palette(
    val id: String,
    @StringRes val label: Int,
    @StringRes val detail: Int,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val line: Color,
    val line2: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val primary2: Color,
    val onPrimary: Color,
    val signal: Color,
    val good: Color,
    val error: Color = Color(0xFFFF8A80),
    val warning: Color = Color(0xFFFFB547),
)

private val DeckPalette = Palette(
    id = "deck",
    label = R.string.app_name,
    detail = R.string.app_name,
    background = Color(0xFF0E141B),
    surface = Color(0xFF171F2A),
    surfaceVariant = Color(0xFF202A38),
    line = Color(0xFF2B384A),
    line2 = Color(0xFF39495E),
    onBackground = Color(0xFFEAF1F8),
    onSurfaceVariant = Color(0xFF9CB0C4),
    primary = Color(0xFF1A9FFF),
    primary2 = Color(0xFF4FB3FF),
    onPrimary = Color(0xFF06131F),
    signal = Color(0xFF66C0F4),
    good = Color(0xFF5AD27D),
)

private val OledPalette = Palette(
    id = "oled",
    label = R.string.app_name,
    detail = R.string.app_name,
    background = Color(0xFF000000),
    surface = Color(0xFF0B0F14),
    surfaceVariant = Color(0xFF141B24),
    line = Color(0xFF222D3A),
    line2 = Color(0xFF324152),
    onBackground = Color(0xFFF0F4F8),
    onSurfaceVariant = Color(0xFF96A7B8),
    primary = Color(0xFF1A9FFF),
    primary2 = Color(0xFF4FB3FF),
    onPrimary = Color(0xFF000000),
    signal = Color(0xFF66C0F4),
    good = Color(0xFF5AD27D),
)

@Composable
fun DroidDeckTheme(theme: String? = null, @Suppress("UNUSED_PARAMETER") appScale: Int = 100, content: @Composable () -> Unit) {
    val p = if (theme == "oled") OledPalette else DeckPalette
    val colors = darkColorScheme(
        primary = p.primary,
        onPrimary = p.onPrimary,
        primaryContainer = p.surfaceVariant,
        onPrimaryContainer = p.onBackground,
        secondary = p.signal,
        onSecondary = p.onPrimary,
        tertiary = p.good,
        background = p.background,
        onBackground = p.onBackground,
        surface = p.surface,
        onSurface = p.onBackground,
        surfaceVariant = p.surfaceVariant,
        onSurfaceVariant = p.onSurfaceVariant,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surfaceVariant,
        outline = p.line,
        outlineVariant = p.line2,
        error = p.error,
    )
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(),
        content = content,
    )
}

fun Modifier.focusGlide(
    @Suppress("UNUSED_PARAMETER") shape: androidx.compose.ui.graphics.Shape? = null,
    @Suppress("UNUSED_PARAMETER") focusedScale: Float = 1f,
): Modifier = this

@Composable
fun GlideDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        content = content,
    )
}
