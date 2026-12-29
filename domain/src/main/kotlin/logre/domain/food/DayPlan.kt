package logre.domain.food

import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.SettingsInForce
import logre.domain.dog.Weight
import logre.domain.dog.WeightReview
import logre.domain.dog.ageInWeeks
import logre.domain.dog.reviewWeights
import logre.domain.dog.settingsInForce
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

const val CALCULATOR_VERSION = 1

private const val YOUNGEST_WEEKS = 8.0

data class FeedingData(
    val birthDate: LocalDate,
    val weights: List<Weight>,
    val settings: List<Setting>,
    val foods: List<Food>,
)

enum class NotCalculatedReason {
    UNDER_EIGHT_WEEKS,
    ADULT_WEIGHT_MISSING,
    LIFE_STAGE_MISSING,
    FOOD_MIX_MISSING,
    MEAL_SLOTS_MISSING,
    WEIGHT_MISSING,
    WEIGHT_NEEDS_DECISION,
    ABOVE_ADULT_WEIGHT,
    ADULT_RANGE_TOO_WIDE,
    FOOD_MIX_INVALID,
    FOOD_MISSING,
    MEAL_SLOTS_INVALID,
    TOO_LITTLE_FOOD,
    UNREADABLE,
}

sealed interface Estimate {
    data class Calculated(
        val kcal: Double,
        val range: ClosedFloatingPointRange<Double>,
    ) : Estimate

    data class NotCalculated(
        val reasons: Set<NotCalculatedReason>,
    ) : Estimate
}

data class FoodAmount(
    val foodId: String,
    val grams: Int,
)

data class PlannedMeal(
    val slotId: String,
    val foods: List<FoodAmount>,
)

sealed interface DayPlan {
    val estimate: Estimate
    val settings: SettingsInForce
    val weights: WeightReview?

    data class Calculated(
        val dailyKcal: Double,
        val treatKcal: Double,
        val foods: List<FoodAmount>,
        val meals: List<PlannedMeal>,
        override val estimate: Estimate,
        override val settings: SettingsInForce,
        override val weights: WeightReview?,
    ) : DayPlan

    data class NotCalculated(
        val reasons: Set<NotCalculatedReason>,
        override val estimate: Estimate,
        override val settings: SettingsInForce,
        override val weights: WeightReview?,
    ) : DayPlan
}

fun planDay(
    data: FeedingData,
    date: LocalDate,
    householdZone: ZoneId,
): DayPlan {
    val settings = settingsInForce(data.settings, date, householdZone)
    val weights =
        if (settings.adultWeight != null && settings.lifeStage != null) {
            reviewWeights(data.weights, data.birthDate, settings.adultWeight, settings.lifeStage, householdZone)
        } else {
            null
        }
    val estimate = estimate(settings, weights, ageInWeeks(data.birthDate, date))
    val foods = data.foods.filterNot { it.deleted }.associateBy { it.id }

    val dailyKcal =
        when (val amount = settings.amount) {
            is Amount.Pinned -> amount.dailyKcal.toDouble()
            is Amount.Calculated -> (estimate as? Estimate.Calculated)?.let { it.kcal * (100 + amount.percent) / 100 }
        }
    val mix = settings.foodMix
    val slots = settings.mealSlots
    val shares = mix?.takeIf { it.isValid }?.percentPerFood(date).orEmpty()

    val reasons =
        buildSet {
            if (dailyKcal == null) addAll((estimate as Estimate.NotCalculated).reasons)
            if (mix == null) add(NotCalculatedReason.FOOD_MIX_MISSING)
            if (mix?.isValid == false) add(NotCalculatedReason.FOOD_MIX_INVALID)
            if (!foods.keys.containsAll(shares.keys)) add(NotCalculatedReason.FOOD_MISSING)
            if (slots == null) add(NotCalculatedReason.MEAL_SLOTS_MISSING)
            if (slots?.isValid == false) add(NotCalculatedReason.MEAL_SLOTS_INVALID)
        }
    if (reasons.isNotEmpty() || dailyKcal == null || slots == null) {
        return DayPlan.NotCalculated(reasons, estimate, settings, weights)
    }

    val treatKcal = dailyKcal * settings.treatShare.percent / 100
    val perDay =
        shares.map { (foodId, percent) ->
            val kcal = (dailyKcal - treatKcal) * percent / 100
            FoodAmount(foodId, foodGrams(kcal, foods.getValue(foodId).kcalPerKg).roundToInt())
        }
    val perMeal = perDay.map { food -> splitGrams(food.grams, slots.slots.map { it.percent }) }
    val meals =
        slots.slots.mapIndexed { slot, meal ->
            PlannedMeal(meal.slotId, perDay.mapIndexed { food, day -> FoodAmount(day.foodId, perMeal[food][slot]) })
        }
    if (meals.any { meal -> meal.foods.sumOf { it.grams } == 0 }) {
        return DayPlan.NotCalculated(setOf(NotCalculatedReason.TOO_LITTLE_FOOD), estimate, settings, weights)
    }
    return DayPlan.Calculated(dailyKcal, treatKcal, perDay, meals, estimate, settings, weights)
}

