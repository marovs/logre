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
    val byWeight =
        weights
            .flatMap { weight -> weight.usedBefore.orEmpty().map { it to weight } }
            .filter { (used, _) -> used.at.isRecent() }
            .groupBy({ it.first }, { it.second })
            .mapNotNull { (used, together) ->
                val weight = together.minWith(compareBy({ it.eventAt(used.at) == WeightEvent.APPROVED }, { it.id }))
                val before = using(used.grams).dayFoods(today)
                if (before == after) null else PlanChange.ByWeight(weight, used, before, after)
            }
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
 * The day's food before the first of several [changes]. Null when there is only one, or when it isn't stored what
 * something was then.
 */
fun DogRecord.foodsBefore(
    changes: List<PlanChange>,
    today: LocalDate,
): List<ServedFood>? {
    val times = changes.filter { it is PlanChange.BySetting || it is PlanChange.ByWeight }.map { it.at }
    if (times.size < 2) return null
    val first = times.min()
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
 * or when somebody has changed the weight since or would have to be asked about another one.
 */
fun DogRecord.undo(change: PlanChange.ByWeight): WeightChange? {
    val weight = weights.find { it.id == change.weight.id && it.changedAt == change.at } ?: return null
    val ways =
        when (change.event) {
            WeightEvent.NEW -> listOf(weight.copy(deleted = true))
            WeightEvent.DELETED -> listOf(weight.copy(deleted = false))
            WeightEvent.REFUSED -> listOf(weight.copy(decision = null), weight.decided(true))
            WeightEvent.APPROVED, WeightEvent.CORRECTED_OR_RESTORED -> emptyList()
        }
    return ways.firstNotNullOfOrNull { way ->
        changeWeight(way)?.takeIf { it.ask == null && it.usedAfter?.grams == change.usedBefore.grams }
    }
}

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
