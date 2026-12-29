package logre.app.ui

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import logre.app.R

@OptIn(ExperimentalTextApi::class)
private val rubik =
    FontFamily(
        listOf(400, 500, 600, 700, 800).map {
            Font(
                R.font.rubik,
                FontWeight(it),
                variationSettings = FontVariation.Settings(FontVariation.weight(it)),
            )
        },
    )

private fun style(
    size: Int,
    line: Int,
    weight: Int,
) = TextStyle(
    fontFamily = rubik,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private val largest = style(28, 36, 600)
private val headlineSmall = style(24, 30, 600)
private val titleLarge = style(22, 28, 600)
private val titleMedium = style(18, 24, 600)
private val titleSmall = style(16, 22, 600)
private val body = style(16, 24, 400)
private val bodySmall = style(14, 20, 400)
private val labelLarge = style(16, 20, 500)
private val labelMedium = style(13, 16, 500)
private val labelSmall = style(12, 16, 500)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val logreTypography =
    Typography(
        displayLarge = largest,
        displayMedium = largest,
        displaySmall = largest,
        headlineLarge = largest,
        headlineMedium = largest,
        headlineSmall = headlineSmall,
        titleLarge = titleLarge,
        titleMedium = titleMedium,
        titleSmall = titleSmall,
        bodyLarge = body,
        bodyMedium = body,
        bodySmall = bodySmall,
        labelLarge = labelLarge,
        labelMedium = labelMedium,
        labelSmall = labelSmall,
        displayLargeEmphasized = largest,
        displayMediumEmphasized = largest,
        displaySmallEmphasized = largest,
        headlineLargeEmphasized = largest,
        headlineMediumEmphasized = largest,
        headlineSmallEmphasized = headlineSmall,
        titleLargeEmphasized = titleLarge,
        titleMediumEmphasized = titleMedium,
        titleSmallEmphasized = titleSmall,
        bodyLargeEmphasized = body,
        bodyMediumEmphasized = body,
        bodySmallEmphasized = bodySmall,
        labelLargeEmphasized = labelLarge,
        labelMediumEmphasized = labelMedium,
        labelSmallEmphasized = labelSmall,
    )

internal object OwnText {
    /** The amount of food. */
    val grams = style(26, 32, 600)

    /** The food after the grams, on the same line. */
    val foodName = style(18, 32, 400)

    /** A sentence that stands out from those around it. */
    val strong = style(16, 24, 700)

    /** What is typed in a field. */
    val fieldText = style(18, 24, 400)
}

/** The word *Next* on a card. */
internal val nextStyle
    @Composable get() = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight(800))

/** From this size and up, large buttons on a card get a line of their own. */
internal const val LARGE_TEXT = 1.3f
