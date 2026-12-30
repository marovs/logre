package logre.domain.food

import logre.domain.born
import logre.domain.dog.Amount
import logre.domain.dog.MealSlots
import logre.domain.dog.TreatShare
import logre.domain.fedPuppy
import logre.domain.oslo
import logre.domain.setting
import logre.domain.slot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class TreatShareDraftTest {
    private val puppy = fedPuppy()
    private val today = born.plusDays(85)

    private fun problem(draft: TreatShareDraft) = draft.problem(puppy, today)

    @Test
    fun `only whole percents up to fifty are taken`() {
        for (typed in listOf("", "x", "-1", "51", "2.5", "100")) {
            assertEquals(TreatShareProblem.NUMBER, problem(TreatShareDraft(typed)), typed)
            assertNull(TreatShareDraft(typed).check(puppy, today))
            assertNull(TreatShareDraft(typed).preview(puppy))
        }
        for (percent in 0..USUAL_TREAT_PERCENT) {
            assertEquals(TreatShare(percent), TreatShareDraft(" $percent ").check(puppy, today))
        }
    }

    @Test
    fun `a large share is only taken when somebody has said that this very share is meant`() {
        assertEquals(TreatShareProblem.LARGE, problem(TreatShareDraft("11")))
        assertEquals(TreatShareProblem.LARGE, problem(TreatShareDraft("50", confirmed = 11)))
        assertEquals(TreatShare(50), TreatShareDraft("50", confirmed = 50).check(puppy, today))
    }

    @Test
    fun `a share that leaves a meal without food is refused`() {
        val tiny = (1..100).map { puppy.with(Amount.Pinned(it)) }.first { it.plan(today) is DayPlan.Calculated }
        val draft = TreatShareDraft("50", confirmed = 50)
        assertEquals(TreatShareProblem.TOO_LITTLE_FOOD, draft.problem(tiny, today))
        assertNull(draft.check(tiny, today))
    }

    /** New meals begin tomorrow, and one of them is much smaller than those of today. */
    private val withSmallMealTomorrow =
        puppy.copy(
            settings =
                puppy.settings +
                    setting(
                        MealSlots(listOf(slot("a", 90), slot("b", 5), slot("c", 5))),
                        today.atTime(8, 0).atZone(oslo).toInstant(),
                    ),
        )

    @Test
    fun `a share or an amount that leaves a meal without food tomorrow is refused today`() {
        val tomorrow = today.plusDays(1)
        val least =
            (1..1_000).first { withSmallMealTomorrow.with(Amount.Pinned(it)).plan(tomorrow) is DayPlan.Calculated }
        val dog = withSmallMealTomorrow.with(Amount.Pinned(least))
        val half = TreatShareDraft("50", confirmed = 50)
        assertIs<DayPlan.Calculated>(dog.with(TreatShare(50)).plan(today))
        assertEquals(TreatShareProblem.TOO_LITTLE_FOOD, half.problem(dog, today))
        assertNull(half.problem(puppy.with(Amount.Pinned(least)), today))

        val less = AmountDraft(AmountKind.PINNED, "${least - 1}")
        assertIs<DayPlan.Calculated>(dog.with(Amount.Pinned(least - 1)).plan(today))
        assertEquals(AmountProblem.TOO_LITTLE_FOOD, less.problem(dog, today))
        assertEquals(AmountProblem.UNUSUAL, less.problem(puppy, today))
    }

    @Test
    fun `the meals get less by the share, and by nothing else`() {
        val before = assertIs<DayPlan.Calculated>(puppy.plan(today))
        for (percent in 0..50) {
            val after = assertIs<DayPlan.Calculated>(puppy.with(TreatShare(percent)).plan(today))
            assertEquals(before.dailyKcal, after.dailyKcal)
            assertEquals(before.dailyKcal * percent / 100, after.treatKcal, 1e-9)
            val left = (100 - percent) / 100.0
            for ((old, new) in before.foods.zip(after.foods)) assertEquals(old.grams * left, new.grams.toDouble(), 1.01)
            val perDay =
                after.meals
                    .flatMap { it.foods }
                    .groupBy({ it.foodId }, { it.grams })
                    .mapValues { it.value.sum() }
            assertEquals(after.foods.associate { it.foodId to it.grams }, perDay)
        }
    }

    @Test
    fun `the share in force is what the form starts with`() {
        assertEquals(TreatShareDraft("0"), puppy.treatShare.toDraft())
        assertEquals(TreatShareDraft("5"), puppy.with(TreatShare(5)).treatShare.toDraft())
    }
}
