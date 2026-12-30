package logre.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize

/** How long a person may take to notice that something has changed under their finger. */
internal val LocalMillisToReact = staticCompositionLocalOf { 700L }

/**
 * The list that the guarded cards are in. Places are measured in it, so that scrolling is no movement, unless it was
 * the page that moved by itself.
 */
internal class CardList(
    private val scroll: PageScroll? = null,
) {
    var coordinates: LayoutCoordinates? = null
    val changedAt get() = maxOf(uncoveredAt, scroll?.movedAt ?: 0)

    private var uncoveredAt = 0L
    private var isInFront = true
    private var refusedBehindAt: Long? = null
    private var size: IntSize? = null

    private fun uncovered() {
        uncoveredAt = SystemClock.uptimeMillis()
    }

    /** Compose also tells about the same size again. */
    fun isSeenThrough(now: IntSize) {
        if (now != size) uncovered()
        size = now
    }

    fun isInFront(now: Boolean) {
        if (now != isInFront) {
            uncovered()
            refusedBehindAt = null
        }
        isInFront = now
    }

    /**
     * A dialog that has just gone still counts as in front for a moment. Something that stays in front, such as a
     * floating window from another app, must not keep anybody from logging a meal.
     */
    fun isTooSoonBehind(
        at: Long,
        millisToReact: Long,
    ): Boolean {
        if (isInFront) return false
        val first = refusedBehindAt ?: at.also { refusedBehindAt = it }
        return at < first + millisToReact
    }
}

private val LocalCardList = staticCompositionLocalOf<CardList?> { null }

@Composable
internal fun GuardedCards(
    scroll: PageScroll? = null,
    content: @Composable (CardList) -> Unit,
) {
    val cards = remember(scroll) { CardList(scroll) }
    val isInFront = LocalWindowInfo.current.isWindowFocused
    SideEffect { cards.isInFront(isInFront) }
    CompositionLocalProvider(LocalCardList provides cards) { content(cards) }
}

/** A column that scrolls, where [ignoresTapsForOthers] also notices that something has moved. */
@Composable
internal fun GuardedColumn(
    modifier: Modifier,
    verticalArrangement: Arrangement.Vertical,
    scroll: PageScroll,
    content: @Composable ColumnScope.() -> Unit,
) = GuardedCards(scroll) { cards -> Column(modifier.holds(cards), verticalArrangement, content = content) }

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

    /** A touch may be older than the change and still come after it. Android drops those that are 10 seconds old. */
    fun isTooSoon(
        at: Long,
        millisToReact: Long,
    ): Boolean {
        val last = maxOf(changedAt, cards?.changedAt ?: 0)
        if (at <= last - OLDEST_TOUCH) return false
        return at < last + millisToReact || cards?.isTooSoonBehind(at, millisToReact) == true
    }
}

private const val OLDEST_TOUCH = 10_000L

/** For a menu or dialog, whose place can't be measured in the list. */
@Composable
internal fun InOwnWindow(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalCardList provides null, content = content)

@Composable
internal fun GuardedMenu(
    isOpen: Boolean,
    options: List<Pair<String, () -> Unit>>,
    onClose: () -> Unit,
) = InOwnWindow {
    if (isOpen) SmallMenu(isOpen, options, onClose, Modifier.ignoresTapsForOthers(options.map { it.first }))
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
    return onGloballyPositioned(guard::placed).ignoresTaps(guard, guard::isTooSoon)
}

@Composable
private fun Modifier.ignoresTaps(
    guard: Any,
    isTooSoon: (at: Long, millisToReact: Long) -> Boolean,
): Modifier {
    val millisToReact by rememberUpdatedState(LocalMillisToReact.current)
    return pointerInput(guard) {
        awaitPointerEventScope {
            while (true) {
                for (change in awaitPointerEvent(PointerEventPass.Initial).changes) {
                    if (change.changedToDown() && isTooSoon(change.uptimeMillis, millisToReact)) change.consume()
                }
            }
        }
    }
}

/** When the button at the bottom of a form last moved with the keyboard. */
internal class KeyboardMoves {
    private var bottom: Float? = null
    private var movedAt: Long? = null
    private var cameUpAt: Long? = null
    private var cameUpFrom = 0f

    fun placed(button: LayoutCoordinates) {
        val now = button.positionInWindow().y + button.size.height
        val before = bottom
        bottom = now
        if (before == null || now == before) return
        movedAt = SystemClock.uptimeMillis()
        if (now < before) {
            if (cameUpAt == null) cameUpFrom = before
            cameUpAt = movedAt
        } else if (now >= cameUpFrom) {
            cameUpAt = null
        }
    }

    fun isJustAfterMove(
        at: Long,
        millisToReact: Long,
    ) = isJustAfter(movedAt, at, millisToReact)

    fun isJustAfterComingUp(
        at: Long,
        millisToReact: Long,
    ) = isJustAfter(cameUpAt, at, millisToReact)

    private fun isJustAfter(
        last: Long?,
        at: Long,
        millisToReact: Long,
    ) = last != null && at > last - OLDEST_TOUCH && at < last + millisToReact
}

/** Null outside a form with a button that moves with the keyboard. */
internal val LocalKeyboardMoves = staticCompositionLocalOf<KeyboardMoves?> { null }

/**
 * For every part that changes something, but not for text fields. In a form, it ignores a tap just after the button at
 * the bottom has moved, because the tap may have been meant for that button.
 */
@Composable
internal fun Modifier.ignoresTapsWhenKeyboardMoves(): Modifier {
    val moves = LocalKeyboardMoves.current ?: return this
    return ignoresTaps(moves, moves::isJustAfterMove)
}

/**
 * For the button that moves. When it has come up, a tap may have been meant for what it now covers. When it has gone
 * down, a tap on it counts, or somebody could think that they had saved.
 */
@Composable
internal fun Modifier.movesWithKeyboard(moves: KeyboardMoves): Modifier =
    onGloballyPositioned(moves::placed).ignoresTaps(moves, moves::isJustAfterComingUp)
