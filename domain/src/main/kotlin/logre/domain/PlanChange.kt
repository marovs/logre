package logre.domain

import java.io.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

private val TOLD_FOR = Duration.ofHours(48)

/** A recent change that gave the dog other amounts, with what it takes to undo it. */
sealed interface PlanChange : Serializable {
    /** Differs for each time the same thing is changed. */
    val id: String
    val at: Instant
    val by: String?

    data class BySetting(
        val setting: Setting,
        /** The day's food as it would be without the change. */
        val before: List<ServedFood>,
        /** Null when nothing is calculated any more. */
        val after: List<ServedFood>?,
    ) : PlanChange {
        override val id get() = "${setting.id}@${setting.updatedAt.toEpochMilli()}"
        override val at get() = setting.updatedAt
        override val by get() = setting.updatedBy
    }

    data class ByWeight(
        val weight: Weight,
        val before: List<ServedFood>,
        val after: List<ServedFood>?,
    ) : PlanChange {
        override val id get() = "${weight.id}@${weight.changedAt.toEpochMilli()}"
        override val at get() = weight.changedAt
        override val by get() = weight.changedBy

        /** Otherwise it may have been in use before too, and only the difference it makes is known. */
        val isNew get() = weight.changedAt == weight.createdAt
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
        weights.filter { it.changedAt.isRecent() }.mapNotNull { weight ->
            val before = without(weight).dayFoods(today)
            before?.takeIf { it != after }?.let { PlanChange.ByWeight(weight, it, after) }
        }
    val foods =
        foods.filter { it.updatedAt.isRecent() && it.updatedAt != it.createdAt && uses(it.id) }.map {
            PlanChange.FoodCorrected(it)
        }
    return (bySetting + byWeight + foods + listOfNotNull(mealsTomorrow(today, now)))
        .sortedWith(compareByDescending<PlanChange> { it.at }.thenBy { it.id })
}

private fun DogRecord.dayFoods(date: LocalDate) = (plan(date) as? DayPlan.Calculated)?.let { served(it.foods) }

/** The setting with the change taken back: deleted if it is there, and there if it is deleted. */
fun Setting.undone(now: Instant): Setting = copy(deletedAt = if (deletedAt == null) now else null)

private fun DogRecord.without(
    setting: Setting,
    now: Instant,
) = copy(settings = settings.map { if (it.id == setting.id) it.undone(now) else it })

/** Takes the change of a weight back. Null when somebody then has to be asked about another weight. */
fun DogRecord.undo(change: PlanChange.ByWeight): WeightChange? {
    val weight = weights.find { it.id == change.weight.id } ?: return null
    return changeWeight(weight.copy(deleted = !change.weight.deleted))?.takeIf { it.ask == null }
}

private fun DogRecord.without(weight: Weight): DogRecord {
    val change = changeWeight(weight.copy(deleted = !weight.deleted)) ?: return this
    return copy(
        weights =
            weights.map {
                when (it.id) {
                    change.after.id -> change.after
                    change.confirm?.id -> it.decided(true)
                    else -> it
                }
            },
    )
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
