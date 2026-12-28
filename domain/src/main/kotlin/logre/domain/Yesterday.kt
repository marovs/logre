package logre.domain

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

/** Leaves out meals from before anybody had chosen the day's meals, because nobody could have logged those. */
fun DogRecord.yesterdaysMeals(
    now: Instant,
    logged: List<Meal>,
): List<ShownMeal> {
    val yesterday = now.atZone(householdZone).toLocalDate().minusDays(1)
    val chosen = settings.filter { it.value is MealSlots }.minOfOrNull { it.effectiveFrom }
    return mealsOn(yesterday, logged).filter { shown ->
        shown.meal.status != MealStatus.NotLogged || (chosen != null && shown.plannedTime(householdZone) >= chosen)
    }
}

/** Earlier meals where nobody has said whether the dog was fed twice. Such a log may arrive long after the meal. */
fun DogRecord.unansweredBefore(
    today: LocalDate,
    logged: List<Meal>,
): List<ShownMeal> =
    logged
        .filter { it.key.date < today && it.status is MealStatus.LoggedBySeveral }
        .map { it.key.date }
        .distinct()
        .sortedDescending()
        .flatMap { mealsOn(it, logged) }
        .filter { it.meal.status is MealStatus.LoggedBySeveral }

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
