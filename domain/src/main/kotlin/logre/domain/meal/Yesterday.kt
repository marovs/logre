package logre.domain.meal

import logre.domain.dog.DogRecord
import logre.domain.dog.MealSlots
import logre.domain.food.planOfPast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Until then, a meal may still belong to the evening before. */
val NIGHT_ENDS: LocalTime = LocalTime.of(4, 0)

fun isNight(
    now: Instant,
    householdZone: ZoneId,
): Boolean = now.atZone(householdZone).toLocalTime() < NIGHT_ENDS

/** Whether a meal from [date] can be given with one tap. Later than that, somebody has to say when it was. */
fun canBeGiven(
    date: LocalDate,
    now: Instant,
    householdZone: ZoneId,
): Boolean {
    val today = now.atZone(householdZone).toLocalDate()
    return date == today || (isNight(now, householdZone) && date == today.minusDays(1))
}

/** When the night after [date] ends, and with it the time when that day's meals can be given. */
internal fun nightAfter(
    date: LocalDate,
    householdZone: ZoneId,
): Instant =
    date
        .plusDays(1)
        .atTime(NIGHT_ENDS)
        .atZone(householdZone)
        .toInstant()

/** Leaves out meals from before anybody had chosen the day's meals, because nobody could have logged those. */
fun DogRecord.yesterdaysMeals(
    now: Instant,
    logged: List<Meal>,
): List<ShownMeal> {
    val yesterday = now.atZone(householdZone).toLocalDate().minusDays(1)
    val chosen = settings.filter { it.value is MealSlots }.minOfOrNull { it.effectiveFrom }
    return mealsOn(yesterday, logged, planOfPast(yesterday)).filter { shown ->
        shown.meal.status != MealStatus.NotLogged || (chosen != null && shown.plannedTime(householdZone) >= chosen)
    }
}

/** Earlier meals where nobody has said whether the dog was fed twice. Such a log may arrive long after the meal. */
fun DogRecord.unansweredBefore(
    date: LocalDate,
    logged: List<Meal>,
): List<ShownMeal> = mealsBefore(date, logged) { it is MealStatus.LoggedBySeveral }

/** Earlier meals given by several where somebody has answered, so that the answer can still be changed. */
fun DogRecord.answeredBefore(
    date: LocalDate,
    logged: List<Meal>,
): List<ShownMeal> =
    mealsBefore(date, logged) { status ->
        status is MealStatus.GivenTwice ||
            (status is MealStatus.Logged && status.others.any { it.state == MealEntry.State.GIVEN })
    }

private fun DogRecord.mealsBefore(
    date: LocalDate,
    logged: List<Meal>,
    isShown: (MealStatus) -> Boolean,
): List<ShownMeal> =
    logged
        .filter { it.key.date < date && isShown(it.status) }
        .map { it.key.date }
        .distinct()
        .sortedDescending()
        .flatMap { mealsOn(it, logged, planOfPast(it)) }
        .filter { isShown(it.meal.status) }

/** Yesterday's meal that a log of [shown] could be about instead, when it is night and nobody has logged that one. */
fun DogRecord.mayBeYesterday(
    shown: ShownMeal,
    now: Instant,
    yesterday: List<ShownMeal>,
): ShownMeal? {
    val isToday = shown.meal.key.date == now.atZone(householdZone).toLocalDate()
    if (!isToday || !isNight(now, householdZone)) return null
    return yesterday.find { it.meal.key.slotId == shown.meal.key.slotId && it.meal.status == MealStatus.NotLogged }
}
