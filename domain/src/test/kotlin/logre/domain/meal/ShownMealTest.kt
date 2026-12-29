package logre.domain.meal

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Amount
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealName
import logre.domain.dryAndWet
import logre.domain.fedPuppy
import logre.domain.food.CALCULATOR_VERSION
import logre.domain.food.DayPlan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShownMealTest {
    private val today = born.plusDays(84)

    private fun logged(
        slotId: String,
        planned: PlannedServing? = null,
        deleted: Boolean = false,
    ) = Meal(
        MealKey(today, slotId),
        listOf(MealEntry("ann", "ann", MealEntry.State.GIVEN, dayOld(84, 8), deleted, planned = planned)),
    )

    @Test
    fun `every meal shows its grams, and they add up to the day`() {
        val meals = fedPuppy().mealsOn(today, emptyList())
        assertEquals(listOf("breakfast", "lunch", "dinner"), meals.map { it.meal.key.slotId })
        val plan = assertIs<DayPlan.Calculated>(fedPuppy().plan(today))
        for (food in plan.foods) {
            val shown =
                meals.sumOf { meal ->
                    meal.planned!!
                        .foods
                        .filter { it.foodId == food.foodId }
                        .sumOf { it.grams }
                }
            assertEquals(food.grams, shown)
        }
    }

    @Test
    fun `without a calculation the meals can still be logged, but show no amounts`() {
        val puppy = fedPuppy().copy(weights = emptyList())
        val meals = puppy.mealsOn(today, emptyList())
        assertEquals(3, meals.size)
        assertTrue(meals.all { it.planned == null })
        assertEquals(emptyList(), meals.first().givenAsPlanned("ann", dayOld(84)).foods)
        assertTrue(fedPuppy().copy(hasUnreadable = true).mealsOn(today, emptyList()).all { it.planned == null })
    }

    @Test
    fun `a meal logged from an older plan stays on the list, but an undone one does not`() {
        val planned = fedPuppy().mealsOn(today, emptyList()).first().planned
        val meals =
            fedPuppy().mealsOn(
                today,
                listOf(logged("lunch"), logged("old", planned), logged("gone", deleted = true)),
            )
        assertEquals(listOf("breakfast", "lunch", "dinner", "old"), meals.map { it.meal.key.slotId })
        assertIs<MealStatus.Logged>(meals[1].meal.status)
        assertNull(meals.last().slot)
        assertNull(meals.last().planned)
        assertEquals(MealName.Own("breakfast"), meals.last().name)
    }

    @Test
    fun `yesterday's logs do not count today`() {
        val meals = fedPuppy().mealsOn(today.plusDays(1), listOf(logged("lunch")))
        assertTrue(meals.all { it.meal.status == MealStatus.NotLogged })
    }

    @Test
    fun `a log keeps the amounts and what they were worked out from`() {
        val record = fedPuppy(Amount.Calculated(-10))
        val dinner = record.mealsOn(today, emptyList()).last()
        val entry = dinner.givenAsPlanned("ann", dayOld(84, 17))
        assertEquals(dinner.planned!!.foods, entry.foods)
        val planned = assertNotNull(entry.planned)
        assertEquals(447, planned.dailyKcal)
        assertEquals(3_470, planned.weightGrams)
        assertTrue(Amount.Calculated(-10) in planned.settings && dryAndWet in planned.settings)
        assertEquals(CALCULATOR_VERSION, planned.calculator)
    }

    @Test
    fun `a food that a meal gets none of is not listed with 0 grams`() {
        val little = fedPuppy(FoodMix(listOf(FoodPart("dry", 99), FoodPart("wet", 1))), Amount.Pinned(150))
        val meals = little.mealsOn(today, emptyList())
        assertTrue(meals.flatMap { it.planned!!.foods }.all { it.grams > 0 })
        assertEquals(2, meals.flatMap { it.planned!!.foods }.filter { it.foodId == "wet" }.sumOf { it.grams })
    }
}
