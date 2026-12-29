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
 * measured but not placed: they can't be seen, tapped or heard.
 */
@Composable
internal fun KeepsHeight(
    alternatives: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable () -> Unit,
) = Layout(
    contents = listOf({ Measured(alternatives) }, content),
    modifier = modifier,
) { (measured, shown), constraints ->
    val loose = constraints.copy(minHeight = 0)
    val highest = measured.maxOf { it.measure(loose).height }
    val parts = shown.map { it.measure(loose) }
    val width = maxOf(constraints.minWidth, parts.maxOfOrNull { it.width } ?: 0)
    val height = maxOf(constraints.minHeight, highest, parts.maxOfOrNull { it.height } ?: 0)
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
        layout(0, parts.maxOfOrNull { it.measure(constraints).height } ?: 0) {}
    }
