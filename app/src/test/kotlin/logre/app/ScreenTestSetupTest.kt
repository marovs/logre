package logre.app

import android.content.res.Resources
import android.graphics.Paint
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Without this setup, the other screen tests could pass without testing what they say. */
@RunWith(AndroidJUnit4::class)
class ScreenTestSetupTest {
    @Test
    fun textIsAsWideAsOnAPhone() {
        val paint = Paint().apply { textSize = 40f }
        val wide = paint.measureText("mmmmmmmmmm")
        assertTrue("$wide", wide > 200f)
        assertTrue(wide > 2 * paint.measureText("iiiiiiiiii"))
    }

    @Test
    fun theScreenIsAsLargeAsThatOfThePhoneInCi() {
        val screen = Resources.getSystem().configuration
        assertEquals(listOf(411, 914, 420), listOf(screen.screenWidthDp, screen.screenHeightDp, screen.densityDpi))
    }

    @Test
    fun thePhoneHasBeenOnForAWhile() = assertTrue(SystemClock.uptimeMillis() >= 60_000)
}
