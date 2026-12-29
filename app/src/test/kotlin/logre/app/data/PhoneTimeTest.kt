package logre.app.data

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.domain.contact.ContactWatch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class PhoneTimeTest {
    private val settings = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private val time = PhoneTime(AppClock(), settings)

    @Test
    fun `the time that the phone sleeps counts`() {
        val before = time.now()
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(3))
        val after = time.now()
        assertTrue(after.sinceStart - before.sinceStart >= Duration.ofHours(3))
        assertTrue(ContactWatch("ada", before).hasSlept(after))
    }

    @Test
    fun `which start of the phone it is, is asked for each time`() {
        assertNull(time.now().start)
        for (start in 7..8) {
            assertTrue(Settings.Global.putInt(settings, Settings.Global.BOOT_COUNT, start))
            assertEquals(start, time.now().start)
        }
    }
}
