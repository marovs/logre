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

    /** Only within one start of the phone. Which of two starts came first is not known here. */
    fun isOlderThan(other: Moment): Boolean = start != null && start == other.start && sinceStart < other.sinceStart

    /**
     * When this was, by the clock as it is [now]. Null when the clock has been changed in a way that nobody can work
     * out, which is never the same as a guess.
     */
    fun seenFrom(now: Moment): Instant? {
        if (start == null || start != now.start) return at.takeIf { it <= now.at - now.sinceStart }
        if (sinceStart > now.sinceStart) return null
        return putRight(now)?.at?.truncatedTo(ChronoUnit.SECONDS) ?: at
    }

    /** By the clock as it is [now], if that has been changed since. Only possible until the phone is started again. */
    fun putRight(now: Moment): Moment? {
        if (start == null || start != now.start || sinceStart > now.sinceStart) return null
        val byNow = now.at - (now.sinceStart - sinceStart)
        return if (Duration.between(at, byNow).abs() >= NOTICEABLE) copy(at = byNow) else null
    }

    private companion object {
        val NOTICEABLE: Duration = Duration.ofSeconds(1)
    }
}
