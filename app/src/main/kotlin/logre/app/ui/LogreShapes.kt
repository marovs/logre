package logre.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

internal object Spacing {
    /** Between lines that belong together. */
    val xs = 4.dp

    /** Between cards, buttons and chips, and between a sign and its text. */
    val s = 8.dp

    /** Between parts of a form or page, and the side of the list on Today. */
    val m = 12.dp

    /** The side of every other page, and inside cards at the left. */
    val l = 16.dp

    /** Around a whole page that is empty or failed. */
    val xl = 24.dp
}

internal object Corners {
    val label = RoundedCornerShape(10.dp)
    val field = RoundedCornerShape(14.dp)
    val button = RoundedCornerShape(16.dp)
    val card = RoundedCornerShape(20.dp)
    val dialog = RoundedCornerShape(28.dp)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val logreShapes =
    Shapes(
        extraSmall = Corners.label,
        small = Corners.label,
        medium = Corners.field,
        large = Corners.card,
        extraLarge = Corners.dialog,
        largeIncreased = Corners.card,
        extraLargeIncreased = Corners.dialog,
        extraExtraLarge = Corners.dialog,
    )
