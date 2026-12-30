package logre.app

import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick

private const val STILL_MILLIS = 500L
private const val LIMIT = 10_000L

/**
 * For what moves with the keyboard, such as the button at the bottom of a form, or when something above it goes away. A
 * click goes to where it was when the test looked, and the test rule waits for neither.
 */
fun ComposeTestRule.clickWhenStill(matcher: SemanticsMatcher) {
    var place: Rect? = null
    var since = 0L
    waitUntil(LIMIT) {
        val now = onNode(matcher).fetchSemanticsNode().boundsInWindow
        if (now != place) since = SystemClock.uptimeMillis()
        place = now
        SystemClock.uptimeMillis() - since >= STILL_MILLIS
    }
    onNode(matcher).performClick()
}
