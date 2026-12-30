package logre.domain.event

import logre.domain.dog.Draft
import logre.domain.food.Food
import logre.domain.food.LONGEST_FOOD_NAME
import logre.domain.food.parseWhole
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** What a person has chosen or typed about a treat, before any of it is checked. */
data class TreatDraft(
    /** One of the dog's own foods, given by weight. Null for anything else. */
    val foodId: String?,
    val grams: String,
    val name: String,
    val kcal: String,
    override val date: LocalDate,
    override val time: LocalTime,
    override val doneBy: String,
    override val note: String,
) : Draft,
    EventDraft {
    /** What was typed before the choice changed isn't stored. */
    override val entered: TreatDraft
        get() =
            if (foodId == null) {
                copy(grams = "", name = name.trim(), kcal = kcal.trim(), note = note.trim())
            } else {
                copy(grams = grams.trim(), name = "", kcal = "", note = note.trim())
            }
}

fun EventToLog.toTreatDraft(): TreatDraft {
    val treat = before?.details as? Treat
    val food = treat?.food
    return TreatDraft(
        foodId = food?.foodId,
        grams = food?.grams?.toString().orEmpty(),
        name = treat?.name.takeIf { food == null }.orEmpty(),
        kcal =
            treat
                ?.kcal
                ?.takeIf { food == null }
                ?.toString()
                .orEmpty(),
        date = suggestedDate,
        time = suggestedTime,
        doneBy = before?.doneBy ?: by,
        note = before?.note.orEmpty(),
    )
}

enum class TreatField { NAME, KCAL, GRAMS, TIME, NOTE }

/** Null until enough is typed. An amount that nobody changed keeps its energy, also when the food was corrected since. */
fun EventToLog.treat(
    draft: TreatDraft,
    foods: List<Food>,
): Treat? {
    if (draft.foodId == null) {
        val name = draft.name.trim().takeIf { it.length in 1..LONGEST_FOOD_NAME } ?: return null
        return Treat(name, parseWhole(draft.kcal)?.takeIf { it in TREAT_KCAL } ?: return null)
    }
    val grams = parseWhole(draft.grams)?.takeIf { it in TREAT_GRAMS } ?: return null
    val given = TreatFood(draft.foodId, grams)
    (before?.details as? Treat)?.takeIf { it.food == given }?.let { return it }
    return given.treat(foods)
}

/** Worked out from the food as it is now. */
internal fun TreatFood.treat(foods: List<Food>): Treat? {
    val food = foods.find { it.id == foodId } ?: return null
    val kcal = (grams * food.kcalPerKg / 1_000.0).roundToInt()
    return if (kcal in TREAT_KCAL) Treat(food.name.take(LONGEST_FOOD_NAME), kcal, this) else null
}

fun EventToLog.problems(
    draft: TreatDraft,
    foods: List<Food>,
    now: Instant,
): Set<TreatField> =
    buildSet {
        if (draft.foodId == null) {
            if (draft.name.trim().length !in 1..LONGEST_FOOD_NAME) add(TreatField.NAME)
            if (parseWhole(draft.kcal) !in TREAT_KCAL) add(TreatField.KCAL)
        } else if (treat(draft, foods) == null) {
            add(TreatField.GRAMS)
        }
        if (isAhead(draft, now)) add(TreatField.TIME)
        if (draft.isNoteTooLong) add(TreatField.NOTE)
    }

private operator fun IntRange.contains(value: Int?) = value != null && value in first..last

/** The treat as typed, or null if something has to be corrected first. */
fun EventToLog.check(
    draft: TreatDraft,
    foods: List<Food>,
    now: Instant,
): Event? {
    val treat = treat(draft, foods) ?: return null
    return if (problems(draft, foods, now).isEmpty()) event(draft, treat, now) else null
}

/** One tap on something that the dog has got before: now, by the person who taps. */
fun EventToLog.now(
    treat: Treat,
    now: Instant,
): Event {
    val moved = copy(at = now)
    return moved.event(moved.toTreatDraft(), treat, now)
}
