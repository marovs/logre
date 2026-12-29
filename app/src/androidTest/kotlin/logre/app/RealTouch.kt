package logre.app

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry

/** Events from the test rule carry its own clock, so only a real touch meets the tap guard. */
fun ComposeTestRule.touch(
    point: Offset,
    at: Long,
    vararg actions: Int = intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    for (action in actions) {
        val event = MotionEvent.obtain(at, at, action, point.x, point.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        instrumentation.sendPointerSync(event)
        event.recycle()
    }
    waitForIdle()
}
