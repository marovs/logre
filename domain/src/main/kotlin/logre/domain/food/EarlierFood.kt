package logre.domain.food

import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.dog.foodMixAtTheEndOf
import java.time.Instant
import java.time.LocalDate

/** The food of the day with the record as it was. Null [foods] means that nothing was calculated. */
internal data class EarlierFood(
    val foods: List<ServedFood>?,
    /** False while the first settings were still being entered. */
    val isComplete: Boolean,
)

private val NEVER_ENTERED =
    setOf(
        NotCalculatedReason.ADULT_WEIGHT_MISSING,
        NotCalculatedReason.LIFE_STAGE_MISSING,
        NotCalculatedReason.FOOD_MIX_MISSING,
        NotCalculatedReason.MEAL_SLOTS_MISSING,
    )

/**
 * The plan of a day that is over. For today and later the newest food mix applies, also when the clock on the phone that
 * saved it is ahead, so use [DogRecord.plan] then.
 */
fun DogRecord.planOfPast(date: LocalDate): DayPlan {
    val mix = settings.foodMixAtTheEndOf(date, householdZone)
    return (if (mix == null) this else with(mix)).plan(date)
}

internal fun DogRecord.foodOn(date: LocalDate): EarlierFood =
    when (val plan = plan(date)) {
        is DayPlan.Calculated -> EarlierFood(served(plan.foods), isComplete = true)
        is DayPlan.NotCalculated -> EarlierFood(null, isComplete = plan.reasons.none { it in NEVER_ENTERED })
    }

/** Null when it isn't stored what something was then. */
internal fun DogRecord.foodJustBefore(
    moment: Instant,
    today: LocalDate,
    isUncertain: (Setting) -> Boolean = { it.isRestored },
): EarlierFood? {
    val corrected = foods.filter { it.updatedAt >= moment && it.isCorrected }
    val weighed = weightsJustBefore(moment, isUncertain)
    val possible =
        settings.possiblyJustBefore(moment, isUncertain).map { settings ->
            val then = copy(settings = settings)
            if (corrected.any { then.uses(it.id, today) }) return null
            val needsWeight = then.amount !is Amount.Pinned && then.lifeStage !is LifeStage.Adult
            if (needsWeight && weighed == null) return null
            (weighed ?: this).copy(settings = settings).foodOn(today)
        }
    return possible.distinct().singleOrNull()
}

/** What the dog got, with the shares that a food change had come to that day. For saying it, not for comparing. */
internal fun DogRecord.foodGotJustBefore(
    moment: Instant,
    isUncertain: (Setting) -> Boolean = { it.isRestored },
): EarlierFood? = foodJustBefore(moment, moment.atZone(householdZone).toLocalDate(), isUncertain)

internal val Food.isCorrected get() = updatedAt != createdAt

internal val Setting.isRestored get() = deletedAt == null && updatedAt != createdAt

/** Only the last time a setting was taken back or restored is stored, so before that it was the other way round. */
internal fun List<Setting>.justBefore(moment: Instant): List<Setting> =
    filter { it.createdAt < moment }.map { if (it.updatedAt < moment) it else it.undone(moment) }

/**
 * The first is the likely one. A restored setting was there for a while before it was taken back. One that is taken
 * back now was away only if it had been taken back before.
 */
internal fun List<Setting>.possiblyJustBefore(
    moment: Instant,
    isUncertain: (Setting) -> Boolean,
): List<List<Setting>> {
    val then = justBefore(moment)
    val uncertain = filter { it.createdAt < moment && moment < it.updatedAt && isUncertain(it) }
    return listOf(then) + uncertain.map { then.replacing(it) }
}

internal fun List<Setting>.replacing(setting: Setting) = map { if (it.id == setting.id) setting else it }

private fun DogRecord.weightsJustBefore(
    moment: Instant,
    isUncertain: (Setting) -> Boolean,
): DogRecord? {
    val changed = weights.filter { it.changedAt >= moment }
    if (changed.all { it.createdAt >= moment }) return copy(weights = weights - changed.toSet())
    if (changed.any { it.usedBefore == null }) return null
    val move = changed.flatMap { it.usedBefore.orEmpty() }.filter { it.at >= moment }.minByOrNull { it.at }
    if (!judgesAlike(moment, move?.at ?: changed.maxOf { it.changedAt }, isUncertain)) return null
    return if (move == null) this else using(move.grams)
}

/** Whether nothing that decides which weights to trust changed from just before [from] through [until]. */
private fun DogRecord.judgesAlike(
    from: Instant,
    until: Instant,
    isUncertain: (Setting) -> Boolean,
): Boolean {
    val changes =
        settings
            .filter { it.value is AdultWeight || it.value is LifeStage }
            .flatMap { listOf(it.createdAt, it.updatedAt) }
            .filter { it in from..until }
    return (changes.map { it.plusNanos(1) } + from)
        .flatMap { settings.possiblyJustBefore(it, isUncertain) }
        .map { copy(settings = it) }
        .distinctBy { it.adultWeight to it.lifeStage }
        .size == 1
}

/** With a weight of this many [grams] in use, or none, whatever the others are. */
internal fun DogRecord.using(grams: Int?): DogRecord {
    val only = grams?.let { Weight("", it, dog.createdAt, dog.createdAt, WeightDecision(use = true, grams = it)) }
    return copy(weights = listOfNotNull(only))
}
