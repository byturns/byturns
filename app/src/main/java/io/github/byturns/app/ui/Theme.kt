package io.github.byturns.app.ui

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.github.byturns.app.R

/* Every colour in the app is in this file, so another theme can be added in one place. Values: docs/design.md. */

private val teal = lightColorScheme(
    background = Color(0xfff6fafa), surface = Color(0xfff6fafa), surfaceContainerLowest = Color(0xfff6fafa),
    surfaceContainerLow = Color(0xffe7eff0), surfaceContainer = Color(0xffe7eff0), surfaceContainerHigh = Color(0xffe7eff0),
    surfaceContainerHighest = Color(0xffe7eff0), surfaceVariant = Color(0xffe7eff0),
    onBackground = Color(0xff2a3435), onSurface = Color(0xff2a3435), onSurfaceVariant = Color(0xff566162),
    outline = Color(0xff727d7d), outlineVariant = Color(0xffa9b4b4),
    primary = Color(0xff1a696d), onPrimary = Color(0xffe5feff), primaryContainer = Color(0xff1a696d), onPrimaryContainer = Color(0xffe5feff),
    secondary = Color(0xff1a696d), onSecondary = Color(0xffe5feff), secondaryContainer = Color(0xffcce8e9), onSecondaryContainer = Color(0xff3d5658),
    tertiary = Color(0xff1a696d), onTertiary = Color(0xffe5feff), tertiaryContainer = Color(0xffcce8e9), onTertiaryContainer = Color(0xff3d5658),
    error = Color(0xffa83836), inverseSurface = Color(0xff2a3435), inverseOnSurface = Color(0xfff6fafa), inversePrimary = Color(0xff9bd0d3),
)

private val tealDark = darkColorScheme(
    background = Color(0xff0a0f0f), surface = Color(0xff0a0f0f), surfaceContainerLowest = Color(0xff0a0f0f),
    surfaceContainerLow = Color(0xff131b1b), surfaceContainer = Color(0xff131b1b), surfaceContainerHigh = Color(0xff131b1b),
    surfaceContainerHighest = Color(0xff273f41), surfaceVariant = Color(0xff131b1b),
    onBackground = Color(0xffdce8e8), onSurface = Color(0xffdce8e8), onSurfaceVariant = Color(0xffa2adae),
    outline = Color(0xff6d7778), outlineVariant = Color(0xff3f4a4a),
    primary = Color(0xff9bd0d3), onPrimary = Color(0xff0c474b), primaryContainer = Color(0xff9bd0d3), onPrimaryContainer = Color(0xff0c474b),
    secondary = Color(0xff9bd0d3), onSecondary = Color(0xff0c474b), secondaryContainer = Color(0xff273f41), onSecondaryContainer = Color(0xffa9c4c6),
    tertiary = Color(0xff9bd0d3), onTertiary = Color(0xff0c474b), tertiaryContainer = Color(0xff273f41), onTertiaryContainer = Color(0xffa9c4c6),
    error = Color(0xfffa746f), inverseSurface = Color(0xffdce8e8), inverseOnSurface = Color(0xff0a0f0f), inversePrimary = Color(0xff1a696d),
)

/** Based on Catppuccin (MIT licence): Latte in light mode, some darkened to be seen on white, and Mocha in dark, with green and teal moved apart. */
enum class ListColour(private val light: Long, private val dark: Long, @param:StringRes val label: Int) {
    RED(0xffd20f39, 0xfff38ba8, R.string.colour_red),
    PEACH(0xffe65b08, 0xfffab387, R.string.colour_peach),
    YELLOW(0xffbd7818, 0xfff9e2af, R.string.colour_yellow),
    GREEN(0xff3e9b29, 0xff8fd97f, R.string.colour_green),
    TEAL(0xff179299, 0xff6fd3d6, R.string.colour_teal),
    BLUE(0xff1e66f5, 0xff89b4fa, R.string.colour_blue),
    MAUVE(0xff8839ef, 0xffcba6f7, R.string.colour_mauve),
    PINK(0xffc662ac, 0xfff5c2e7, R.string.colour_pink);

    val id get() = name.lowercase()
    val color: Color @Composable get() = Color(if (LocalDark.current) dark else light)

    companion object {
        /** For the next new list, so that neighbours differ. */
        fun next(lists: Int) = entries[(lists * 3 + 1) % entries.size].id

        /** Sky and lavender were dropped for being too close to teal and blue. Lists that had them keep the nearest. */
        fun of(id: String) = entries.find { it.id == id } ?: if (id == "lavender") BLUE else TEAL
    }
}

private val LocalDark = staticCompositionLocalOf { false }

enum class DarkMode { SYSTEM, LIGHT, DARK }

data class Look(val darkMode: DarkMode = DarkMode.SYSTEM, val wallpaperColours: Boolean = false)

@Composable
fun isDark(look: Look) = when (look.darkMode) {
    DarkMode.SYSTEM -> isSystemInDarkTheme()
    DarkMode.LIGHT -> false
    DarkMode.DARK -> true
}

@Composable
fun ByturnsTheme(look: Look, content: @Composable () -> Unit) {
    val dark = isDark(look)
    val colours: ColorScheme = when {
        look.wallpaperColours && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
        dark -> tealDark
        else -> teal
    }
    CompositionLocalProvider(LocalDark provides dark) { MaterialTheme(colours, content = content) }
}
