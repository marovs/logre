package logre.app

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced

/** The column that the guarded cards are in. Places are measured in it, so that scrolling is no movement. */
internal class CardColumn {
    var coordinates: LayoutCoordinates? = null

    /** Cards that were there when the screen opened took nobody else's place. */
    var isOpen = false
}

internal val LocalCardColumn = staticCompositionLocalOf { CardColumn() }

@Composable
internal fun rememberCardColumn(): CardColumn {
    val column = remember { CardColumn() }
    LaunchedEffect(column) {
        withFrameNanos { }
        column.isOpen = true
    }
    return column
}

internal fun Modifier.holds(column: CardColumn) = onPlaced { column.coordinates = it }

private class Place(
    private val column: CardColumn,
) {
    private var bounds: Rect? = null

    /** What has been part of this card all the time since shortly before it moved. */
    private var kept = Rect.Zero
    private var movedAt = 0L

    fun placed(card: LayoutCoordinates) {
        val coordinates = column.coordinates?.takeIf { it.isAttached } ?: return
        val now = coordinates.localBoundingBoxOf(card, clipBounds = false)
        val before = bounds
        if (now == before) return
        val time = SystemClock.uptimeMillis()
        val known =
            when {
                before == null -> if (column.isOpen) Rect.Zero else now
                time - movedAt < TIME_TO_REACT -> kept
                else -> before
            }
        kept = known.intersect(now)
        movedAt = time
        bounds = now
    }

    /** A touch may be a little older than the movement and still come after it. */
    fun isMeantForAnother(
        touched: Offset,
        at: Long,
    ): Boolean {
        val corner = bounds?.topLeft ?: return false
        return at - movedAt in -TIME_TO_REACT..TIME_TO_REACT && !kept.contains(corner + touched)
    }

    private companion object {
        const val TIME_TO_REACT = 700L
    }
}

/** Ignores a tap that comes just after this card took the place of something else, because it was meant for that. */
@Composable
internal fun Modifier.ignoresTapsForOthers(): Modifier {
    val column = LocalCardColumn.current
    val place = remember(column) { Place(column) }
    return onGloballyPositioned(place::placed).pointerInput(place) {
        awaitPointerEventScope {
            while (true) {
                for (change in awaitPointerEvent(PointerEventPass.Initial).changes) {
                    if (change.changedToDown() && place.isMeantForAnother(change.position, change.uptimeMillis)) {
                        change.consume()
                    }
                }
            }
        }
    }
}