private fun estimate(
    settings: SettingsInForce,
    weights: WeightReview?,
    ageWeeks: Double,
): Estimate {
    val adultWeight = settings.adultWeight
    val lifeStage = settings.lifeStage
    val missing =
        buildSet {
            if (ageWeeks < YOUNGEST_WEEKS) add(NotCalculatedReason.UNDER_EIGHT_WEEKS)
            if (adultWeight == null) add(NotCalculatedReason.ADULT_WEIGHT_MISSING)
            if (lifeStage == null) add(NotCalculatedReason.LIFE_STAGE_MISSING)
        }
    if (missing.isNotEmpty() || adultWeight == null || lifeStage == null) return Estimate.NotCalculated(missing)

    return when (lifeStage) {
        is LifeStage.Adult -> {
            val kcal = adultKcal(lifeStage.targetGrams, lifeStage.activity)
            Estimate.Calculated(kcal, kcal..kcal)
        }
        LifeStage.Puppy -> puppyEstimate(adultWeight, weights)
    }
}

private fun puppyEstimate(
    adultWeight: AdultWeight,
    weights: WeightReview?,
): Estimate {
    val grams = weights?.inUse?.grams
    if (grams == null) {
        val undecided = weights?.weights.orEmpty().any { it.outcome.needsDecision }
        return notCalculated(
            if (undecided) NotCalculatedReason.WEIGHT_NEEDS_DECISION else NotCalculatedReason.WEIGHT_MISSING,
        )
    }
    if (grams > adultWeight.highGrams) return notCalculated(NotCalculatedReason.ABOVE_ADULT_WEIGHT)

    val kcal = puppyKcal(grams, adultWeight.middleGrams)
    val lowestAdult = adultKcal(grams, Activity.LOW)
    if (kcal < lowestAdult) return notCalculated(NotCalculatedReason.ADULT_RANGE_TOO_WIDE)

    val lowest = puppyKcal(grams, adultWeight.lowGrams.toDouble()).coerceAtLeast(lowestAdult)
    return Estimate.Calculated(kcal, lowest..puppyKcal(grams, adultWeight.highGrams.toDouble()))
}

private fun notCalculated(reason: NotCalculatedReason) = Estimate.NotCalculated(setOf(reason))

internal fun splitGrams(
    total: Int,
    percents: List<Int>,
): List<Int> {
    val rounded = percents.map { total * it / 100 }.toMutableList()
    val byRemainder = percents.indices.sortedByDescending { total * percents[it] % 100 }
    for (slot in byRemainder.take(total - rounded.sum())) rounded[slot]++
    return rounded
}
