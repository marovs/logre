package logre.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text needs 4.5 to 1, and signs and the edges of what can be tapped 3 to 1. */
class PartColoursTest {
    private val looks = listOf(lightColors to lightMeanings, darkColors to darkMeanings)

    private fun contrast(
        one: Color,
        other: Color,
    ): Float {
        val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun assertAll(
        least: Float,
        pairs: (ColorScheme, MeaningColors) -> List<Pair<Color, Color>>,
    ) {
        for ((colors, meanings) in looks) {
            pairs(colors, meanings).forEachIndexed { index, (front, back) ->
                val contrast = contrast(front, back)
                assertTrue(
                    "pair $index, ${if (colors == lightColors) "light" else "dark"}: $contrast",
                    contrast >= least,
                )
            }
        }
    }

    private fun ColorScheme.pages() = listOf(surface, surfaceContainerLow, surfaceContainer, surfaceContainerHigh)

    @Test
    fun textCanBeRead() =
        assertAll(4.5f) { colors, own ->
            colors.pages().flatMap { page ->
                listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary, colors.error, own.warning)
                    .map { it to page }
            } +
                listOf(
                    colors.onPrimary to colors.primary,
                    colors.onSecondaryContainer to colors.secondaryContainer,
                    colors.onErrorContainer to colors.errorContainer,
                    colors.onError to colors.error,
                    colors.onSurface to colors.surfaceContainerHighest,
                    own.onGivenContainer to own.givenContainer,
                    own.onWarningContainer to own.warningContainer,
                    own.onNotLogged to own.notLogged,
                )
        }

    @Test
    fun signsAndEdgesCanBeSeen() =
        assertAll(3f) { colors, own ->
            colors.pages().flatMap { page -> listOf(colors.outline, own.given).map { it to page } } +
                listOf(own.onGiven to own.given, own.onWarning to own.warning)
        }
}
