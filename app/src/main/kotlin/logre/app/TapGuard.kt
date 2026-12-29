package logre.app

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize

/** How long a person may take to notice that something has changed under their finger. */
internal val LocalMillisToReact = staticCompositionLocalOf { 700L }

/** The list that the guarded cards are in. Places are measured in it, so that scrolling is no movement. */
internal class CardList {
    var coordinates: LayoutCoordinates? = null
    var isInFront = true
        private set
    var uncoveredAt = 0L
        private set

    private var size: IntSize? = null

    private fun uncovered() {
        uncoveredAt = SystemClock.uptimeMillis()
    }

    /** Compose also tells about the same size again. */
    fun isSeenThrough(now: IntSize) {
        if (now != size) uncovered()
        size = now
    }

    /** Behind a dialog or a menu, until the phone says that it has gone. */
    fun isInFront(now: Boolean) {
        if (now != isInFront) uncovered()
        isInFront = now
    }
}

private val LocalCardList = staticCompositionLocalOf<CardList?> { null }

@Composable
internal fun GuardedCards(content: @Composable (CardList) -> Unit) {
    val cards = remember { CardList() }
    val isInFront = LocalWindowInfo.current.isWindowFocused
    SideEffect { cards.isInFront(isInFront) }
    CompositionLocalProvider(LocalCardList provides cards) { content(cards) }
}

/** On what the list is seen through. It grows when something beside it goes away. */
internal fun Modifier.shows(cards: CardList) = onSizeChanged(cards::isSeenThrough)

internal fun Modifier.holds(cards: CardList) = onPlaced { cards.coordinates = it }

private class Guard(
    private val cards: CardList?,
    private var shown: Any?,
) {
    private var bounds: Rect? = null
    private var changedAt = SystemClock.uptimeMillis()

    fun shows(now: Any?) {
        if (now != shown) changedAt = SystemClock.uptimeMillis()
        shown = now
    }

    fun placed(card: LayoutCoordinates) {
        val list = cards?.coordinates?.takeIf { it.isAttached } ?: return
        val now = list.localBoundingBoxOf(card, clipBounds = false)
        if (now != bounds) changedAt = SystemClock.uptimeMillis()
        bounds = now
    }

    /** A touch may be a little older than the change and still come after it. */
    fun isTooSoon(
        at: Long,
        millisToReact: Long,
    ): Boolean {
        val last = maxOf(changedAt, cards?.uncoveredAt ?: 0)
        return at > last - 1_000 && (at < last + millisToReact || cards?.isInFront == false)
    }
}

/**
 * Ignores a tap that comes just after this has appeared, moved or changed, because it was meant for what was there
 * before. [shown] is what decides which buttons there are and what they do.
 */
@Composable
internal fun Modifier.ignoresTapsForOthers(shown: Any? = null): Modifier {
    val cards = LocalCardList.current
    val guard = remember(cards) { Guard(cards, shown) }
    SideEffect { guard.shows(shown) }
    val millisToReact by rememberUpdatedState(LocalMillisToReact.current)
    return onGloballyPositioned(guard::placed).pointerInput(guard) {
        awaitPointerEventScope {
            while (true) {
                for (change in awaitPointerEvent(PointerEventPass.Initial).changes) {
                    if (change.changedToDown() && guard.isTooSoon(change.uptimeMillis, millisToReact)) change.consume()
                }
            }
        }
    }
}
