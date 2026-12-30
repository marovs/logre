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
    val corrected = foods.filter { known(it.id, it.updatedAt) >= moment && it.isCorrected }
    val weighed = weightsJustBefore(moment, isUncertain)
    val possible =
        settings.possiblyJustBefore(moment, isUncertain, ::known).map { settings ->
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
internal fun List<Setting>.justBefore(
    moment: Instant,
    known: (String, Instant) -> Instant = { _, at -> at },
): List<Setting> =
    filter { known(it.id, it.createdAt) < moment }.map {
        if (known(it.id, it.updatedAt) < moment) it else it.undone(moment)
    }

/**
 * The first is the likely one. A restored setting was there for a while before it was taken back. One that is taken
 * back now was away only if it had been taken back before.
 */
internal fun List<Setting>.possiblyJustBefore(
    moment: Instant,
    isUncertain: (Setting) -> Boolean,
    known: (String, Instant) -> Instant,
): List<List<Setting>> {
    val then = justBefore(moment, known)
    val uncertain =
        filter { known(it.id, it.createdAt) < moment && moment < known(it.id, it.updatedAt) && isUncertain(it) }
    return listOf(then) + uncertain.map { then.replacing(it) }
}

internal fun List<Setting>.replacing(setting: Setting) = map { if (it.id == setting.id) setting else it }

private fun DogRecord.weightsJustBefore(
    moment: Instant,
    isUncertain: (Setting) -> Boolean,
): DogRecord? {
    val changed = weights.filter { known(it.id, it.changedAt) >= moment }
    if (changed.all { known(it.id, it.createdAt) >= moment }) return copy(weights = weights - changed.toSet())
    val here = cameLate.inUseBefore.filterKeys { it >= moment }.minByOrNull { it.key }
    if (here?.key == moment) return using(here.value)
    if (changed.any { it.usedBefore == null }) return null
    val moves =
        changed.flatMap { weight -> weight.usedBefore.orEmpty().map { known(weight.id, it.at) to it.grams } } +
            listOfNotNull(here?.toPair())
    val move = moves.filter { (at, _) -> at >= moment }.minByOrNull { (at, _) -> at }
    val until = move?.first ?: changed.maxOf { known(it.id, it.changedAt) }
    if (!judgesAlike(moment, until, isUncertain)) return null
    return if (move == null) this else using(move.second)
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
            .flatMap { listOf(known(it.id, it.createdAt), known(it.id, it.updatedAt)) }
            .filter { it in from..until }
    return (changes.map { it.plusNanos(1) } + from)
        .flatMap { settings.possiblyJustBefore(it, isUncertain, ::known) }
        .map { copy(settings = it) }
        .distinctBy { it.adultWeight to it.lifeStage }
        .size == 1
}

/** With a weight of this many [grams] in use, or none, whatever the others are. */
internal fun DogRecord.using(grams: Int?): DogRecord {
    val only = grams?.let { Weight("", it, dog.createdAt, dog.createdAt, WeightDecision(use = true, grams = it)) }
    return copy(weights = listOfNotNull(only))
}
