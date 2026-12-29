package logre.domain.meal

import logre.domain.dog.DogRecord
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.food.DayPlan
import logre.domain.food.FoodAmount
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt

/** A meal on the day's list: what is planned, and what is logged. */
data class ShownMeal(
    val meal: Meal,
    /** Null when the meal was logged but is no longer in the plan. */
    val slot: MealSlot?,
    /** Null when nothing is calculated. Then no amount may be shown. */
    val planned: PlannedServing?,
) : Serializable {
    val name: MealName?
        get() = slot?.name ?: meal.entries.firstNotNullOfOrNull { it.planned?.slotName }
}

/** The day's meals in the order of the day, and after them those that were logged but are no longer in the plan. */
fun DogRecord.mealsOn(
    date: LocalDate,
    logged: List<Meal>,
    plan: DayPlan = plan(date),
): List<ShownMeal> {
    val ofTheDay = logged.filter { it.key.date == date }.associateBy { it.key.slotId }
    val slots =
        plan.settings.mealSlots
            ?.slots
            .orEmpty()
            .distinctBy { it.slotId }
    val inPlan =
        slots.map { slot ->
            val key = MealKey(date, slot.slotId)
            ShownMeal(ofTheDay[slot.slotId] ?: Meal(key), slot, plannedServing(plan, slot))
        }
    val others =
        (ofTheDay - slots.map { it.slotId }.toSet())
            .values
            .filter { it.status != MealStatus.NotLogged }
            .sortedWith(compareBy({ meal -> meal.entries.minOfOrNull { it.at } }, { it.key.slotId }))
    return inPlan + others.map { ShownMeal(it, slot = null, planned = null) }
}

private fun DogRecord.plannedServing(
    plan: DayPlan,
    slot: MealSlot,
): PlannedServing? {
    if (plan !is DayPlan.Calculated) return null
    val meal = plan.meals.first { it.slotId == slot.slotId }
    return PlannedServing(
        foods = served(meal.foods),
        slotName = slot.name,
        dailyKcal = plan.dailyKcal.roundToInt(),
        weightGrams = plan.weights?.inUse?.grams,
        settings =
            with(plan.settings) { listOfNotNull(adultWeight, lifeStage, amount, foodMix, mealSlots, treatShare) },
    )
}

/** The amounts with their foods' names, leaving out a food that this meal gets none of. */
fun DogRecord.served(amounts: List<FoodAmount>): List<ServedFood> =
    amounts.filter { it.grams > 0 }.map { amount ->
        val food = foods.first { it.id == amount.foodId }
        ServedFood(food.id, food.name, amount.grams, food.kcalPerKg)
    }

/** The planned meal, given in full now by the person who logs it. */
fun ShownMeal.givenAsPlanned(
    by: String,
    now: Instant,
): MealEntry =
    MealEntry(
        by = by,
        doneBy = by,
        state = MealEntry.State.GIVEN,
        at = now,
        foods = planned?.foods.orEmpty(),
        planned = planned,
    )
