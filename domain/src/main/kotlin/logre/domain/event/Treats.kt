package logre.domain.event

import logre.domain.food.DayPlan
import logre.domain.food.Food
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

private const val SUGGESTED = 4

/** Leaves out every other type of event. */
fun List<Event>.treats(): List<Event> = filter { it.details is Treat }

/** What the dog has got besides the meals in a day, and what was set aside for it. Only for showing. */
data class TreatsOfDay(
    val kcal: Int,
    /** Null when nothing is set aside, or when no amount is calculated. */
    val setAsideKcal: Int?,
) : Serializable {
    val isMoreThanSetAside: Boolean get() = setAsideKcal != null && kcal > setAsideKcal
}

fun List<Event>.treatsOf(
    date: LocalDate,
    householdZone: ZoneId,
    plan: DayPlan,
): TreatsOfDay {
    val given = filter { !it.deleted && it.startedAt.atZone(householdZone).toLocalDate() == date }
    val setAside = (plan as? DayPlan.Calculated)?.treatKcal?.takeIf { it > 0 }
    return TreatsOfDay(given.sumOf { (it.details as? Treat)?.kcal ?: 0 }, setAside?.roundToInt())
}

/** The newest of each, so that the same can be logged again with one tap. The dog's own foods as they are now. */
fun List<Event>.treatsToRepeat(foods: List<Food>): List<Treat> =
    filter { !it.deleted }
        .sortedWith(compareByDescending<Event> { it.startedAt }.thenBy { it.id })
        .mapNotNull { it.details as? Treat }
        .map { it.food?.treat(foods) ?: it }
        .distinct()
        .take(SUGGESTED)
