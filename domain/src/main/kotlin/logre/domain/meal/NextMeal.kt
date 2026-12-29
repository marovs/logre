package logre.domain.meal

import logre.domain.dog.DogRecord
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** What a meal that nobody has logged says. It never says that the dog should be fed. */
enum class Unlogged { NOT_GIVEN_YET, NOT_LOGGED }

/** Null when something is logged, also when it can't be read. */
fun ShownMeal.unlogged(
    now: Instant,
    householdZone: ZoneId,
): Unlogged? =
    when {
        meal.status != MealStatus.NotLogged -> null
        slot != null && now < plannedTime(householdZone) -> Unlogged.NOT_GIVEN_YET
        else -> Unlogged.NOT_LOGGED
    }

/**
 * The meal of today that stands out. Only what is after everything logged can be next, and [mealsOn] puts meals that
 * are no longer in the plan last. So nothing is next on a day with such a log. Needs yesterday's logs too.
 */
fun DogRecord.nextMeal(
    now: Instant,
    logged: List<Meal>,
): ShownMeal? {
    val isYesterdayOpen =
        isNight(now, householdZone) && yesterdaysMeals(now, logged).any { it.meal.status == MealStatus.NotLogged }
    if (isYesterdayOpen) return null
    return mealsOn(now.atZone(householdZone).toLocalDate(), logged)
        .takeLastWhile { it.meal.status == MealStatus.NotLogged }
        .asReversed()
        .minByOrNull { Duration.between(it.plannedTime(householdZone), now).abs() }
}
