package logre.domain.event

import java.io.Serializable
import java.time.Duration
import java.time.Instant

/** Two phones may differ this much without anybody having made a mistake. */
private val CLOCKS_DIFFER = Duration.ofMinutes(5)

/** As long as a deleted weight or food stays where it was. */
private val CAN_BE_RESTORED = Duration.ofDays(2)

data class TimedTrip(
    val event: Event,
    /** Whole minutes. Never less than none, although the phone that logged it may have a clock that is ahead. */
    val minutesAgo: Long,
) : Serializable

/** What the logs say about when the dog was last out, or last did something inside. */
data class LastTrip(
    val trip: TimedTrip? = null,
    /** The last one where something came, when nothing did on [trip]. */
    val withResult: TimedTrip? = null,
    /** Logged for a time that hasn't come. Either that is wrong or the clock on this phone, so nothing is certain. */
    val ahead: Event? = null,
) : Serializable

/** Leaves out every other type of event. The rest here is for trips only. */
fun List<Event>.trips(): List<Event> = filter { it.details is Toilet }

fun List<Event>.lastTrip(now: Instant): LastTrip {
    val (ahead, past) = newestFirst().filter { !it.deleted }.partition { it.isAhead(now) }
    val last = past.firstOrNull()

    fun Event.timed() = TimedTrip(this, Duration.between(startedAt, now).toMinutes().coerceAtLeast(0))
    return LastTrip(
        trip = last?.timed(),
        withResult = if (last?.isEmpty() == true) past.find { !it.isEmpty() }?.timed() else null,
        ahead = ahead.firstOrNull(),
    )
}

private fun Event.isAhead(now: Instant) = startedAt > now + CLOCKS_DIFFER

/** The newest that is logged for a time that hasn't come. */
fun List<Event>.ahead(now: Instant): Event? = newestFirst().find { !it.deleted && it.isAhead(now) }

private fun Event.isEmpty() = details is Toilet && !details.pee && !details.poop && !details.accident

/** One that was deleted stays where it was as long as it can be restored there. */
fun List<Event>.recent(now: Instant): List<Event> =
    newestFirst().filter { it.deletedAt == null || it.deletedAt > now - CAN_BE_RESTORED }

/**
 * The last event, and the one that was changed last. That one may be older when somebody logs it afterwards, and must
 * be in sight so that it can be undone.
 */
fun List<Event>.toShowFirst(): List<Event> {
    val last = newestFirst().find { !it.deleted }
    val changed = maxWithOrNull(compareBy({ it.updatedAt }, { it.id }))
    return newestFirst().filter { it.id == last?.id || it.id == changed?.id }
}

private fun List<Event>.newestFirst() = sortedWith(compareByDescending<Event> { it.startedAt }.thenBy { it.id })
