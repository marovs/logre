package logre.domain.food

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.expectedGrams
import logre.domain.dryAndWet
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.oslo
import logre.domain.setting
import logre.domain.slot
import logre.domain.threeMeals
import logre.domain.weight
import java.time.LocalDate
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DayPlanTest {
    private val today = born.plusDays(84)
    private val dry = food("dry", 3_800)
    private val wet = food("wet", 900)
    private val puppy =
        FeedingData(
            birthDate = born,
            weights = listOf(weight(3_470, dayOld(84))),
            settings = listOf(adult8kg, LifeStage.Puppy, dryAndWet, threeMeals).map { setting(it) },
            foods = listOf(dry, wet),
        )

    private fun FeedingData.with(vararg values: SettingValue) =
        copy(settings = settings + values.map { setting(it, dayOld(60)) })

    private inline fun <reified T : SettingValue> FeedingData.without() =
        copy(settings = settings.filterNot { it.value is T })

    private fun FeedingData.weighing(vararg weights: Weight) = copy(weights = weights.toList())

    private fun plan(
        data: FeedingData,
        date: LocalDate = today,
    ) = assertIs<DayPlan.Calculated>(planDay(data, date, oslo))

    private fun assertCalculated(
        data: FeedingData,
        date: LocalDate = today,
    ) = assertEquals(emptySet(), (planDay(data, date, oslo) as? DayPlan.NotCalculated)?.reasons.orEmpty())

    private fun reasons(
        data: FeedingData,
        date: LocalDate = today,
    ) = assertIs<DayPlan.NotCalculated>(planDay(data, date, oslo)).reasons

    private fun assertNotCalculated(
        reason: NotCalculatedReason,
        data: FeedingData,
        date: LocalDate = today,
    ) = assertEquals(setOf(reason), reasons(data, date))

    @Test
    fun `a puppy's day matches the reference case`() {
        val plan = plan(puppy)
        assertEquals(497.2, plan.dailyKcal, 0.05)
        assertEquals(listOf(FoodAmount("dry", 92), FoodAmount("wet", 166)), plan.foods)
    }

    @Test
    fun `adjustment and treats come off before the food is split into meals`() {
        val plan = plan(puppy.with(Amount.Calculated(-10), TreatShare(10)))
        assertEquals(447.44, plan.dailyKcal, 0.005)
        assertEquals(44.74, plan.treatKcal, 0.005)
        assertEquals(listOf(FoodAmount("dry", 74), FoodAmount("wet", 134)), plan.foods)
        assertEquals(
            listOf(
                PlannedMeal("breakfast", listOf(FoodAmount("dry", 30), FoodAmount("wet", 54))),
                PlannedMeal("lunch", listOf(FoodAmount("dry", 26), FoodAmount("wet", 47))),
                PlannedMeal("dinner", listOf(FoodAmount("dry", 18), FoodAmount("wet", 33))),
            ),
            plan.meals,
        )
    }

    @Test
    fun `the middle of the adult range is used and both ends are shown`() {
        val data = puppy.with(AdultWeight(7_000, 9_000)).weighing(weight(5_750, dayOld(182)))
        val estimate = assertIs<Estimate.Calculated>(plan(data, born.plusDays(182)).estimate)
        assertEquals(583.2, estimate.kcal, 0.05)
        assertEquals(531.8, estimate.range.start, 0.05)
        assertEquals(623.3, estimate.range.endInclusive, 0.05)
    }

    @Test
    fun `the low end of the shown range is never below a quiet adult's`() {
        val data = puppy.with(AdultWeight(5_000, 9_000)).weighing(weight(8_000, dayOld(300), use = true))
        val estimate = assertIs<Estimate.Calculated>(plan(data, born.plusDays(300)).estimate)
        assertEquals(451.9, estimate.range.start, 0.05)
    }

    @Test
    fun `a food change follows the reference case`() {
        val change = FoodChange.Running("new", startsOn = today.minusDays(1), days = 4)
        val data =
            puppy
                .with(FoodMix(listOf(FoodPart("dry", 100, change))))
                .copy(foods = listOf(dry, food("new", 4_000)))
        assertEquals(listOf(FoodAmount("dry", 65), FoodAmount("new", 62)), plan(data).foods)
    }

    @Test
    fun `an adult is fed for the target weight, not the actual one`() {
        val adult = puppy.with(LifeStage.Adult(8_000, Activity.MODERATE))
        val day = born.plusDays(500)
        val heavy = weight(9_500, dayOld(499))
        assertEquals(523.3, plan(adult.weighing(heavy), day).dailyKcal, 0.05)
        assertEquals(523.3, plan(adult.weighing(), day).dailyKcal, 0.05)
    }

    @Test
    fun `the first birthday changes nothing by itself`() {
        val data = puppy.weighing(weight(7_800, dayOld(360), use = true))
        val birthday = LocalDate.of(2027, 1, 1)
        val before = planDay(data, birthday.minusDays(1), oslo)
        assertEquals(571.6, assertIs<DayPlan.Calculated>(before).dailyKcal, 0.05)
        assertEquals(before, planDay(data, birthday, oslo))
        assertEquals(before, planDay(data, birthday.plusDays(30), oslo))
    }

    @Test
    fun `under eight weeks nothing is calculated`() {
        assertNotCalculated(NotCalculatedReason.UNDER_EIGHT_WEEKS, puppy, born.plusDays(55))
        assertCalculated(puppy, born.plusDays(56))
    }

    @Test
    fun `above the highest adult weight nothing is calculated until the range covers it`() {
        val range = AdultWeight(7_000, 9_000)

        fun at(grams: Int) = puppy.with(range).weighing(weight(grams, dayOld(300), use = true))
        assertCalculated(at(9_000), born.plusDays(300))
        assertNotCalculated(NotCalculatedReason.ABOVE_ADULT_WEIGHT, at(9_001), born.plusDays(300))
        assertCalculated(at(9_001).copy(settings = puppy.with(AdultWeight(8_000, 10_000)).settings), born.plusDays(300))
    }

    @Test
    fun `a range so wide that a puppy would get less than an adult is not used`() {
        val range = AdultWeight(5_000, 15_000)

        fun at(grams: Int) = puppy.with(range).weighing(weight(grams, dayOld(300), use = true))
        assertCalculated(at(11_785), born.plusDays(300))
        assertNotCalculated(NotCalculatedReason.ADULT_RANGE_TOO_WIDE, at(11_786), born.plusDays(300))
    }

    @Test
    fun `the household's own percentage never stops the calculation`() {
        val nearTheLimit =
            puppy.with(AdultWeight(5_000, 15_000)).weighing(weight(11_785, dayOld(300), use = true))

        fun kcal(percent: Int) = plan(nearTheLimit.with(Amount.Calculated(percent)), born.plusDays(300)).dailyKcal
        assertEquals(604.3, kcal(0), 0.05)
        assertEquals(543.8, kcal(-10), 0.05)
        assertEquals(60.4, kcal(-90), 0.05)
    }

    @Test
    fun `missing settings are named`() {
        assertNotCalculated(NotCalculatedReason.ADULT_WEIGHT_MISSING, puppy.without<AdultWeight>())
        assertNotCalculated(NotCalculatedReason.LIFE_STAGE_MISSING, puppy.without<LifeStage>())
        assertNotCalculated(NotCalculatedReason.FOOD_MIX_MISSING, puppy.without<FoodMix>())
        assertNotCalculated(NotCalculatedReason.MEAL_SLOTS_MISSING, puppy.without<MealSlots>())
        assertEquals(4, reasons(puppy.copy(settings = emptyList())).size)
    }

    @Test
    fun `a missing weight is not the same as one waiting for a decision`() {
        assertNotCalculated(NotCalculatedReason.WEIGHT_MISSING, puppy.weighing())
        assertNotCalculated(NotCalculatedReason.WEIGHT_NEEDS_DECISION, puppy.weighing(weight(34_700, dayOld(84))))
    }

    @Test
    fun `settings that do not add up, or need a deleted food, give no grams`() {
        assertNotCalculated(
            NotCalculatedReason.FOOD_MIX_INVALID,
            puppy.with(FoodMix(listOf(FoodPart("dry", 90)))),
        )
        assertNotCalculated(
            NotCalculatedReason.MEAL_SLOTS_INVALID,
            puppy.with(MealSlots(listOf(slot("dinner", 90)))),
        )
        assertNotCalculated(
            NotCalculatedReason.FOOD_MISSING,
            puppy.copy(foods = listOf(dry, wet.copy(deleted = true))),
        )
    }

    @Test
    fun `a food can be deleted once the change away from it is done`() {
        val change = FoodChange.Running("wet", startsOn = today.minusDays(3), days = 4)
        val data =
            puppy
                .with(FoodMix(listOf(FoodPart("dry", 100, change))))
                .copy(foods = listOf(dry.copy(deleted = true), wet))
        assertEquals(listOf("wet"), plan(data).foods.map { it.foodId })
        assertNotCalculated(NotCalculatedReason.FOOD_MISSING, data, today.minusDays(1))
    }

    @Test
    fun `a pinned amount works without an estimate`() {
        val data = puppy.with(Amount.Pinned(400), TreatShare(10)).weighing()
        val plan = plan(data, born.plusDays(50))
        assertEquals(listOf(FoodAmount("dry", 66), FoodAmount("wet", 120)), plan.foods)
        assertIs<Estimate.NotCalculated>(plan.estimate)
    }

    @Test
    fun `so little food that a meal would be empty is never shown as a plan`() {
        assertNotCalculated(NotCalculatedReason.TOO_LITTLE_FOOD, puppy.with(Amount.Pinned(1)))
        assertNotCalculated(NotCalculatedReason.TOO_LITTLE_FOOD, puppy.with(Amount.Pinned(5)))
        assertCalculated(puppy.with(Amount.Pinned(60)))
    }

    @Test
    fun `nothing is calculated from data this version can't read`() {
        assertIs<DayPlan.Calculated>(fedPuppy().plan(today))
        val plan = assertIs<DayPlan.NotCalculated>(fedPuppy().copy(hasUnreadable = true).plan(today))
        assertEquals(setOf(NotCalculatedReason.UNREADABLE), plan.reasons)
    }

    @Test
    fun `grams add up to the day and are never negative`() {
        val random = Random(2)
        repeat(5_000) {
            val total = random.nextInt(0, 5_000)
            val cuts = List(random.nextInt(0, 9)) { random.nextInt(0, 101) }.sorted()
            val percents = (listOf(0) + cuts + 100).zipWithNext { a, b -> b - a }
            val meals = splitGrams(total, percents)
            assertEquals(total, meals.sum())
            meals.zip(percents).forEach { (grams, percent) ->
                assertTrue(grams >= 0 && abs(grams - total * percent / 100.0) < 1)
            }
        }
    }

    @Test
    fun `any dog's meals add up, hold the day's energy and are never negative`() {
        val random = Random(3)
        repeat(5_000) {
            val adult = random.nextInt(1_500, 90_000)
            val share = random.nextInt(0, 101)
            val change = FoodChange.Running("new", today.minusDays(random.nextLong(-2, 12)), random.nextInt(1, 15))
            val data =
                puppy
                    .with(
                        AdultWeight(adult, adult + random.nextInt(0, adult / 3)),
                        FoodMix(listOf(FoodPart("dry", share, change), FoodPart("wet", 100 - share))),
                        Amount.Calculated(random.nextInt(-90, 201)),
                        TreatShare(random.nextInt(0, 51)),
                    ).copy(
                        weights = listOf(weight(random.nextInt(adult / 10, adult + 1), dayOld(84), use = true)),
                        foods = listOf(dry, wet, food("new", random.nextInt(2_500, 5_000))),
                    )
            val plan = plan(data)
            for (food in plan.foods) {
                val inMeals = plan.meals.map { meal -> meal.foods.single { it.foodId == food.foodId }.grams }
                assertEquals(food.grams, inMeals.sum())
                assertTrue(inMeals.all { it >= 0 })
            }
            val kcalPerGram = data.foods.associate { it.id to it.kcalPerKg / 1000.0 }
            val fed = plan.foods.sumOf { it.grams * kcalPerGram.getValue(it.foodId) }
            val rounding = plan.foods.sumOf { kcalPerGram.getValue(it.foodId) / 2 }
            assertEquals(plan.dailyKcal - plan.treatKcal, fed, rounding + 1e-6)
        }
    }

    @Test
    fun `a food change keeps the day's energy constant`() {
        val foods = listOf(dry, wet, food("new", 4_000)).associateBy { it.id }
        val change = FoodChange.Running("new", startsOn = today, days = 7)
        val mix = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))
        for (day in -1L..8L) {
            val shares = mix.percentPerFood(today.plusDays(day))
            val kcal =
                shares.map { (id, percent) ->
                    foodGrams(500 * percent / 100, foods.getValue(id).kcalPerKg) to id
                }
            assertEquals(500.0, kcal.sumOf { (grams, id) -> grams * foods.getValue(id).kcalPerKg / 1000 }, 1e-9)
        }
    }

    @Test
    fun `a new lower weight never changes a puppy's food without a decision`() {
        val random = Random(4)
        repeat(5_000) {
            val history =
                (56..150 step 7).map { day ->
                    val expected = expectedGrams(8_000.0, day / 7.0)
                    weight((expected * random.nextDouble(0.8, 1.2)).toInt(), dayOld(day))
                }
            val before = plan(puppy.copy(weights = history), born.plusDays(150))
            val inUse = before.weights!!.inUse!!
            val measured = dayOld(random.nextInt(50, 160))
            val lower = weight(random.nextInt(50, inUse.grams), measured, created = dayOld(160, 13), id = "lower")
            val after = plan(puppy.copy(weights = history + lower), born.plusDays(150))
            assertEquals(before.meals, after.meals, "added $lower to $history")
        }
    }
}
