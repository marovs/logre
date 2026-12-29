package logre.domain.contact

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** By the clock that people see, which can be wrong or changed, and by the one that counts from when the phone started. */
data class Moment(
    val at: Instant,
    val sinceStart: Duration,
    /** Which start of the phone that was. Null if the phone doesn't tell. */
    val start: Int?,
) {
    operator fun minus(time: Duration) = copy(at = at - time, sinceStart = sinceStart - time)

    fun isAfter(other: Moment): Boolean = start == null || start != other.start || sinceStart > other.sinceStart

    /**
     * When this was, by the clock as it is [now]. Null when the clock has been changed in a way that nobody can work
     * out, which is never the same as a guess.
     */
    fun seenFrom(now: Moment): Instant? {
        if (start == null || start != now.start) return at.takeIf { it <= now.at - now.sinceStart }
        val age = now.sinceStart - sinceStart
        if (age.isNegative) return null
        val byNow = now.at - age
        val isMoved = Duration.between(at, byNow).abs() >= NOTICEABLE
        return if (isMoved) byNow.truncatedTo(ChronoUnit.SECONDS) else at
    }

    private companion object {
        val NOTICEABLE: Duration = Duration.ofSeconds(1)
    }
}
