package logre.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

private val LocalMeanings = staticCompositionLocalOf { lightMeanings }

@Composable
fun LogreTheme(content: @Composable () -> Unit) {
    val isDark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalMeanings provides if (isDark) darkMeanings else lightMeanings) {
        MaterialTheme(
            colorScheme = if (isDark) darkColors else lightColors,
            shapes = logreShapes,
            typography = logreTypography,
            content = content,
        )
    }
}

/** What [MaterialTheme] lacks. The rest is there. */
internal object LogreTheme {
    val meanings: MeaningColors
        @Composable get() = LocalMeanings.current
    val text = OwnText
    val spacing = Spacing
    val corners = Corners
}
