package com.domgur0.lyricue.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.core.ThemeMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * The single application theme.
 *
 * When "跟随封面取色" is on, the album art's dominant colour becomes the seed for a
 * Monet palette, so the whole UI gently matches the cover. Turning it off falls back
 * to Miuix's stock HyperOS palette (or the wallpaper palette on Android 12+).
 */
@Composable
fun LyricueTheme(content: @Composable () -> Unit) {
    val settings = PlayerHub.settings
    val themeMode by settings.themeMode.collectAsState()
    val artColorEnabled by settings.artColor.collectAsState()
    val accent = remember {
        PlayerHub.state
            .map { it.accentColor }
            .distinctUntilChanged()
    }.collectAsState(initial = PlayerHub.state.value.accentColor).value

    val seed = if (artColorEnabled) accent?.let(::Color) else null

    val controller = remember(themeMode, artColorEnabled, seed) {
        ThemeController(
            colorSchemeMode = when (themeMode) {
                ThemeMode.System -> if (artColorEnabled) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
                ThemeMode.Light -> if (artColorEnabled) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
                ThemeMode.Dark -> if (artColorEnabled) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
            },
            keyColor = seed,
        )
    }

    MiuixTheme(controller = controller, content = content)
}
