package logre.domain

import java.io.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

internal val TOLD_FOR = Duration.ofHours(48)

/** A recent change that gave the dog other amounts, with what it takes to undo it. */
sealed interface PlanChange : Serializable {
    /** Differs for each time the same thing is changed. */
    val id: String
    val at: Instant
    val by: String?

    data class BySetting(
        val setting: Setting,
        /** The day's food as it would be without this change, but with the others. The dog may never have got it. */
        val before: List<ServedFood>,
        /** Null when nothing is calculated any more. */
        val after: List<ServedFood>?,
    ) : PlanChange {
        override val id get() = "${setting.id}@${setting.updatedAt.toEpochMilli()}"
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** Another weight came into use. The food is what today's settings give with each of the two. */
    data class ByWeight(
        val weight: Weight,
        val usedBefore: UsedBefore,
        /** Null when nothing can be calculated with what was used before. */
        val before: List<ServedFood>?,
        val after: List<ServedFood>?,
    ) : PlanChange {
        override val id get() = "${weight.id}@${at.toEpochMilli()}"
        override val at get() = usedBefore.at
        override val by get() = usedBefore.by
        val event: WeightEvent = weight.eventAt(at)
    }

    /** Nobody noted what was in use before, so nobody knows whether the food changed. */
    data class WeightChanged(
        val weight: Weight,
    ) : PlanChange {
        override val id get() = "${weight.id}@${weight.changedAt.toEpochMilli()}"
        override val at get() = weight.changedAt
        override val by get() = weight.changedBy
    }

    /** Other meals from tomorrow. The day's food is the same. */
    data class MealsTomorrow(
        val setting: Setting,
        val meals: MealSlots,
    ) : PlanChange {
        override val id get() = "${setting.id}@${setting.updatedAt.toEpochMilli()}"
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    /** What the food was before isn't stored, so only the person who corrected it can change it back. */
    data class FoodCorrected(
        val food: Food,
    ) : PlanChange {
        override val id get() = "${food.id}@${food.updatedAt.toEpochMilli()}"
        override val at get() = food.updatedAt
        override val by get() = food.updatedBy
    }
}

enum class WeightEvent { NEW, DELETED, APPROVED, REFUSED, CORRECTED_OR_RESTORED }

private fun Weight.eventAt(at: Instant): WeightEvent =
    when {
        at == createdAt -> WeightEvent.NEW
        at == decidedAt && use != null -> if (use == true) WeightEvent.APPROVED else WeightEvent.REFUSED
        at == changedAt && deleted -> WeightEvent.DELETED
        else -> WeightEvent.CORRECTED_OR_RESTORED
    }

/** Newest first. Worked out from the data, so that every phone tells its person, whoever made the change. */
fun DogRecord.recentChanges(
    today: LocalDate,
    now: Instant,
): List<PlanChange> {
    fun Instant.isRecent() = this > now - TOLD_FOR

    val after = dayFoods(today)
    val bySetting =
        settings.filter { it.updatedAt.isRecent() && it.value !is MealSlots }.mapNotNull { setting ->
            val before = without(setting, now).dayFoods(today)
            before?.takeIf { it != after }?.let { PlanChange.BySetting(setting, it, after) }
        }
    val byWeight = changesByWeight(today, after) { it.isRecent() }
    val unknown =
        weights
            .filter { it.usedBefore == null && it.changedAt.isRecent() && !onlyKeepsTheFood(it) }
            .map { PlanChange.WeightChanged(it) }
    val foods =
        foods.filter { it.updatedAt.isRecent() && it.updatedAt != it.createdAt && uses(it.id) }.map {
            PlanChange.FoodCorrected(it)
        }
    return (bySetting + byWeight + unknown + foods + listOfNotNull(mealsTomorrow(today, now)))
        .sortedWith(compareByDescending<PlanChange> { it.at }.thenBy { it.id })
}

/**
 * What a later change of the same weight took back is not told about again, and neither is a new weight that was
 * deleted, unless nothing else would say that the food is another than before the first of them.
 */
private fun DogRecord.changesByWeight(
    today: LocalDate,
    after: List<ServedFood>?,
    isRecent: (Instant) -> Boolean,
): List<PlanChange.ByWeight> {
    val moves = weights.flatMap { it.usedBefore.orEmpty() }.distinct().sortedBy { it.at }
    val usedAfter = moves.zip(moves.drop(1).map { it.grams } + review?.inUse?.grams).toMap()

    fun UsedBefore.isTakenBackIn(weight: Weight): Boolean {
        val own = weight.usedBefore.orEmpty().sortedBy { it.at }
        val since = own.drop(own.indexOf(this) + 1).map { usedAfter[it] }
        return own.take(own.indexOf(this) + 1).any { it.grams in since }
    }

    val recent =
        moves.filter { isRecent(it.at) }.map { used ->
            val together = weights.filter { used in it.usedBefore.orEmpty() }
            val weight = together.minWith(compareBy({ it.eventAt(used.at) == WeightEvent.APPROVED }, { it.id }))
            PlanChange.ByWeight(weight, used, using(used.grams).dayFoods(today), after)
        }
    val different = recent.filter { it.before != after }
    val told =
        different.filterNot { change ->
            val isDeletedAgain = change.event == WeightEvent.NEW && change.weight.deleted
            isDeletedAgain || change.usedBefore.isTakenBackIn(change.weight)
        }
    val isSilent = told.isEmpty() && recent.firstOrNull() in different
    return if (isSilent) different.takeLast(1) else told
}

/**
 * The day's food before the first of several [changes], and before the changes of weight just ahead of them that
 * [recentChanges] leaves out. Null when that says no more than the only change does, or when it isn't stored what
 * something was then.
 */
fun DogRecord.foodsBefore(
    changes: List<PlanChange>,
    today: LocalDate,
    now: Instant,
): List<ServedFood>? {
    val moves = changes.filter { it is PlanChange.BySetting || it is PlanChange.ByWeight }
    val firstShown = moves.minOfOrNull { it.at } ?: return null
    val shown = changes.map { it.id }.toSet()
    val lastClosed = recentChanges(today, now).filter { it.id !in shown && it.at < firstShown }.maxOfOrNull { it.at }
    val since = maxOf(now - TOLD_FOR, lastClosed ?: Instant.MIN)
    val first =
        weights
            .flatMap { it.usedBefore.orEmpty() }
            .map { it.at }
            .filter { it > since && it < firstShown }
            .minOrNull() ?: firstShown
    val before = foodsBefore(first, today)
    return when (val only = moves.singleOrNull()) {
        null -> before
        is PlanChange.ByWeight -> before.takeIf { first < firstShown && it != only.before && it != only.after }
        is PlanChange.BySetting -> before.takeIf { first < firstShown && it != only.before && it != only.after }
        else -> null
    }
}

private fun DogRecord.foodsBefore(
    first: Instant,
    today: LocalDate,
): List<ServedFood>? {
    if (foods.any { it.updatedAt >= first && it.updatedAt != it.createdAt }) return null
    val settingsThen =
        settings.filter { it.createdAt < first }.map { if (it.updatedAt < first) it else it.undone(first) }
    val then = copy(settings = settingsThen)
    val changed = weights.filter { it.changedAt >= first }
    if (changed.isEmpty()) return then.dayFoods(today)
    val isJudgedAlike = then.adultWeight == adultWeight && then.lifeStage == lifeStage
    if (!isJudgedAlike || changed.any { it.usedBefore == null }) return null
    val move = changed.flatMap { it.usedBefore.orEmpty() }.filter { it.at >= first }.minByOrNull { it.at }
    return (if (move == null) then else then.using(move.grams)).dayFoods(today)
}

/** The weight in use gets a yes together with a change of another weight, so that the food stays as it is. */
private fun DogRecord.onlyKeepsTheFood(weight: Weight): Boolean =
    weight.use == true &&
        !weight.deleted &&
        weight.decidedAt == weight.changedAt &&
        weights.any { it.id != weight.id && it.changedAt == weight.changedAt }

private fun DogRecord.dayFoods(date: LocalDate) = (plan(date) as? DayPlan.Calculated)?.let { served(it.foods) }

/** The setting with the change taken back: deleted if it is there, and there if it is deleted. */
fun Setting.undone(now: Instant): Setting = copy(deletedAt = if (deletedAt == null) now else null)

private fun DogRecord.without(
    setting: Setting,
    now: Instant,
) = copy(settings = settings.map { if (it.id == setting.id) it.undone(now) else it })

/**
 * Takes the change of a weight back. Null when that doesn't put back the weight that was in use, as the record is now,
 * or when somebody has changed the weight since or another one would need a yes.
 */
fun DogRecord.undo(change: PlanChange.ByWeight): WeightChange? {
    val weight = weights.find { it.id == change.weight.id && it.changedAt == change.at } ?: return null

    fun ifItPutsBack(changed: Weight) =
        changeWeight(changed)?.takeIf { it.confirm == null && it.usedAfter?.grams == change.usedBefore.grams }
    return when (change.event) {
        WeightEvent.NEW -> ifItPutsBack(weight.copy(deleted = true))
        WeightEvent.DELETED -> ifItPutsBack(weight.copy(deleted = false))
        WeightEvent.REFUSED ->
            ifItPutsBack(weight.copy(decision = null))
                ?: ifItPutsBack(weight.decided(true))?.takeIf {
                    it.usedAfter?.id == weight.id && othersAreAsTheyWere(weight, change.at)
                }
        WeightEvent.APPROVED, WeightEvent.CORRECTED_OR_RESTORED -> null
    }
}

/** Only the grams of the weight in use are noted, so one that was changed since may be the one that was in use. */
private fun DogRecord.othersAreAsTheyWere(
    weight: Weight,
    at: Instant,
): Boolean = weights.none { it.id != weight.id && it.createdAt < at && it.changedAt >= at }

/** With a weight of this many [grams] in use, or none, whatever the others are. */
private fun DogRecord.using(grams: Int?): DogRecord {
    val only = grams?.let { Weight("", it, dog.createdAt, dog.createdAt, WeightDecision(use = true, grams = it)) }
    return copy(weights = listOfNotNull(only))
}

private fun DogRecord.mealsTomorrow(
    today: LocalDate,
    now: Instant,
): PlanChange.MealsTomorrow? {
    if (!mealSlotsWaitUntilTomorrow(today)) return null
    val meals = savedMealSlots ?: return null
    val changed =
        settings
            .filter {
                it.value is MealSlots && it.updatedAt > now - TOLD_FOR
            }.maxByOrNull { it.updatedAt }
    return changed?.let { PlanChange.MealsTomorrow(it, meals) }
}
