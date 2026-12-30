package logre.app

import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

private const val STILL_MILLIS = 500L
private const val LIMIT = 10_000L

/**
 * For what moves with the keyboard, such as the button at the bottom of a form, or when something above it goes away. A
 * click goes to where it was when the test looked, and the test rule waits for neither.
 */
fun ComposeTestRule.clickWhenStill(matcher: SemanticsMatcher) = clickWhenStill { onNode(matcher) }

/** The same for what lies in what scrolls. The keyboard can cover it after the test has scrolled to it. */
fun ComposeTestRule.scrollAndClickWhenStill(matcher: SemanticsMatcher) =
    clickWhenStill { onNode(matcher).performScrollTo() }

private fun ComposeTestRule.clickWhenStill(node: () -> SemanticsNodeInteraction) {
    var place: Rect? = null
    var since = 0L
    waitUntil(LIMIT) {
        val now = node().fetchSemanticsNode().boundsInWindow
        if (now != place) since = SystemClock.uptimeMillis()
        place = now
        SystemClock.uptimeMillis() - since >= STILL_MILLIS
    }
    node().performClick()
}
