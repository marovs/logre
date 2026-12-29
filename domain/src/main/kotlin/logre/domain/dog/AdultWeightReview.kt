package logre.domain.dog

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor

data class Growth(
    val weight: Weight,
    val ageWeeks: Double,
    /** Whole tens of grams, rounded outwards, so that what is shown and what is judged agree. */
    val expected: IntRange,
) {
    val position: Position
        get() =
            when {
                weight.grams < expected.first -> Position.BELOW
                weight.grams > expected.last -> Position.ABOVE
                else -> Position.WITHIN
            }

    enum class Position { BELOW, WITHIN, ABOVE }
}

/** Null for a dog that is too young for the growth curve. */
fun DogRecord.growthAt(weight: Weight): Growth? {
    val date = weight.measuredAt.atZone(householdZone).toLocalDate()
    return Growth(weight, ageInWeeks(dog.birthDate, date), expectedOn(date) ?: return null)
}

/** What a puppy of this age is expected to weigh. */
fun DogRecord.expectedOn(date: LocalDate): IntRange? {
    val age = ageInWeeks(dog.birthDate, date)
    if (age < CURVE_STARTS_WEEK) return null
    val area = growthArea(adultWeight ?: return null, age)
    return floor(area.start / 10).toInt() * 10..ceil(area.endInclusive / 10).toInt() * 10
}

/** The newest that nobody has refused, also while it isn't used. */
val DogRecord.newestWeight: Weight? get() =
    review?.weights?.lastOrNull { it.outcome != WeightOutcome.REFUSED }?.weight

enum class AdultWeightQuestion { A_MONTH_HAS_PASSED, OUTSIDE_THE_GROWTH_AREA, NEAR_THE_ADULT_WEIGHT }

private const val NEAR_ADULT_PERCENT = 90

/** When somebody last saved the range in force, also if it was the same one again. */
val DogRecord.adultWeightSavedAt: Instant? get() = settings.adultWeightInForce()?.effectiveFrom

/**
 * Why to ask whether the adult weight is still right. Saving a range, also the same one, answers every question
 * raised so far. The two about growth come back when the dog leaves the area or passes the limit again. Going from
 * above the area to below it, or the other way, also counts as leaving it.
 */
fun DogRecord.adultWeightQuestions(clock: Clock): Set<AdultWeightQuestion> {
    val adultWeight = adultWeight ?: return emptySet()
    if (lifeStage != LifeStage.Puppy) return emptySet()
    val answered = adultWeightSavedAt ?: return emptySet()

    fun Instant.day() = atZone(householdZone).toLocalDate()

    val used =
        review
            ?.weights
            .orEmpty()
            .filter { it.outcome == WeightOutcome.ACCEPTED }
            .map { it.weight }

    fun startedSinceAnswer(holds: (Weight) -> Boolean) =
        used.takeLastWhile(holds).firstOrNull()?.let { it.changedAt >= answered } == true

    return buildSet {
        if (clock.instant().day() >= answered.day().plusMonths(1)) add(AdultWeightQuestion.A_MONTH_HAS_PASSED)
        val position = used.lastOrNull()?.let { growthAt(it)?.position }
        if (position in OUTSIDE && startedSinceAnswer { growthAt(it)?.position == position }) {
            add(AdultWeightQuestion.OUTSIDE_THE_GROWTH_AREA)
        }
        if (
            startedSinceAnswer {
                it.grams * 100L > adultWeight.middleGrams * NEAR_ADULT_PERCENT &&
                    isUnderOneYear(dog.birthDate, it.measuredAt.day())
            }
        ) {
            add(AdultWeightQuestion.NEAR_THE_ADULT_WEIGHT)
        }
    }
}

private val OUTSIDE = setOf(Growth.Position.BELOW, Growth.Position.ABOVE)
