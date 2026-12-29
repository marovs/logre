package logre.app

import android.app.Application
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Stands in for [LogreApplication], which needs Firebase. Made anew for every test. */
class ScreenTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // A phone has been on for a while. Without this, the uptime is so low that a tap counts as too early.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
    }
}
