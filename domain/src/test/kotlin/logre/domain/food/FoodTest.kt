package logre.domain.food

import logre.domain.born
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.fedPuppy
import logre.domain.food
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodTest {
    private val today = born.plusDays(84)

    private fun draft(
        energy: String,
        kind: FoodKind = FoodKind.DRY,
        unit: EnergyUnit? = null,
    ) = FoodDraft("Test", kind, energy, unit)

    private fun FoodDraft.kcal() = check(before = null, id = "new", today = today)?.kcalPerKg

    @Test
    fun `energy is typed as whole kcal per kg`() {
        for (text in listOf("3800", "3 800", " 3800 ", "3\u00a0800")) assertEquals(3_800, draft(text).kcal(), text)
        for (text in listOf("", "3.800", "3,800", "3800,5", "38 00", "-3800", "abc", "1234567")) {
            assertNull(draft(text).kcal(), text)
            assertTrue(FoodField.ENERGY in draft(text).problems(), text)
        }
    }

    @Test
    fun `an unlikely energy is asked about, and never stored without an answer`() {
        for (
        (typed, unit, kcalPerKg) in listOf(
            Triple(380, EnergyUnit.KCAL_PER_100_G, 3_800),
            Triple(1_590, EnergyUnit.KJ_PER_100_G, 3_800),
            Triple(15_900, EnergyUnit.KJ_PER_KG, 3_800),
        )
        ) {
            val draft = draft("$typed")
            assertTrue(unit in draft.energyQuestion(), "$typed")
            assertEquals(setOf(FoodField.ENERGY_UNIT), draft.problems())
            assertNull(draft.kcal())
            assertEquals(kcalPerKg, draft.copy(unit = unit).kcal())
        }
        assertEquals(380, draft("380", unit = EnergyUnit.KCAL_PER_KG).kcal())
        assertFalse(EnergyUnit.KCAL_PER_KG in draft("15900").energyQuestion())
        assertNull(draft("15900", unit = EnergyUnit.KCAL_PER_KG).kcal())
    }

    @Test
    fun `the same food in another unit is never taken for kcal per kg`() {
        for ((kind, possible) in mapOf(FoodKind.DRY to 2_500..5_000, FoodKind.WET to 600..1_600)) {
            for (kcalPerKg in possible) {
                assertTrue(draft("$kcalPerKg", kind, EnergyUnit.KCAL_PER_KG).kcal() == kcalPerKg, "$kcalPerKg $kind")
                val typed =
                    mapOf(
                        EnergyUnit.KCAL_PER_100_G to kcalPerKg / 10.0,
                        EnergyUnit.KJ_PER_KG to kcalPerKg * 4.184,
                        EnergyUnit.KJ_PER_100_G to kcalPerKg * 0.4184,
                    )
                for ((unit, number) in typed) {
                    val draft = draft("${number.roundToInt()}", kind)
                    assertNull(draft.kcal(), "$number for $kind is $unit")
                    assertTrue(unit in draft.energyQuestion(), "$number for $kind is $unit")
                }
            }
        }
    }

    @Test
    fun `640 on a tin is asked about, because it may be kJ per 100 g`() {
        val tin = draft("640", FoodKind.WET)
        assertEquals(listOf(EnergyUnit.KCAL_PER_KG, EnergyUnit.KJ_PER_100_G), tin.energyQuestion())
        assertEquals(setOf(FoodField.ENERGY_UNIT), tin.problems())
        assertEquals(1_530, tin.copy(unit = EnergyUnit.KJ_PER_100_G).kcal())
        assertEquals(670, draft("670", FoodKind.WET).kcal())
    }

    @Test
    fun `every field is needed except the bag's, which needs both of its numbers`() {
        assertEquals(setOf(FoodField.NAME, FoodField.KIND, FoodField.ENERGY), FoodDraft().problems())
        assertEquals(setOf(FoodField.BAG_KILOS), draft("3800").copy(bagGrams = "110").problems())
        assertEquals(setOf(FoodField.BAG_GRAMS), draft("3800").copy(bagKilos = "3,5").problems())
        val food = assertNotNull(draft("3800").copy(bagGrams = "110", bagKilos = "3,5").check(null, "new", today))
        assertEquals(BagReading(110, 3_500, today), food.bag)
    }

    @Test
    fun `an unchanged food is stored as it was, also with its old bag reading`() {
        for (kcal in listOf(3_800, 380, 8_000)) {
            val food = food("dry", kcal, bag = BagReading(110, 3_500, today.minusDays(9)))
            assertEquals(food, food.toDraft(',').check(food, "other", today))
        }
    }

    @Test
    fun `the bag is compared with the plan until the dog has moved on`() {
        fun check(
            record: DogRecord,
            bag: BagReading,
        ): BagCheck {
            val withBag = record.copy(foods = listOf(food("dry", 3_800, bag = bag), record.foods.last()))
            return withBag.bagChecks(assertIs<DayPlan.Calculated>(withBag.plan(today)), today).single()
        }
        val same = check(fedPuppy(), BagReading(130, 3_470, today))
        assertEquals(494.0, same.bagKcal, 0.001)
        assertEquals(497.2, same.planKcal, 0.05)
        assertFalse(same.differs)
        assertTrue(check(fedPuppy(), BagReading(109, 3_470, today)).differs)
        assertFalse(check(fedPuppy(), BagReading(110, 3_470, today)).differs)
        assertTrue(check(fedPuppy(Amount.Calculated(-25)), BagReading(130, 3_470, today)).differs)
        assertTrue(check(fedPuppy(), BagReading(100, 3_100, today)).let { it.isOutdated && !it.differs })
        assertTrue(check(fedPuppy(), BagReading(100, 3_470, today.minusWeeks(4))).isOutdated)
        assertFalse(check(fedPuppy(), BagReading(100, 3_470, today.minusDays(27))).isOutdated)
    }

    @Test
    fun `the figures from the bag are replaced together`() {
        val shown = food("dry", 3_800).copy(bag = BagReading(170, 3_400, born))
        val draft = shown.toDraft(',')
        assertFalse(draft.changesBag(shown))
        assertFalse(draft.copy(energy = "3900", bagKilos = "3,40").changesBag(shown))
        assertTrue(draft.copy(bagGrams = "180").changesBag(shown))
        assertTrue(draft.copy(bagGrams = "", bagKilos = "").changesBag(shown))
        assertFalse(food("dry", 3_800).run { toDraft(',').changesBag(this) })
    }
}
