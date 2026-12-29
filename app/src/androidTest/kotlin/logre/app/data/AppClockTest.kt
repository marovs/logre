package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Duration
import java.time.ZoneId

/** On a phone, because the same Java call can work on a computer and not there. */
@RunWith(AndroidJUnit4::class)
class AppClockTest {
    @Test
    fun everyWayToReadTheClockWorks() {
        val oslo = ZoneId.of("Europe/Oslo")
        val clocks =
            listOf(
                AppClock(),
                AppClock().withZone(oslo),
                Clock.offset(AppClock(), Duration.ofNanos(1_000)),
            )
        for (clock in clocks) {
            assertTrue(clock.millis() - System.currentTimeMillis() in -2_000..2_000)
            assertEquals(0, clock.instant().nano % 1_000)
        }
        assertEquals(oslo, AppClock().withZone(oslo).zone)
    }
}
