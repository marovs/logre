package logre.domain.meal

import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.LifeStage
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.WeightOutcome
import logre.domain.dog.amountInForce
import logre.domain.dog.expectedOn
import logre.domain.dog.newestWeight
import logre.domain.dog.question
import logre.domain.food.DayPlan
import logre.domain.food.Estimate
import logre.domain.food.ServedFood
import logre.domain.food.isCorrected
import logre.domain.food.isUnusual
import logre.domain.food.sharesChangedOn
import logre.domain.food.with
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

const val APPETITE_DAYS = 5L
private const val FEWEST_POOR_DAYS = 3
private const val CLEARLY_LESS_PERCENT = 10
private const val TOO_MUCH_LESS_PERCENT = 30
private const val COMPARABLE_PLAN_PERCENT = 10
private const val WEIGHT_LASTS_DAYS = 30L

/** The dog has left clearly some of its food for several days. Nothing changes until a person says so. */
data class PoorAppetite(
    val poorDays: Int,
    val countedDays: Int,
    /** Of what was planned on the counted days. What nobody noted counts as eaten. */
    val leftPercent: Int,
    val amount: Amount,
    /** Null when there are [reasons] not to feed the dog less. */
    val proposed: Amount?,
    val reasons: Set<NoLessFood> = emptySet(),
) : Serializable

/** Why no smaller amount is offered. */
enum class NoLessFood {
    TOO_MUCH_LEFT,
    LOST_WEIGHT,
    BEHIND_IN_GROWTH,
    NO_GROWTH_CURVE,
    BELOW_TARGET,
    WEIGHT_WAITS,
    NEW_WEIGHT_NEEDED,
    NOTHING_TO_COMPARE_WITH,
    FAR_ABOVE,
    AT_THE_LIMIT,
    FOOD_CHANGED_LATELY,
    TREATS_CHANGED_LATELY,
}

private fun Double.toPercent() = (this * 100).roundToInt()

/**
 * Looks at the last days before today, and only at those after the plan was last changed by a person. Otherwise food
 * that was already lowered would be lowered again for the same leftovers.
 */
fun DogRecord.poorAppetite(
    logged: List<Meal>,
    today: LocalDate,
): PoorAppetite? {
    val plan = plan(today) as? DayPlan.Calculated ?: return null
    val changed = planChangedAt(today)?.let { dateOf(it) } ?: return null
    val left =
        (1..APPETITE_DAYS)
            .map { today.minusDays(it) }
            .filter { it > changed }
            .mapNotNull { date -> leftOn(logged.filter { it.key.date == date }, plan)?.let { date to it } }
            .toMap()
    val poorOn = left.filterValues { it.toPercent() >= CLEARLY_LESS_PERCENT }
    val poor = poorOn.values
    if (poor.size < FEWEST_POOR_DAYS || left.values.average().toPercent() < CLEARLY_LESS_PERCENT) return null
    val less = amount.times(1 - left.values.average())

    fun hasFewSince(isKind: (SettingValue) -> Boolean): Boolean {
        val savedOn = settings.filter { isKind(it.value) }.maxOfOrNull { it.updatedAt }?.let { dateOf(it) }
        return poorOn.keys.count { savedOn == null || it > savedOn } < FEWEST_POOR_DAYS
    }
    val sharesThen =
        logged.filter { it.key.date in left }.flatMap { meal -> meal.entries.mapNotNull { it.planned?.treatPercent } }
    val reasons =
        buildSet {
            val isTooMuch = poor.average().toPercent() > TOO_MUCH_LESS_PERCENT
            if (isTooMuch) add(NoLessFood.TOO_MUCH_LEFT)
            if (
                (0..APPETITE_DAYS).any { sharesChangedOn(today.minusDays(it)) } ||
                hasFewSince { it is FoodMix }
            ) {
                add(NoLessFood.FOOD_CHANGED_LATELY)
            }
            if (sharesThen.any { it != treatShare.percent } || hasFewSince { it is TreatShare }) {
                add(NoLessFood.TREATS_CHANGED_LATELY)
            }
            addAll(weightReasons(plan, today))
            val estimate = plan.estimate
            when {
                estimate !is Estimate.Calculated -> add(NoLessFood.NOTHING_TO_COMPARE_WITH)
                isTooMuch -> Unit
                less != null && less.isUnusual(estimate) && less.kcal(estimate.kcal) > estimate.kcal ->
                    add(NoLessFood.FAR_ABOVE)
                less == null || less.isUnusual(estimate) || with(less).leavesTooSmallMeals(estimate, today) ->
                    add(NoLessFood.AT_THE_LIMIT)
            }
        }
    return PoorAppetite(
        poorDays = poor.size,
        countedDays = left.size,
        leftPercent = left.values.average().toPercent(),
        amount = amount,
        proposed = less.takeIf { reasons.isEmpty() },
        reasons = reasons,
    )
}

/** What is set aside for treats is taken from the meals, so they can be far below the estimate although the amount isn't. */
private fun DogRecord.leavesTooSmallMeals(
    estimate: Estimate.Calculated,
    today: LocalDate,
): Boolean {
    val plan = plan(today) as? DayPlan.Calculated ?: return true
    val least = estimate.kcal * (100 - TOO_MUCH_LESS_PERCENT) / 100
    return plan.dailyKcal - plan.treatKcal < least
}

private fun DogRecord.dateOf(moment: Instant) = moment.atZone(householdZone).toLocalDate()

