package logre.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize

/**
 * As high as the highest of [alternatives], or as [content] when that is higher, so that nothing under it moves when
 * [content] comes, changes or goes. Give it every text that can be shown, with the real names. The alternatives are
 * measured but not placed: they can't be seen, tapped or heard. With [keepsWidth] it is also as wide as the widest.
 * With [isLimit], [content] is told that it has no more room than that, and must make itself fit.
 */
@Composable
internal fun KeepsHeight(
    alternatives: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    keepsWidth: Boolean = false,
    isLimit: Boolean = false,
    content: @Composable () -> Unit,
) = Layout(
    contents = listOf({ Measured(alternatives) }, content),
    modifier = modifier,
) { (measured, shown), constraints ->
    val loose = constraints.copy(minHeight = 0)
    val largest = measured.single().measure(loose)
    val room = if (isLimit) loose.copy(maxHeight = largest.height) else loose
    val parts = shown.map { it.measure(room) }
    val leastWidth = maxOf(constraints.minWidth, if (keepsWidth) largest.width else 0)
    val width = maxOf(leastWidth, parts.maxOfOrNull { it.width } ?: 0)
    val height = maxOf(constraints.minHeight, largest.height, parts.maxOfOrNull { it.height } ?: 0)
    layout(width, height) {
        for (part in parts) {
            val at = contentAlignment.align(IntSize(part.width, part.height), IntSize(width, height), layoutDirection)
            part.place(at)
        }
    }
}

@Composable
private fun Measured(alternatives: @Composable () -> Unit) =
    Layout(alternatives, Modifier.clearAndSetSemantics {}) { parts, constraints ->
        val sizes = parts.map { it.measure(constraints) }
        layout(sizes.maxOfOrNull { it.width } ?: 0, sizes.maxOfOrNull { it.height } ?: 0) {}
    }
