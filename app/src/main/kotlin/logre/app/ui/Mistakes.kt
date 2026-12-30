package logre.app.ui

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** Where the mistakes in a form are, so that it can move to the first of them. */
internal class Mistakes {
    private val places = mutableMapOf<BringIntoViewRequester, Float>()

    fun found(
        place: BringIntoViewRequester,
        y: Float,
    ) {
        places[place] = y
    }

    fun isGone(place: BringIntoViewRequester) {
        places -= place
    }

    /** From its first line, also when there isn't room for all of it. */
    suspend fun showFirst() {
        val first = places.minByOrNull { it.value }?.key ?: return
        first.bringIntoView()
        first.bringIntoView(Rect(0f, 0f, 1f, 1f))
    }
}

/** The fields have then been drawn with what is wrong in them. */
internal suspend fun waitUntilDrawn() = repeat(2) { withFrameNanos {} }

internal val LocalMistakes = compositionLocalOf<Mistakes?> { null }

/** Tells the form that something is wrong here, when [problem] isn't null. */
@Composable
internal fun Modifier.showsMistake(problem: String?): Modifier {
    val mistakes = LocalMistakes.current
    if (problem == null || mistakes == null) return this
    val place = remember { BringIntoViewRequester() }
    DisposableEffect(mistakes, place) { onDispose { mistakes.isGone(place) } }
    return bringIntoViewRequester(place).onGloballyPositioned { mistakes.found(place, it.positionInRoot().y) }
}
