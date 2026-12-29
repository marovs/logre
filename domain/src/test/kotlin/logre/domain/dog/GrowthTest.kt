package logre.domain.dog

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** FEDIAF Nutritional Guidelines, September 2025: table VII-8a (p. 56). */
class GrowthTest {
    private val weeks = listOf(8.0, 12.0, 26.0, 40.0, 52.0)

    private fun assertCurve(
        adultGrams: Double,
        vararg expected: Double,
    ) = weeks.zip(expected.toList()).forEach { (week, grams) ->
        assertEquals(grams, expectedGrams(adultGrams, week), 0.05, "adult $adultGrams g, week $week")
    }

    @Test
    fun `each band follows its own curve`() {
        assertCurve(5_000.0, 1_660.1, 2_408.6, 3_835.9, 4_631.2, 5_115.5)
        assertCurve(10_000.0, 2_842.8, 4_337.4, 7_187.3, 8_775.2, 9_742.3)
        assertCurve(20_000.0, 4_445.6, 7_679.6, 13_846.6, 17_282.5, 19_375.1)
        assertCurve(40_000.0, 8_270.5, 14_264.9, 25_695.7, 32_064.4, 35_943.2)
        assertCurve(60_000.0, 8_243.0, 17_149.5, 34_133.3, 43_595.9, 49_359.0)
    }

    @Test
    fun `a band includes its upper edge and the next starts one gram above`() {
        assertCurve(7_000.0, 2_324.2, 3_372.1, 5_370.3, 6_483.6, 7_161.7)
        assertCurve(7_001.0, 1_990.3, 3_036.6, 5_031.9, 6_143.5, 6_820.6)
        assertCurve(15_000.0, 4_264.2, 6_506.0, 10_781.0, 13_162.8, 14_613.4)
        assertCurve(15_001.0, 3_334.4, 5_760.1, 10_385.6, 12_962.7, 14_532.3)
        assertCurve(27_500.0, 6_112.7, 10_559.5, 19_039.0, 23_763.4, 26_640.8)
        assertCurve(27_501.0, 5_686.2, 9_807.4, 17_666.4, 22_045.1, 24_711.8)
        assertCurve(47_500.0, 9_821.2, 16_939.5, 30_513.6, 38_076.5, 42_682.5)
        assertCurve(47_501.0, 6_525.9, 13_576.9, 27_022.8, 34_514.2, 39_076.7)
    }

    @Test
    fun `the curve stands still outside eight weeks to one year`() {
        assertEquals(expectedGrams(8_000.0, 8.0), expectedGrams(8_000.0, 5.0))
        assertEquals(expectedGrams(8_000.0, 52.0), expectedGrams(8_000.0, 70.0))
    }

    @Test
    fun `the growth area covers every weight in the range, also across band edges`() {
        fun assertArea(
            low: Int,
            high: Int,
            week: Double,
            expectedLow: Double,
            expectedHigh: Double,
        ) {
            val area = growthArea(AdultWeight(low, high), week)
            assertEquals(expectedLow, area.start, 0.05)
            assertEquals(expectedHigh, area.endInclusive, 0.05)
        }
        assertArea(7_000, 9_000, 12.0, 3_036.6, 3_903.6)
        assertArea(6_000, 8_000, 8.0, 1_990.3, 2_324.2)
        assertArea(14_000, 16_000, 8.0, 3_334.4, 4_264.2)
        assertArea(25_000, 50_000, 8.0, 5_557.0, 9_821.2)
        assertArea(8_000, 8_000, 12.0, 3_469.9, 3_469.9)
    }

    @Test
    fun `no expected weight in a range falls outside the area`() {
        for (week in weeks) {
            val area = growthArea(AdultWeight(3_000, 60_000), week)
            for (adult in 3_000..60_000 step 50) assertTrue(expectedGrams(adult.toDouble(), week) in area)
        }
    }

    @Test
    fun `age is counted in days`() {
        assertEquals(8.0, ageInWeeks(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 26)))
        assertEquals(55 / 7.0, ageInWeeks(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 25)))
    }
}
