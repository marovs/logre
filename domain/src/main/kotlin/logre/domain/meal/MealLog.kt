package logre.domain.meal

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.food.Food
import logre.domain.food.ServedFood
import logre.domain.food.parseWhole
import java.io.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private const val MOST_GRAMS = 5_000

/** A meal that somebody logs or corrects, with what they were shown when they started. */
data class MealToLog(
    val shown: ShownMeal,
    /** Null for a new log. */
    val entry: MealEntry?,
    /** Every food the dog may have got. Those that weren't planned or given have 0 grams. */
    val foods: List<ServedFood>,
    /** The time that is suggested, or that was logged. */
    val at: Instant,
    val by: String,
    val householdZone: ZoneId,
) : Serializable

fun DogRecord.mealToLog(
    shown: ShownMeal,
    entry: MealEntry?,
    by: String,
    now: Instant,
): MealToLog {
    val planned = (entry?.planned ?: shown.planned)?.foods.orEmpty()
    val known = if (entry?.state == MealEntry.State.GIVEN) entry.foods else planned
    val more = planned.map { it.copy(grams = 0) } + foods.filterNot { it.deleted }.map { it.served(0) }
    return MealToLog(
        shown = shown,
        entry = entry,
        foods = (known + more).distinctBy { it.foodId },
        at = entry?.at ?: suggestedTime(shown, now),
        by = by,
        householdZone = householdZone,
    )
}

private fun Food.served(grams: Int) = ServedFood(id, name, grams, kcalPerKg)

/** Now, as long as it can be that day's meal. After the night it is the time of the meal. */
private fun DogRecord.suggestedTime(
    shown: ShownMeal,
    now: Instant,
): Instant = if (now < nightAfter(shown.meal.key.date, householdZone)) now else shown.plannedTime(householdZone)

internal fun ShownMeal.plannedTime(householdZone: ZoneId): Instant =
    meal.key.date
        .atTime(slot?.time ?: LocalTime.NOON)
        .atZone(householdZone)
        .toInstant()

/** What a person has typed about a meal, before any of it is checked. */
data class MealDraft(
    val state: MealEntry.State,
    val time: LocalTime,
    val doneBy: String,
    /** By food ID. Blank means none of it. */
    val grams: Map<String, String>,
) : Draft {
    override val entered get() =
        copy(grams = if (state == MealEntry.State.GIVEN) grams.mapValues { it.value.trim() } else emptyMap())
}

fun MealToLog.toDraft(): MealDraft =
    MealDraft(
        state = entry?.state ?: MealEntry.State.GIVEN,
        time = at.shownTime(householdZone),
        doneBy = entry?.doneBy ?: by,
        grams = foods.associate { it.foodId to if (it.grams > 0) it.grams.toString() else "" },
    )

private fun Instant.shownTime(zone: ZoneId) = atZone(zone).toLocalTime().truncatedTo(ChronoUnit.MINUTES)

enum class MealField { TIME, GRAMS }

fun MealToLog.problems(
    draft: MealDraft,
    now: Instant,
): Set<MealField> =
    buildSet {
        if (timeOf(draft, now) == null) add(MealField.TIME)
        if (draft.state == MealEntry.State.GIVEN && servedIn(draft) == null) add(MealField.GRAMS)
    }

/**
 * The typed time on the meal's day. Before four in the morning it is the night after, for a meal later than the
 * morning. Null when it hasn't come yet. A time that nobody changed is kept to the second.
 */
private fun MealToLog.timeOf(
    draft: MealDraft,
    now: Instant,
): Instant? {
    if (draft.time == at.shownTime(householdZone)) return at
    val day = shown.meal.key.date
    val isLateMeal = (shown.slot?.time ?: LocalTime.NOON) >= LocalTime.NOON
    val days =
        when {
            draft.time >= NIGHT_ENDS -> listOf(day)
            isLateMeal -> listOf(day.plusDays(1), day)
            else -> listOf(day, day.plusDays(1))
        }
    return days.map { it.atTime(draft.time).atZone(householdZone).toInstant() }.firstOrNull { it <= now }
}

/** Null when something isn't whole grams, or when every amount that was there has been removed. */
private fun MealToLog.servedIn(draft: MealDraft): List<ServedFood>? {
    val typed =
        foods.map { food ->
            val text = draft.grams[food.foodId].orEmpty()
            val grams = if (text.isBlank()) 0 else parseWhole(text) ?: return null
            if (grams > MOST_GRAMS) return null
            food.copy(grams = grams)
        }
    val served = typed.filter { it.grams > 0 }
    return served.takeUnless { it.isEmpty() && foods.any { food -> food.grams > 0 } }
}

/** The amounts are stored together, so a change of one replaces what somebody else has made of the others. */
fun MealToLog.changesFoods(draft: MealDraft): Boolean {
    val before = toDraft()
    return draft.state != before.state || foods.any { draft.gramsOf(it) != before.gramsOf(it) }
}

private fun MealDraft.gramsOf(food: ServedFood) = grams[food.foodId].orEmpty().trim()

/** The log as typed, or null if something has to be corrected first. */
fun MealToLog.check(
    draft: MealDraft,
    now: Instant,
): MealEntry? {
    if (problems(draft, now).isNotEmpty()) return null
    val at = timeOf(draft, now) ?: return null
    val isGiven = draft.state == MealEntry.State.GIVEN
    val served = if (isGiven) servedIn(draft) ?: return null else emptyList()
    return entry?.copy(
        state = draft.state,
        at = at,
        doneBy = draft.doneBy,
        foods = served,
        eatenPercent = entry.eatenPercent.takeIf { isGiven },
    ) ?: MealEntry(
        by = by,
        doneBy = draft.doneBy,
        state = draft.state,
        at = at,
        loggedAt = now,
        foods = served,
        planned = shown.planned,
    )
}
