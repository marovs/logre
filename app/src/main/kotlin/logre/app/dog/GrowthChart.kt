package logre.app.dog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import logre.domain.dog.AdultWeight
import logre.domain.dog.growthArea
import kotlin.math.ceil

internal data class ChartPoint(
    val ageWeeks: Double,
    val grams: Int,
)

internal val CHART_WEEKS = 8..52
private val WEEK_LABELS = listOf(8, 20, 32, 44, 52)
private val STEPS_KILOS = listOf(1, 2, 5, 10, 20, 50)
private const val MOST_LINES = 5

@Composable
internal fun GrowthChart(
    adultWeight: AdultWeight,
    points: List<ChartPoint>,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val labels = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val measurer: TextMeasurer = rememberTextMeasurer()
    val areas = CHART_WEEKS.map { it to growthArea(adultWeight, it.toDouble()) }
    val highest = maxOf(areas.maxOf { it.second.endInclusive }, points.maxOfOrNull { it.grams.toDouble() } ?: 0.0)
    val step = STEPS_KILOS.first { highest / 1000 / it <= MOST_LINES }
    val top = ceil(highest / 1000 / step).toInt() * step

    Canvas(
        modifier.fillMaxWidth().height(200.dp).clearAndSetSemantics { contentDescription = description },
    ) {
        val left = measurer.measure("$top", labels).size.width + 8.dp.toPx()
        val labelHeight = measurer.measure("0", labels).size.height
        val above = labelHeight / 2f
        val bottom = size.height - labelHeight - 4.dp.toPx()
        val right = size.width - 8.dp.toPx()

        fun x(week: Double) =
            left + ((week - CHART_WEEKS.first) / (CHART_WEEKS.last - CHART_WEEKS.first)).toFloat() * (right - left)

        fun y(grams: Double) = bottom - (grams / 1000 / top).toFloat() * (bottom - above)

        for (kilos in 0..top step step) {
            val height = y(kilos * 1000.0)
            drawLine(colors.outlineVariant, Offset(left, height), Offset(right, height), 1.dp.toPx())
            val text = measurer.measure("$kilos", labels)
            drawText(text, topLeft = Offset(left - 6.dp.toPx() - text.size.width, height - text.size.height / 2f))
        }
        for (week in WEEK_LABELS) {
            val text = measurer.measure("$week", labels)
            drawText(text, topLeft = Offset(x(week.toDouble()) - text.size.width / 2f, bottom + 4.dp.toPx()))
        }

        val area = Path()
        areas.forEachIndexed { index, (week, expected) ->
            val at = Offset(x(week.toDouble()), y(expected.endInclusive))
            if (index == 0) area.moveTo(at.x, at.y) else area.lineTo(at.x, at.y)
        }
        for ((week, expected) in areas.asReversed()) area.lineTo(x(week.toDouble()), y(expected.start))
        area.close()
        drawPath(area, colors.primary.copy(alpha = 0.2f))

        for (point in points) {
            val at = Offset(x(point.ageWeeks), y(point.grams.toDouble()))
            drawCircle(colors.surfaceContainerHighest, 7.dp.toPx(), at)
            drawCircle(colors.primary, 5.dp.toPx(), at)
        }
    }
}
