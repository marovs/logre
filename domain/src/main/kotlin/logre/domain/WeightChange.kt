package logre.domain

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Everything that has to be stored together when one weight is logged or changed. */
data class WeightChange(
    val before: Weight?,
    val after: Weight,
    /** Gets a stored yes in the same write, so that the food does not drop. */
    val confirm: Weight? = null,
    /** Why to ask about [confirm] at once. Cannot be worked out again once the yes is stored. */
    val ask: WeightOutcome? = null,
    val usedBefore: Weight? = null,
    val usedAfter: Weight? = null,
) {
    val changesNothing: Boolean get() = before == after
}

/** Null when the weights can't be judged, because then nothing would protect the weight in use. */
fun DogRecord.changeWeight(changed: Weight): WeightChange? {
    val before = weights.find { it.id == changed.id }
    val after = if (before == null) weights + changed else weights.map { if (it.id == changed.id) changed else it }
    val reviewed = judge(after) ?: return null
    val kept =
        weightToConfirm(
            weights,
            after,
            dog.birthDate,
            adultWeight ?: return null,
            lifeStage ?: return null,
            householdZone,
        )
    val confirmed = after.map { if (it.id == kept?.weight?.id) it.decided(true) else it }
    return WeightChange(
        before = before,
        after = changed,
        confirm = kept?.weight,
        ask = kept?.takeIf { it.shouldAsk }?.let { reviewed.outcomeOf(it.weight.id) },
        usedBefore = review?.inUse,
        usedAfter = judge(confirmed)?.inUse,
    )
}

fun WeightReview.outcomeOf(weightId: String): WeightOutcome? = weights.find { it.weight.id == weightId }?.outcome

fun Weight.decided(
    use: Boolean,
    shownGrams: Int = grams,
): Weight = copy(decision = WeightDecision(use, shownGrams))

/** Changes only what the person changed from what they were [shown], so that a newer correction is not undone. */
fun Weight.corrected(
    shown: Weight,
    grams: Int,
    measuredAt: Instant,
): Weight =
    copy(
        grams = if (grams == shown.grams) this.grams else grams,
        measuredAt = if (measuredAt == shown.measuredAt) this.measuredAt else measuredAt,
    )

/** The newest weight that waits for an answer. Older ones no longer matter for the weight in use. */
val WeightReview.question: ReviewedWeight?
    get() = weights.takeLastWhile { it.weight != inUse }.lastOrNull { it.outcome.needsDecision }

/** Today means now, and an earlier day means noon. A weight that keeps its day keeps its time. */
fun measuredAt(
    date: LocalDate,
    now: Instant,
    householdZone: ZoneId,
    before: Instant? = null,
): Instant {
    fun Instant.isOnDate() = atZone(householdZone).toLocalDate() == date
    return when {
        before != null && before.isOnDate() -> before
        now.isOnDate() -> now
        else -> date.atTime(LocalTime.NOON).atZone(householdZone).toInstant()
    }
}

/** What a person has typed about a weight, before any of it is checked. */
data class WeightDraft(
    val kilos: String,
    val date: LocalDate,
) : Serializable

enum class WeightField { KILOS, DATE }

fun WeightDraft.problems(
    birthDate: LocalDate?,
    today: LocalDate,
): Set<WeightField> =
    buildSet {
        if (parseWeight(kilos) == null) add(WeightField.KILOS)
        if (date > today || (birthDate != null && date < birthDate)) add(WeightField.DATE)
    }
