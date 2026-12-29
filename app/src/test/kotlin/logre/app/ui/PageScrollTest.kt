package logre.app.ui

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A page that moves by itself puts another button under the finger, and scrolling is no movement for the tap guard. */
@RunWith(AndroidJUnit4::class)
class PageScrollTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var isOpen by mutableStateOf(true)
    private var warns by mutableStateOf(false)
    private val tapped = mutableListOf<Int>()

    @Composable
    private fun Buttons() {
        for (button in 1..BUTTONS) {
            LogreButton("$button", { tapped += button }, Modifier.ignoresTapsForOthers())
            Spacer(Modifier.height(40.dp))
        }
    }

    private fun show(hasTitle: Boolean) =
        compose.setContent {
            LogreTheme {
                val pages = rememberSaveableStateHolder()
                if (isOpen) {
                    pages.SaveableStateProvider("page") {
                        val scroll = rememberPageScroll(warns)
                        if (hasTitle) {
                            Page("Title", scroll = scroll) { Buttons() }
                        } else {
                            PageWithContact(Modifier, scroll, line = {}) { Buttons() }
                        }
                    }
                }
            }
        }

    private fun pass(millis: Long) = SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + millis)

    private fun placeOf(button: Int) =
        compose
            .onNodeWithText("$button")
            .fetchSemanticsNode()
            .boundsInWindow.center

    private fun touch(at: Offset) {
        compose.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, at.x, at.y, 0)
                compose.activity.window.decorView
                    .dispatchTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private fun leaveScrolledDownAndComeBack(hasTitle: Boolean) {
        show(hasTitle)
        compose.onNodeWithText("$BUTTONS").performScrollTo()
        isOpen = false
        compose.waitForIdle()
        isOpen = true
        compose.waitForIdle()
        compose.onNodeWithText("$BUTTONS").assertIsDisplayed()
    }

    @Test
    fun aTapJustAfterThePageHasGoneToTheTopHitsNothing() = assertTheJumpIsGuarded(hasTitle = true)

    @Test
    fun soDoesATapOnAPageWithItsOwnTitle() = assertTheJumpIsGuarded(hasTitle = false)

    private fun assertTheJumpIsGuarded(hasTitle: Boolean) {
        leaveScrolledDownAndComeBack(hasTitle)
        pass(REACTED)
        warns = true
        compose.waitForIdle()
        compose.onNodeWithText("1").assertIsDisplayed()
        touch(placeOf(2))
        assertEquals(emptyList<Int>(), tapped)
        pass(REACTED)
        touch(placeOf(2))
        assertEquals(listOf(2), tapped)
    }

    @Test
    fun aWarningThatMovesNothingStopsNoTap() {
        show(hasTitle = true)
        pass(REACTED)
        warns = true
        compose.waitForIdle()
        touch(placeOf(2))
        assertEquals(listOf(2), tapped)
    }

    private companion object {
        const val BUTTONS = 20
        const val REACTED = 1_000L
    }
}
