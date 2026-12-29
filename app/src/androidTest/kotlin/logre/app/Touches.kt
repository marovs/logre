package logre.app

import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick

private const val STILL_MILLIS = 500L
private const val LIMIT = 10_000L

/**
 * For a button that moves with the keyboard, such as the one at the bottom of a form. A click goes to where the button
 * was when the test looked, and the test rule doesn't wait for the keyboard.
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
