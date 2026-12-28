package logre.domain

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

const val APPETITE_DAYS = 5L
private const val FEWEST_POOR_DAYS = 3
private const val CLEARLY_LESS_PERCENT = 10
private const val TOO_MUCH_LESS_PERCENT = 30
private const val COMPARABLE_PLAN_PERCENT = 10

/** The dog has eaten clearly less than planned for several days. Nothing changes until a person says so. */
data class PoorAppetite(
    val poorDays: Int,
    val countedDays: Int,
    /** Of what was planned on the counted days. */
    val eatenPercent: Int,
    val amount: Amount,
    /** Null when the dog should see a vet, or be weighed again, before anybody feeds it less. */
    val proposed: Amount?,
) : Serializable

private class DayEaten(
    val plannedKcal: Double,
    val eatenKcal: Double,
) {
    val isPoor get() = lessPercent(plannedKcal, eatenKcal) >= CLEARLY_LESS_PERCENT
}

private fun lessPercent(
    planned: Double,
    eaten: Double,
) = (100 - 100 * eaten / planned).roundToInt()

/**
 * Looks at the last days before today, and only at those after the plan was last changed by a person. Otherwise food
 * that was already lowered would be lowered again for the same leftovers.
 */
fun DogRecord.poorAppetite(
    logged: List<Meal>,
    today: LocalDate,
): PoorAppetite? {
    val plan = plan(today) as? DayPlan.Calculated ?: return null
    val changed = planChangedAt()?.atZone(householdZone)?.toLocalDate() ?: return null
    val days =
        (1..APPETITE_DAYS)
            .map { today.minusDays(it) }
            .filter { it > changed }
            .mapNotNull { date -> eatenOn(logged.filter { it.key.date == date }, plan.dailyKcal) }
    val poorDays = days.count { it.isPoor }
    val planned = days.sumOf { it.plannedKcal }
    val eaten = days.sumOf { it.eatenKcal }
    if (poorDays < FEWEST_POOR_DAYS || lessPercent(planned, eaten) < CLEARLY_LESS_PERCENT) return null
    return PoorAppetite(
        poorDays = poorDays,
        countedDays = days.size,
        eatenPercent = 100 - lessPercent(planned, eaten),
        amount = amount,
        proposed = amount.times(eaten / planned)?.takeIf { mayPropose(it, plan, today, lessPercent(planned, eaten)) },
    )
}

/** When a person last changed what the plan is made of. A weight isn't counted, because it is no choice. */
private fun DogRecord.planChangedAt(): Instant? {
    val choices = settings.filter { it.value !is AdultWeight && it.value !is MealSlots }.map { it.updatedAt }
    return (choices + foods.filter { uses(it.id) }.map { it.updatedAt }).maxOrNull()
}

/** Null unless meals that are certain make up at least half of the day. */
private fun eatenOn(
    meals: List<Meal>,
    dailyKcal: Double,
): DayEaten? {
    val certain =
        meals.mapNotNull { meal ->
            (meal.status as? MealStatus.Logged)?.entry?.takeIf { it.state == MealEntry.State.GIVEN }?.eaten(dailyKcal)
        }
    val planned = certain.sumOf { it.plannedKcal }
    return DayEaten(planned, certain.sumOf { it.eatenKcal }).takeIf { planned > 0 && planned * 2 >= dailyKcal }
}

/** Null when the amounts aren't known, or when the plan was so different that it says nothing about today's. */
private fun MealEntry.eaten(dailyKcal: Double): DayEaten? {
    val plan = planned ?: return null
    if (abs(plan.dailyKcal - dailyKcal) * 100 > dailyKcal * COMPARABLE_PLAN_PERCENT) return null
    val plannedKcal = plan.foods.kcal()
    val givenKcal = foods.kcal()
    if (plannedKcal <= 0 || givenKcal <= 0) return null
    return DayEaten(plannedKcal, eatenPercent?.let { givenKcal * it / 100 } ?: maxOf(plannedKcal, givenKcal))
}

private fun List<ServedFood>.kcal() = sumOf { it.grams * it.kcalPerKg / 1000.0 }

private fun Amount.times(factor: Double): Amount? =
    when (this) {
        is Amount.Calculated ->
            ((100 + percent) * factor - 100).roundToInt().takeIf { it in -90..<percent }?.let { Amount.Calculated(it) }
        is Amount.Pinned ->
            (dailyKcal * factor).roundToInt().takeIf { it in 1..<dailyKcal }?.let { Amount.Pinned(it) }
    }

private fun DogRecord.mayPropose(
    proposed: Amount,
    plan: DayPlan.Calculated,
    today: LocalDate,
    lessPercent: Int,
): Boolean {
    val isBehind = lifeStage == LifeStage.Puppy && growthNow?.position == Growth.Position.BELOW
    return lessPercent <= TOO_MUCH_LESS_PERCENT &&
        !proposed.isUnusual(plan.estimate) &&
        !isBehind &&
        plan.weights?.question == null &&
        with(proposed).plan(today) is DayPlan.Calculated
}

private val DogRecord.growthNow: Growth? get() = review?.inUse?.let { growthAt(it) }
