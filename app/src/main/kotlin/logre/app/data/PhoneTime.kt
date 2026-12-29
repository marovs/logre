package logre.app.data

import android.content.ContentResolver
import android.os.SystemClock
import android.provider.Settings
import logre.domain.contact.Moment
import java.time.Clock
import java.time.Duration

/** Asks each time which start of the phone it is, because Android may not have counted it yet when the app starts. */
class PhoneTime(
    private val clock: Clock,
    private val settings: ContentResolver,
) {
    fun now(): Moment {
        val start = Settings.Global.getInt(settings, Settings.Global.BOOT_COUNT, UNKNOWN)
        val sinceStart = Duration.ofNanos(SystemClock.elapsedRealtimeNanos())
        return Moment(clock.instant(), sinceStart, start.takeIf { it != UNKNOWN })
    }

    private companion object {
        const val UNKNOWN = -1
    }
}
