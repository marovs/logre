package logre.domain.dog

import java.time.LocalDate
import java.time.temporal.ChronoUnit

private class Band(
    val upToGrams: Double,
    val factor: Double,
    val offset: Double,
)

private val bands =
    listOf(
        Band(7_000.0, 36.92, 43.57),
        Band(15_000.0, 36.86, 48.22),
        Band(27_500.0, 39.88, 60.70),
        Band(47_500.0, 36.96, 56.18),
        Band(Double.POSITIVE_INFINITY, 36.61, 62.39),
    )

internal const val CURVE_STARTS_WEEK = 8.0
private const val CURVE_ENDS_WEEK = 52.0

fun ageInWeeks(
    birthDate: LocalDate,
    date: LocalDate,
): Double = ChronoUnit.DAYS.between(birthDate, date) / 7.0

fun expectedPercentOfAdult(
    adultGrams: Double,
    ageWeeks: Double,
): Double {
    val band = bands.first { adultGrams <= it.upToGrams }
    return band.factor * StrictMath.log(ageWeeks.coerceIn(CURVE_STARTS_WEEK, CURVE_ENDS_WEEK)) - band.offset
}

fun expectedGrams(
    adultGrams: Double,
    ageWeeks: Double,
): Double = adultGrams * expectedPercentOfAdult(adultGrams, ageWeeks) / 100

fun growthArea(
    adultWeight: AdultWeight,
    ageWeeks: Double,
): ClosedFloatingPointRange<Double> {
    val low = adultWeight.lowGrams.toDouble()
    val high = adultWeight.highGrams.toDouble()
    val aroundEdges = bands.flatMap { listOf(it.upToGrams, it.upToGrams + 1) }.filter { it > low && it < high }
    val expected = (aroundEdges + low + high).map { expectedGrams(it, ageWeeks) }
    return expected.min()..expected.max()
}
