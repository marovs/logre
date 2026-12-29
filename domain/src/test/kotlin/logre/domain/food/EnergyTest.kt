package logre.domain.food

import logre.domain.dog.Activity
import kotlin.test.Test
import kotlin.test.assertEquals

/** FEDIAF Nutritional Guidelines, September 2025: table VII-7 (p. 55) and table VII-8b (p. 56). */
class EnergyTest {
    @Test
    fun `puppy energy matches the reference cases`() {
        assertEquals(399.1, puppyKcal(2_270, 8_000.0), 0.05)
        assertEquals(497.2, puppyKcal(3_470, 8_000.0), 0.05)
        assertEquals(1_125.2, puppyKcal(10_000, 25_000.0), 0.05)
        assertEquals(531.8, puppyKcal(5_750, 7_000.0), 0.05)
        assertEquals(583.2, puppyKcal(5_750, 8_000.0), 0.05)
        assertEquals(623.3, puppyKcal(5_750, 9_000.0), 0.05)
    }

    @Test
    fun `adult energy matches the reference cases`() {
        assertEquals(451.9, adultKcal(8_000, Activity.LOW), 0.05)
        assertEquals(523.3, adultKcal(8_000, Activity.MODERATE), 0.05)
        assertEquals(594.6, adultKcal(8_000, Activity.HIGH_IMPACT), 0.05)
    }

    @Test
    fun `food for a mix of dry and wet matches the reference case`() {
        val kcal = puppyKcal(3_470, 8_000.0)
        assertEquals(91.6, foodGrams(kcal * 0.7, 3_800), 0.05)
        assertEquals(165.7, foodGrams(kcal * 0.3, 900), 0.05)
    }
}
