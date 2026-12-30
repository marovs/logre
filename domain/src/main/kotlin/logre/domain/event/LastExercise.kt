package logre.domain.event

import java.io.Serializable
import java.time.Instant

/** What the logs say about when the dog was last active. */
data class LastExercise(
    /** Counted from its end, when somebody has said when that was. */
    val exercise: TimedEvent? = null,
    /** A start or an end that hasn't come. Either that is wrong or the clock on this phone, so nothing is certain. */
    val ahead: Instant? = null,
) : Serializable

/** Leaves out every other type of event. */
fun List<Event>.exercises(): List<Event> = filter { it.details is Exercise }

fun List<Event>.lastExercise(now: Instant): LastExercise {
    val exercises = exercises()
    val last = exercises.lastOverFirst().find { !it.deleted && !it.isAhead(now) }
    return LastExercise(last?.timed(now), exercises.timeAhead(now))
}
