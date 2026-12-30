package logre.domain.event

import logre.domain.dog.ChangedBy
import logre.domain.dog.Version
import logre.domain.dog.Versioned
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
    /** Only for [Sleep] and [Exercise]. Null means that the dog still sleeps, or that nobody said when it was over. */
    val endedAt: Instant? = null,
) : Versioned {
    val deleted: Boolean get() = deletedAt != null

    /** The newest that it tells about. Until the server has answered, a corrected start can be later than the end. */
    val lastMoment: Instant get() = maxOf(startedAt, endedAt ?: startedAt)

    override val version get() = Version(id, updatedAt, updatedBy)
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

/**
 * Two corrections can meet, one that nothing happened and one that it was an accident. What happened then counts, so
 * that every phone shows the same.
 */
fun Toilet.possible() = copy(accident = accident && (pee || poop), stool = stool.takeIf { poop })

/** Something to eat besides the meals. It never changes a meal, and is never when the dog was last fed. */
data class Treat(
    val name: String,
    /** In all of what the dog got. */
    val kcal: Int,
    /** Some of the dog's own food. */
    val food: TreatFood? = null,
) : EventDetails {
    init {
        require(name.isNotBlank() && kcal in TREAT_KCAL) { "Invalid treat: $kcal kcal" }
    }
}

data class TreatFood(
    val foodId: String,
    val grams: Int,
) : Serializable {
    init {
        require(grams in TREAT_GRAMS) { "Invalid grams: $grams" }
    }
}

val TREAT_KCAL = 0..5_000
val TREAT_GRAMS = 1..1_000

/** A nap, or a whole night. */
data object Sleep : EventDetails

data class Exercise(
    val kind: ExerciseKind,
) : EventDetails

enum class ExerciseKind { WALK, PLAY, TRAINING, OTHER }

val Event.canHaveEnd: Boolean get() = details is Sleep || details is Exercise

/** What happened is another answer, so the rest of the answer goes with it. */
fun EventDetails.isAnsweredAnew(after: EventDetails): Boolean =
    when (this) {
        is Toilet -> happened != (after as? Toilet)?.happened
        is Treat, is Exercise -> this != after
        is Sleep -> false
    }

enum class Stool { FIRM, SOFT, LOOSE }

/** What a person can see and correct, each on its own. */
private fun Event.parts(): List<Any?> = listOf(startedAt, endedAt, doneBy, note) + details.parts()

private fun EventDetails.parts(): List<Any?> =
    when (this) {
        is Toilet -> listOf(happened, accident, stool)
        is Treat, is Exercise, is Sleep -> listOf(this)
    }

/** Leaves out who stored it and when. */
fun Event.saysTheSameAs(other: Event): Boolean = parts() == other.parts() && deleted == other.deleted

/** Whether to store [corrected] would replace something that is no longer as this was, instead of being added to it. */
fun Event.isReplacedBy(
    corrected: Event,
    now: Event,
): Boolean {
    val (before, mine, theirs) = listOf(this, corrected, now).map { it.parts() }
    return details.isReplacedBy(corrected.details, now.details) ||
        isTimeReplacedBy(corrected, now) ||
        before.indices.any { mine[it] != before[it] && theirs[it] != before[it] }
}

/** Both have changed the answer, and one of them said that something else happened. */
private fun EventDetails.isReplacedBy(
    corrected: EventDetails,
    now: EventDetails,
) = corrected != this && now != this && (isAnsweredAnew(corrected) || isAnsweredAnew(now))

/** Whether the start from one and the end from the other would give an end before the start. */
private fun Event.isTimeReplacedBy(
    corrected: Event,
    now: Event,
): Boolean {
    val start = if (corrected.startedAt == startedAt) now.startedAt else corrected.startedAt
    val end = if (corrected.endedAt == endedAt) now.endedAt else corrected.endedAt
    return end != null && end < start
}

/** What [corrected] is compared with, so that a part of an answer is never stored on top of another answer. */
fun Event.comparedWith(
    corrected: Event,
    now: Event,
    under: Set<Versioned>,
): Event {
    val before = asItCame(now, under)
    val isWhole = before.details.isReplacedBy(corrected.details, now.details)
    val timed =
        if (before.isTimeReplacedBy(corrected, now)) {
            before.copy(startedAt = now.startedAt, endedAt = now.endedAt)
        } else {
            before
        }
    return if (isWhole) timed.copy(details = now.details) else timed
}

/** Only for an event that is no longer as it was [shown]. */
fun Event.changedBy(
    shown: Event,
    under: Set<Versioned>,
    me: String,
): ChangedBy {
    val parts = parts().indices.map { part -> { event: Event -> event.parts()[part] } }
    return changedBy(shown, this, under.filterIsInstance<Event>(), me, parts + { it.deleted })
}

/** What a correction is compared with, as for the food. */
fun Event.asItCame(
    now: Event,
    under: Set<Versioned>,
): Event {
    fun <V> came(field: (Event) -> V) = field(if (now.isBackFrom(this, under, field)) now else this)
    return copy(
        startedAt = came { it.startedAt },
        endedAt = came { it.endedAt },
        doneBy = came { it.doneBy },
        note = came { it.note },
        deletedAt = came { it.deletedAt },
        details =
            when (details) {
                is Toilet -> {
                    val (pee, poop) = came { event -> event.toilet().run { pee to poop } }
                    Toilet(pee, poop, came { it.toilet().accident }, came { it.toilet().stool })
                }
                is Treat, is Exercise, is Sleep -> came { it.details }
            },
    )
}

/** The type of an event never changes. */
private fun Event.toilet() = details as Toilet