/**
 * When a person last changed how much food there is. A weight isn't counted, because it is no choice. Nor are the shares
 * of the foods and of treats, because a dog that leaves its food after they are changed must still give the advice about
 * the vet.
 */
private fun DogRecord.planChangedAt(today: LocalDate): Instant? {
    val choices =
        settings
            .filter { it.value is Amount || it.value is LifeStage }
            .map { it.updatedAt }
    val inUse = foodMix?.percentPerFood(today)?.keys.orEmpty()
    return (choices + foods.filter { it.id in inUse && it.isCorrected }.map { it.updatedAt }).maxOrNull()
}

/**
 * How much of the day's food was left, from 0 to 1. A meal that nobody knows about counts as eaten, and so does the
 * whole day when the dog may have been fed twice. Null when nothing is known about the day.
 */
private fun leftOn(
    meals: List<Meal>,
    plan: DayPlan.Calculated,
): Double? {
    val logs = meals.map { it.status }.filterNot { it == MealStatus.NotLogged }
    if (logs.any { it !is MealStatus.Logged }) return 0.0
    val known = logs.filterIsInstance<MealStatus.Logged>().mapNotNull { leftOf(it, plan) }
    return if (known.isEmpty()) null else known.sum()
}

/** Null when the amounts aren't known, or when the plan was so different that it says nothing about today's. */
private fun leftOf(
    log: MealStatus.Logged,
    plan: DayPlan.Calculated,
): Double? {
    val entry = log.entry.takeIf { it.state == MealEntry.State.GIVEN } ?: return null
    val then = entry.planned ?: return null
    if (abs(then.dailyKcal - plan.dailyKcal) * 100 > plan.dailyKcal * COMPARABLE_PLAN_PERCENT) return null
    val planned = then.foods.kcal()
    val given = entry.foods.kcal()
    if (planned <= 0 || given <= 0) return null
    val eaten = log.eatenPercent?.let { given * it / 100 } ?: given
    val foodThatDay = then.dailyKcal * (100 - then.treatPercent) / 100.0
    return (minOf(planned, given) - eaten).coerceAtLeast(0.0) / foodThatDay
}

/** Set aside when the meal was logged. */
private val PlannedServing.treatPercent get() = settings.filterIsInstance<TreatShare>().firstOrNull()?.percent ?: 0

private fun List<ServedFood>.kcal() = sumOf { it.grams * it.kcalPerKg / 1000.0 }

private fun Amount.times(factor: Double): Amount? =
    when (this) {
        is Amount.Calculated ->
            ((100 + percent) * factor - 100).roundToInt().takeIf { it in -90..<percent }?.let { Amount.Calculated(it) }
        is Amount.Pinned ->
            (dailyKcal * factor).roundToInt().takeIf { it in 1..<dailyKcal }?.let { Amount.Pinned(it) }
    }

private fun DogRecord.weightReasons(
    plan: DayPlan.Calculated,
    today: LocalDate,
): Set<NoLessFood> {
    val newest = newestWeight ?: return setOf(NoLessFood.NEW_WEIGHT_NEEDED)
    val weighedOn = newest.measuredAt.atZone(householdZone).toLocalDate()
    val mustBeWeighed =
        weighedOn < today.minusDays(WEIGHT_LASTS_DAYS) ||
            (isLowered(plan.estimate) && !isWeighedSinceTheAmountWasSet())
    return buildSet {
        when (val stage = lifeStage) {
            null -> add(NoLessFood.NOTHING_TO_COMPARE_WITH)
            is LifeStage.Adult -> if (newest.grams < stage.targetGrams) add(NoLessFood.BELOW_TARGET)
            LifeStage.Puppy -> addAll(puppyReasons(newest, today))
        }
        if (review?.question != null) add(NoLessFood.WEIGHT_WAITS)
        if (mustBeWeighed) add(NoLessFood.NEW_WEIGHT_NEEDED)
    }
}

private fun DogRecord.puppyReasons(
    newest: Weight,
    today: LocalDate,
): Set<NoLessFood> =
    buildSet {
        val accepted = review?.weights.orEmpty().filter { it.outcome == WeightOutcome.ACCEPTED }
        if (accepted.any { it.weight.grams > newest.grams }) add(NoLessFood.LOST_WEIGHT)
        val expected = expectedOn(today)
        val inUse = review?.inUse
        when {
            expected == null -> add(NoLessFood.NO_GROWTH_CURVE)
            inUse != null && inUse.grams < expected.first -> add(NoLessFood.BEHIND_IN_GROWTH)
        }
    }

/** Lower than calculated, or than an amount somebody has used before. */
private fun DogRecord.isLowered(estimate: Estimate): Boolean {
    val calculated = (estimate as? Estimate.Calculated)?.kcal ?: return true
    val used = settings.filter { it.deletedAt == null }.mapNotNull { it.value as? Amount } + Amount.Calculated(0)
    return used.any { it.kcal(calculated) > amount.kcal(calculated) }
}

private fun Amount.kcal(calculated: Double): Double =
    when (this) {
        is Amount.Calculated -> calculated * (100 + percent) / 100
        is Amount.Pinned -> dailyKcal.toDouble()
    }

private fun DogRecord.isWeighedSinceTheAmountWasSet(): Boolean {
    val setAt = settings.amountInForce()?.effectiveFrom ?: return true
    return newestWeight?.let { it.measuredAt > setAt } == true
}
