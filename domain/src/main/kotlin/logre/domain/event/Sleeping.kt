package logre.domain.event

import java.io.Serializable
import java.time.Duration
import java.time.Instant

/**
 * How long the logs alone are believed. After this somebody has probably forgotten to log, so nothing is said about how
 * the dog is now. It says nothing about how much a dog should sleep.
 */
private val BELIEVED_FOR = Duration.ofHours(12)

/** What the logs say about whether the dog is asleep. At most one of the first three has anything. */
data class SleepNow(
    /** The naps that go on, newest first. Two phones can have started one each, and nothing tells if they are the same. */
    val asleep: List<TimedEvent> = emptyList(),
    /** The newest nap without an end, when it is old or something was logged after it began. The dog may be awake. */
    val unsure: TimedEvent? = null,
    /** The nap that ended last, and how long ago. */
    val woke: TimedEvent? = null,
    /** So lately that the dog can be said to have been awake since. */
    val isAwake: Boolean = false,
    /** A start or an end that hasn't come. Either that is wrong or the clock on this phone, so nothing is certain. */
    val ahead: Instant? = null,
) : Serializable

/** Leaves out every other type of event. */
fun List<Event>.naps(): List<Event> = filter { it.details is Sleep }

/** Nobody has ended it. */
val Event.isOpenNap: Boolean get() = details is Sleep && endedAt == null && !deleted

/** Those that can be ended with one tap. One that hasn't begun has a wrong time, and must be corrected instead. */
fun List<Event>.napsToEnd(now: Instant): List<Event> =
    newestFirst().filter { it.isOpenNap && it.startedAt <= now + CLOCKS_DIFFER }

/** Works on every type of event, because a walk after a nap began tells that the nap may be over. */
fun List<Event>.sleepNow(now: Instant): SleepNow {
    val begun = filter { !it.deleted && it.startedAt <= now + CLOCKS_DIFFER }
    val (open, over) = begun.naps().newestFirst().partition { it.isOpenNap || it.isAhead(now) }
    val asleep = open.filter { it.isBelieved(now, begun) }
    val last = over.lastOverFirst().firstOrNull()?.takeIf { open.isEmpty() }
    return SleepNow(
        asleep = asleep.map { it.timed(now, since = it.startedAt) },
        unsure = open.firstOrNull()?.takeIf { asleep.isEmpty() }?.let { it.timed(now, since = it.startedAt) },
        woke = last?.timed(now),
        isAwake = last != null && last.lastMoment > now - BELIEVED_FOR,
        ahead = naps().timeAhead(now),
    )
}

/** Another open nap says nothing against it, because the dog is asleep in both. */
private fun Event.isBelieved(
    now: Instant,
    events: List<Event>,
) = startedAt > now - BELIEVED_FOR &&
    events.none { !it.isOpenNap && !it.isAhead(now) && it.lastMoment > startedAt + CLOCKS_DIFFER }

/** The start or the end that hasn't come, of the newest that has one. */
internal fun List<Event>.timeAhead(now: Instant): Instant? =
    ahead(now)?.run { if (startedAt > now + CLOCKS_DIFFER) startedAt else lastMoment }

/** One tap. Never before the start, which a phone with another clock may have logged. */
fun Event.ended(now: Instant): Event = copy(endedAt = maxOf(now, startedAt))
