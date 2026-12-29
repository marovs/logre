package logre.app.data

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Firestore cuts times to microseconds, so a finer one would differ from itself once it is stored. Not [Clock.tick],
 * because `millis()` of a clock that ticks faster than a millisecond divides by zero on Android.
 */
class AppClock(
    private val zone: ZoneId = ZoneOffset.UTC,
) : Clock() {
    override fun instant(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)

    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = AppClock(zone)
}
