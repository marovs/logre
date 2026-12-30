package logre.domain.dog

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val VALID_GRAMS = 50..120_000

data class Weight(
    val id: String,
    val grams: Int,
    val measuredAt: Instant,
    val createdAt: Instant,
    val decision: WeightDecision? = null,
    val deleted: Boolean = false,
    val changedAt: Instant = createdAt,
    val changedBy: String? = null,
    /** When [decision] was made. */
    val decidedAt: Instant? = null,
    /** The latest changes of this weight that gave another weight in use. Null when nobody noted it. Never decides the food. */
    val usedBefore: List<UsedBefore>? = null,
) : Versioned {
    init {
        require(grams in VALID_GRAMS) { "Invalid weight: $grams g" }
    }

    override val version get() = Version(id, changedAt, changedBy)

    val use: Boolean? get() = decision?.takeIf { it.grams == grams }?.use
}

fun Weight.day(zone: ZoneId): LocalDate = measuredAt.atZone(zone).toLocalDate()

/** What was in use when [by] changed a weight, as their phone knew it. No [grams] means that no weight was. */
data class UsedBefore(
    val grams: Int?,
    val by: String?,
    val at: Instant,
) : Serializable {
    init {
        require(grams == null || grams in VALID_GRAMS) { "Invalid weight: $grams g" }
    }
}

data class WeightDecision(
    val use: Boolean,
    val grams: Int,
) : Serializable

enum class WeightOutcome(
    val needsDecision: Boolean,
) {
    ACCEPTED(false),
    REFUSED(false),
    HELD_ENTERED_LATE(false),
    HELD_SLIGHTLY_LOWER(false),
    HELD_LOWER(true),
    HELD_UNUSUAL_GAIN(true),
    HELD_UNEXPECTED_FIRST(true),
}

data class ReviewedWeight(
    val weight: Weight,
    val outcome: WeightOutcome,
) : Serializable

data class WeightReview(
    val inUse: Weight?,
    val weights: List<ReviewedWeight>,
) : Serializable

private const val UNUSUAL_POINTS = 15.0
private const val LOSS_TO_ASK_ABOUT_PERCENT = 2

fun reviewWeights(
    weights: List<Weight>,
    birthDate: LocalDate,
    adultWeight: AdultWeight,
    lifeStage: LifeStage,
    householdZone: ZoneId,
): WeightReview {
    val current = weights.filterNot { it.deleted }.sortedWith(compareBy({ it.measuredAt }, { it.createdAt }, { it.id }))

    fun Weight.age() = ageInWeeks(birthDate, measuredAt.atZone(householdZone).toLocalDate())

    fun Weight.enteredLate() = current.any { it.use != false && it.measuredAt > measuredAt && it.createdAt < createdAt }

    fun fitsGrowth(weight: Weight): Boolean {
        val area = growthArea(adultWeight, weight.age())
        val margin = UNUSUAL_POINTS / 100
        return weight.grams >= area.start - margin * adultWeight.lowGrams &&
            weight.grams <= area.endInclusive + margin * adultWeight.highGrams
    }

    fun gainIsUnusual(
        from: Weight,
        to: Weight,
    ): Boolean {
        val adult = adultWeight.middleGrams
        val gained = (to.grams - from.grams) / adult * 100
        val expected = expectedPercentOfAdult(adult, to.age()) - expectedPercentOfAdult(adult, from.age())
        return gained > 0 && gained - expected > UNUSUAL_POINTS
    }

    fun outcome(
        weight: Weight,
        inUse: Weight?,
    ): WeightOutcome =
        when {
            weight.use == true -> WeightOutcome.ACCEPTED
            weight.use == false -> WeightOutcome.REFUSED
            weight.enteredLate() -> WeightOutcome.HELD_ENTERED_LATE
            inUse == null -> if (fitsGrowth(weight)) WeightOutcome.ACCEPTED else WeightOutcome.HELD_UNEXPECTED_FIRST
            lifeStage == LifeStage.Puppy && weight.grams < inUse.grams ->
                if ((inUse.grams - weight.grams) * 100L > inUse.grams.toLong() * LOSS_TO_ASK_ABOUT_PERCENT) {
                    WeightOutcome.HELD_LOWER
                } else {
                    WeightOutcome.HELD_SLIGHTLY_LOWER
                }
            gainIsUnusual(inUse, weight) -> WeightOutcome.HELD_UNUSUAL_GAIN
            else -> WeightOutcome.ACCEPTED
        }

    var inUse: Weight? = null
    val reviewed =
        current.map { weight ->
            val outcome = outcome(weight, inUse)
            if (outcome == WeightOutcome.ACCEPTED) inUse = weight
            ReviewedWeight(weight, outcome)
        }
    return WeightReview(inUse, reviewed)
}

data class WeightToConfirm(
    val weight: Weight,
    val shouldAsk: Boolean,
)

fun weightToConfirm(
    before: List<Weight>,
    after: List<Weight>,
    birthDate: LocalDate,
    adultWeight: AdultWeight,
    lifeStage: LifeStage,
    householdZone: ZoneId,
): WeightToConfirm? {
    if (lifeStage != LifeStage.Puppy) return null

    fun review(weights: List<Weight>) = reviewWeights(weights, birthDate, adultWeight, lifeStage, householdZone)

    fun Weight?.isAtLeast(other: Weight) = this != null && grams >= other.grams

    val used = review(before).inUse ?: return null
    val reviewed = review(after)
    val next = reviewed.inUse
    if (next.isAtLeast(used)) return null

    val approvedNow = next?.use == true && before.find { it.id == next.id }?.use != true
    if (approvedNow) return null

    val confirmed = used.copy(decision = WeightDecision(use = true, grams = used.grams))
    val withConfirmed = after.map { if (it == used) confirmed else it }
    if (!review(withConfirmed).inUse.isAtLeast(used)) return null

    return WeightToConfirm(used, shouldAsk = reviewed.weights.any { it.weight == used && it.outcome.needsDecision })
}
