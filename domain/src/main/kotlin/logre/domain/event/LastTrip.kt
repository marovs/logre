package logre.domain.event

import java.io.Serializable
import java.time.Duration
import java.time.Instant

/** Two phones may differ this much without anybody having made a mistake. */
internal val CLOCKS_DIFFER = Duration.ofMinutes(5)

/** As long as a deleted weight or food stays where it was. */
private val CAN_BE_RESTORED = Duration.ofDays(2)

data class TimedEvent(
    val event: Event,
    /** Whole minutes. Never less than none, although the phone that logged it may have a clock that is ahead. */
    val minutesAgo: Long,
) : Serializable

/** What the logs say about when the dog was last out, or last did something inside. */
data class LastTrip(
    val trip: TimedEvent? = null,
    /** The last one where something came, when nothing did on [trip]. */
    val withResult: TimedEvent? = null,
    /** Logged for a time that hasn't come. Either that is wrong or the clock on this phone, so nothing is certain. */
    val ahead: Event? = null,
) : Serializable

/** Leaves out every other type of event. The rest here is for trips only. */
fun List<Event>.trips(): List<Event> = filter { it.details is Toilet }

fun List<Event>.lastTrip(now: Instant): LastTrip {
    val (ahead, past) = newestFirst().filter { !it.deleted }.partition { it.isAhead(now) }
    val last = past.firstOrNull()
    return LastTrip(
        trip = last?.timed(now),
        withResult = if (last?.isEmpty() == true) past.find { !it.isEmpty() }?.timed(now) else null,
        ahead = ahead.firstOrNull(),
    )
}

internal fun Event.timed(
    now: Instant,
    since: Instant = lastMoment,
) = TimedEvent(this, Duration.between(since, now).toMinutes().coerceAtLeast(0))

internal fun Event.isAhead(now: Instant) = lastMoment > now + CLOCKS_DIFFER

/** The newest that is logged for a time that hasn't come. */
fun List<Event>.ahead(now: Instant): Event? = newestFirst().find { !it.deleted && it.isAhead(now) }

private fun Event.isEmpty() = details is Toilet && !details.pee && !details.poop && !details.accident

/** One that was deleted stays where it was as long as it can be restored there. */
fun List<Event>.recent(now: Instant): List<Event> =
    newestFirst().filter { it.deletedAt == null || it.deletedAt > now - CAN_BE_RESTORED }

/**
 * The last event, and the one that was changed last. That one may be older when somebody logs it afterwards, and must
 * be in sight so that it can be undone. So must every nap that nobody has ended.
 */
fun List<Event>.toShowFirst(): List<Event> {
    val last = lastOverFirst().find { !it.deleted }
    val changed = maxWithOrNull(compareBy({ it.updatedAt }, { it.id }))
    return newestFirst().filter { it.id == last?.id || it.id == changed?.id || it.isOpenNap }
}

internal fun List<Event>.lastOverFirst() =
    sortedWith(compareByDescending<Event> { it.lastMoment }.thenByDescending { it.startedAt }.thenBy { it.id })

internal fun List<Event>.newestFirst() = sortedWith(compareByDescending<Event> { it.startedAt }.thenBy { it.id })
