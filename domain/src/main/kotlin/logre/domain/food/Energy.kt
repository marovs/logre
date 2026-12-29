package logre.domain.food

import logre.domain.dog.Activity

fun puppyKcal(
    grams: Int,
    adultGrams: Double,
): Double = (254.1 - 135.0 * grams / adultGrams) * metabolicKg(grams)

fun adultKcal(
    targetGrams: Int,
    activity: Activity,
): Double {
    val perMetabolicKg =
        when (activity) {
            Activity.LOW -> 95
            Activity.MODERATE -> 110
            Activity.HIGH_IMPACT -> 125
        }
    return perMetabolicKg * metabolicKg(targetGrams)
}

fun foodGrams(
    kcal: Double,
    kcalPerKg: Int,
): Double = kcal / kcalPerKg * 1000

private fun metabolicKg(grams: Int) = StrictMath.pow(grams / 1000.0, 0.75)
