package logre.domain.dog

import logre.domain.food.TOLD_FOR
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate

/** From very thin to very heavy, as in FEDIAF's scale. */
val BODY_SCORES = 1..9

private const val LONGEST_NOTE = 500

/** How somebody judged the dog's body. It isn't in [DogRecord], because it must never change the food. */
data class BodyCheck(
    val id: String,
    val score: Int,
    val checkedAt: Instant,
    val note: String? = null,
    val createdAt: Instant,
    val deleted: Boolean = false,
    val changedAt: Instant = createdAt,
    val changedBy: String? = null,
) : Versioned {
    init {
        require(score in BODY_SCORES) { "Invalid score: $score" }
    }

    override val version get() = Version(id, changedAt, changedBy)
}

/** Newest first in each list. */
data class BodyChecks(
    val latest: BodyCheck?,
    /** With those that were deleted so recently that they stay where they were. */
    val listed: List<BodyCheck>,
    val deletedEarlier: List<BodyCheck>,
) : Serializable

fun List<BodyCheck>.sorted(now: Instant): BodyChecks {
    val all =
        sortedWith(compareByDescending<BodyCheck> { it.checkedAt }.thenByDescending { it.createdAt }.thenBy { it.id })
    val (listed, deletedEarlier) = all.partition { !it.deleted || it.changedAt > now - TOLD_FOR }
    return BodyChecks(listed.find { !it.deleted }, listed, deletedEarlier)
}

data class BodyCheckDraft(
    val score: Int?,
    val date: LocalDate,
    val note: String = "",
) : Draft {
    override val entered get() = copy(note = note.trim())
}

enum class BodyCheckField { SCORE, DATE, NOTE }

fun BodyCheckDraft.problems(
    birthDate: LocalDate,
    today: LocalDate,
): Set<BodyCheckField> =
    buildSet {
        if (score !in BODY_SCORES) add(BodyCheckField.SCORE)
        if (date > today || date < birthDate) add(BodyCheckField.DATE)
        if (note.trim().length > LONGEST_NOTE) add(BodyCheckField.NOTE)
    }
