package logre.domain.dog

import logre.domain.food.TOLD_FOR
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

private const val MOST_NOTED = 5

/**
 * The change as it is stored. A change that leaves the weight in use as it was keeps what is noted already, so that the
 * household is still told about the one that didn't.
 */
fun WeightChange.stored(
    by: String,
    at: Instant,
): WeightChange {
    val isMoved = usedBefore?.grams != usedAfter?.grams
    val move = UsedBefore(usedBefore?.grams, by, at)

    fun Weight.stamped(old: Weight?): Weight {
        val noted = old?.usedBefore.orEmpty()
        return copy(
            createdAt = old?.createdAt ?: at,
            changedAt = at,
            changedBy = by,
            decidedAt = if (decision == old?.decision) decidedAt else at.takeIf { decision != null },
            usedBefore =
                if (isMoved) noted.filter { it.at > at - TOLD_FOR }.firstAndLatest() + move else noted,
        )
    }
    return copy(after = after.stamped(before), confirm = confirm?.decided(true)?.stamped(confirm))
}

/** Leaves room for one more. The first says what the food was before all of them. */
private fun List<UsedBefore>.firstAndLatest() = if (size < MOST_NOTED) this else take(1) + takeLast(MOST_NOTED - 2)

/** The record once the [change] has been stored. */
fun DogRecord.with(change: WeightChange): DogRecord {
    val changed = listOfNotNull(change.confirm?.decided(true), change.after).associateBy { it.id }
    val new = listOf(change.after).filter { change.before == null }
    return copy(weights = weights.map { changed[it.id] ?: it } + new)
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

/**
 * Changes only what the person changed from what they were [shown], so that a newer correction is not undone. What
 * they see of an own correction that was never saved is stored too.
 */
fun Weight.corrected(
    shown: Weight,
    grams: Int,
    measuredAt: Instant,
    under: Set<Versioned> = emptySet(),
): Weight {
    val keepsGrams = grams == shown.grams && !isBackFrom(shown, under) { it.grams }
    val keepsTime = measuredAt == shown.measuredAt && !isBackFrom(shown, under) { it.measuredAt }
    return copy(
        grams = if (keepsGrams) this.grams else grams,
        measuredAt = if (keepsTime) this.measuredAt else measuredAt,
    )
}

/** The same from what is typed. Null when that is no weight. [now] is only used for a weight that is moved to today. */
fun Weight.corrected(
    draft: WeightDraft,
    shown: Weight,
    under: Set<Versioned>,
    now: Instant,
    householdZone: ZoneId,
): Weight? {
    val typed = measuredAt(draft.date, now, householdZone, shown.measuredAt)
    val isMovedAlready = typed != shown.measuredAt && day(householdZone) == draft.date
    return corrected(shown, parseWeight(draft.kilos) ?: return null, if (isMovedAlready) measuredAt else typed, under)
}

/** What a person sees of a weight. The time of day is never shown. */
internal fun shownParts(householdZone: ZoneId): List<(Weight) -> Any?> =
    listOf({ it.grams }, { it.day(householdZone) }, { it.use }, { it.deleted })

fun Weight.saysTheSameAs(
    other: Weight,
    householdZone: ZoneId,
): Boolean = shownParts(householdZone).all { it(this) == it(other) }

/** A person must be told before this is saved over what the weight is [now], unless they have [seen] it. */
fun WeightDraft.wouldReplaceUnseen(
    shown: Weight,
    seen: Weight,
    now: Weight,
    householdZone: ZoneId,
): Boolean {
    val isTold = listOf(shown, seen).any { now.saysTheSameAs(it, householdZone) }
    val isTheSame = parseWeight(kilos) == now.grams && date == now.day(householdZone)
    return !isTold && !(isTheSame && now.use != false && !now.deleted)
}

/** Whether saving [draft] would replace something in this weight that is no longer as it was [shown]. */
fun Weight.isReplacedBy(
    draft: WeightDraft,
    shown: Weight,
    under: Set<Versioned>,
    householdZone: ZoneId,
): Boolean {
    val after = corrected(draft, shown, under, measuredAt, householdZone) ?: return grams != shown.grams
    return shownParts(householdZone).any { it(this) != it(shown) && it(this) != it(after) }
}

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
) : Draft {
    override val entered get() = copy(kilos = kilos.trim())
}

enum class WeightField { KILOS, DATE }

fun WeightDraft.problems(
    birthDate: LocalDate?,
    today: LocalDate,
): Set<WeightField> =
    buildSet {
        if (parseWeight(kilos) == null) add(WeightField.KILOS)
        if (date > today || (birthDate != null && date < birthDate)) add(WeightField.DATE)
    }
