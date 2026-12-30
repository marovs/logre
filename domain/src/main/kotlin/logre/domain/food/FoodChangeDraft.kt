package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import java.time.LocalDate

const val FEWEST_CHANGE_DAYS = 2
const val MOST_CHANGE_DAYS = 30
const val LATEST_CHANGE_START_DAYS = 30L

enum class FoodChangeProblem {
    ALREADY_CHANGING,
    NOT_CHANGING,
    FROM,
    TO,
    START,
    DAYS,
    CHOICE,
    FOOD_DELETED,
    NO_AMOUNTS,
}

/** A food change that somebody plans, before any of it is checked. */
data class FoodChangeDraft(
    val fromId: String?,
    val toId: String? = null,
    val startsOn: LocalDate,
    val days: String = "",
) : Draft {
    override val entered get() = copy(days = days.trim())
}

fun startOfChange(today: LocalDate): ClosedRange<LocalDate> = today..today.plusDays(LATEST_CHANGE_START_DAYS)

/** With the only food that can be replaced already chosen. */
fun DogRecord.toFoodChangeDraft(today: LocalDate): FoodChangeDraft =
    FoodChangeDraft(fromId = replaceable(today).singleOrNull()?.id, startsOn = today.plusDays(1))

/** The foods in the plan. */
fun DogRecord.replaceable(today: LocalDate): List<Food> {
    val parts = foodMix?.settledOn(today)?.parts.orEmpty()
    return available().filter { food -> parts.any { it.foodId == food.id && it.percent > 0 } }
}

fun DogRecord.replacementsFor(foodId: String?): List<Food> = available().filter { it.id != foodId }

private fun DogRecord.available() = foods.filterNot { it.deleted }.sortedWith(compareBy({ it.createdAt }, { it.id }))

fun FoodChangeDraft.problems(
    record: DogRecord,
    today: LocalDate,
): Set<FoodChangeProblem> {
    val problems =
        buildSet {
            if (record.foodMix?.changeOn(today) != null) add(FoodChangeProblem.ALREADY_CHANGING)
            if (record.replaceable(today).none { it.id == fromId }) add(FoodChangeProblem.FROM)
            if (record.replacementsFor(fromId).none { it.id == toId }) add(FoodChangeProblem.TO)
            if (startsOn !in startOfChange(today)) add(FoodChangeProblem.START)
            if (parseWhole(days) !in FEWEST_CHANGE_DAYS..MOST_CHANGE_DAYS) add(FoodChangeProblem.DAYS)
        }
    val canBeShown = problems.isNotEmpty() || !mix(record, today).lacksAmounts(record, today)
    return if (canBeShown) problems else setOf(FoodChangeProblem.NO_AMOUNTS)
}

fun FoodChangeDraft.check(
    record: DogRecord,
    today: LocalDate,
): FoodMix? = if (problems(record, today).isEmpty()) mix(record, today) else null

private fun FoodChangeDraft.mix(
    record: DogRecord,
    today: LocalDate,
): FoodMix? {
    val change = FoodChange.Running(toId ?: return null, startsOn, parseWhole(days) ?: return null)
    val mix = record.foodMix?.settledOn(today) ?: return null
    return FoodMix(mix.parts.map { if (it.foodId == fromId) FoodPart(it.foodId, it.percent, change) else it })
}

/** Nobody says yes to a change without having seen the grams of each day. */
private fun FoodMix?.lacksAmounts(
    record: DogRecord,
    today: LocalDate,
) = this == null || record.with(this).foodDayByDay(today).any { it.foods == null }

/** How many days the rest of a change takes, also after a pause. */
data class ChangeDaysDraft(
    val days: String,
) : Draft {
    override val entered get() = ChangeDaysDraft(days.trim())
}

fun DogRecord.toChangeDaysDraft(today: LocalDate) = ChangeDaysDraft(changeDaysLeft(today)?.toString().orEmpty())

fun ChangeDaysDraft.problem(
    record: DogRecord,
    today: LocalDate,
): FoodChangeProblem? {
    val mix = record.foodMix?.takeUnless { record.isChangeNearlyDone(today) }
    val step = mix?.changeOn(today)?.step
    val fewest = if (step is OngoingChange.Step.Starts) FEWEST_CHANGE_DAYS else 1
    val days = parseWhole(days)?.takeIf { it in fewest..MOST_CHANGE_DAYS }
    return when {
        step == null -> FoodChangeProblem.NOT_CHANGING
        days == null -> FoodChangeProblem.DAYS
        mix.continued(days, today).lacksAmounts(record, today) -> FoodChangeProblem.NO_AMOUNTS
        else -> null
    }
}

fun ChangeDaysDraft.check(
    record: DogRecord,
    today: LocalDate,
): FoodMix? =
    if (problem(record, today) == null) record.foodMix?.continued(parseWhole(days) ?: return null, today) else null

/** The foods of a stopped change that the dog can still get. */
fun DogRecord.canStopAt(
    at: StopAt,
    today: LocalDate,
): Boolean {
    val change = foodMix?.changeOn(today) ?: return false
    val foodId = if (at == StopAt.OLD_FOOD) change.fromId else change.toId
    return available().any { it.id == foodId }
}

/** Which of the two foods the dog gets when a change is stopped. */
data class StopChangeDraft(
    val at: StopAt? = null,
) : Draft {
    override val entered get() = this
}

/** Stopping never needs the grams, because it can be what makes them possible to calculate again. */
fun StopChangeDraft.problem(
    record: DogRecord,
    today: LocalDate,
): FoodChangeProblem? =
    when {
        record.foodMix?.changeOn(today) == null -> FoodChangeProblem.NOT_CHANGING
        at == null -> FoodChangeProblem.CHOICE
        !record.canStopAt(at, today) -> FoodChangeProblem.FOOD_DELETED
        else -> null
    }

fun StopChangeDraft.check(
    record: DogRecord,
    today: LocalDate,
): FoodMix? = if (problem(record, today) == null) at?.let { record.foodMix?.stopped(it, today) } else null
