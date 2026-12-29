package logre.domain.event

import logre.domain.dog.ChangedBy
import logre.domain.dog.Version
import logre.domain.dog.changedBy
import logre.domain.dog.isBackFrom
import java.io.Serializable
import java.time.Instant

/** Something that happened to the dog and isn't a meal. What only one type has is in [details]. */
data class Event(
    val id: String,
    val startedAt: Instant,
    val doneBy: String,
    val details: EventDetails,
    val updatedAt: Instant,
    val updatedBy: String?,
    val note: String? = null,
    val deletedAt: Instant? = null,
) : Serializable {
    val deleted: Boolean get() = deletedAt != null

    val version get() = Version(id, updatedAt, updatedBy)
}

sealed interface EventDetails : Serializable

/** Neither [pee] nor [poop] means that the dog went out and nothing happened. */
data class Toilet(
    val pee: Boolean,
    val poop: Boolean,
    /** It happened inside. */
    val accident: Boolean = false,
    val stool: Stool? = null,
) : EventDetails

enum class Stool { FIRM, SOFT, LOOSE }

/** What a person can see and correct, each on its own. */
private fun Event.parts(): List<Any?> = listOf(startedAt, doneBy, note) + details.parts()

private fun EventDetails.parts(): List<Any?> =
    when (this) {
        is Toilet -> listOf(happened, accident, stool)
    }

/** Leaves out who stored it and when. */
fun Event.saysTheSameAs(other: Event): Boolean = parts() == other.parts() && deleted == other.deleted

/** Whether to store [corrected] would replace something that is no longer as this was, instead of being added to it. */
fun Event.isReplacedBy(
    corrected: Event,
    now: Event,
): Boolean {
    val (before, mine, theirs) = listOf(this, corrected, now).map { it.parts() }
    return before.indices.any { mine[it] != before[it] && theirs[it] != before[it] }
}

/** Only for an event that is no longer as it was [shown]. */
fun Event.changedBy(
    shown: Event,
    under: Set<Version>,
    me: String,
): ChangedBy = changedBy(shown.version, version, under, me)

/** What a correction is compared with, as for the food. */
fun Event.asItCame(
    now: Event,
    under: Set<Version>,
): Event = if (now.version.isBackFrom(version, under)) now else this
