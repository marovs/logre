package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealName
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.UsualMeal
import logre.domain.dryAndWet
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.record
import logre.domain.setting
import logre.domain.slot
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedingDraftsTest {
    private val today = born.plusDays(84)
    private val puppy = fedPuppy()

    @Test
    fun `an amount is a percentage or a pinned number, and round-trips`() {
        val amounts =
            listOf(Amount.Calculated(0), Amount.Calculated(-10), Amount.Calculated(15), Amount.Pinned(450))
        for (amount in amounts) assertEquals(amount, amount.toDraft().check(puppy, today))
        for (kind in listOf(AmountKind.LESS, AmountKind.MORE, AmountKind.PINNED)) {
            for (text in listOf("", "0", "-10", "10,5")) {
                assertEquals(AmountProblem.NUMBER, AmountDraft(kind, text).problem(puppy, today), "$kind $text")
            }
        }
        assertEquals(AmountProblem.NUMBER, AmountDraft(AmountKind.LESS, "91").problem(puppy, today))
    }

    @Test
    fun `an unusual amount needs a person to say that it is meant`() {
        fun assertAsked(
            isAsked: Boolean,
            draft: AmountDraft,
            record: DogRecord = puppy,
        ) {
            assertEquals(if (isAsked) AmountProblem.UNUSUAL else null, draft.problem(record, today), "$draft")
            val confirmed = draft.copy(confirmation = confirmation(record.plan(today).estimate))
            assertNotNull(confirmed.check(record, today))
        }
        assertAsked(false, AmountDraft(AmountKind.LESS, "30"))
        assertAsked(true, AmountDraft(AmountKind.LESS, "31"))
        assertAsked(true, AmountDraft(AmountKind.MORE, "31"))
        assertAsked(false, AmountDraft(AmountKind.PINNED, "350"))
        assertAsked(true, AmountDraft(AmountKind.PINNED, "348"))
        assertAsked(true, AmountDraft(AmountKind.PINNED, "647"))
        assertAsked(true, AmountDraft(AmountKind.PINNED, "500"), puppy.copy(weights = emptyList()))
    }

    @Test
    fun `a confirmed amount is asked about again when the estimate has moved`() {
        val draft = AmountDraft(AmountKind.PINNED, "300", confirmation = confirmation(puppy.plan(today).estimate))
        assertNull(draft.problem(puppy, today))
        val heavier = puppy.copy(weights = puppy.weights.map { it.copy(grams = it.grams + 300) })
        assertIs<DayPlan.Calculated>(heavier.plan(today))
        assertEquals(AmountProblem.UNUSUAL, draft.problem(heavier, today))
    }

    @Test
    fun `an amount that leaves meals empty is refused, also when it is confirmed`() {
        val draft = AmountDraft(AmountKind.PINNED, "1", confirmation = confirmation(puppy.plan(today).estimate))
        assertEquals(AmountProblem.TOO_LITTLE_FOOD, draft.problem(puppy, today))
        assertNull(draft.check(puppy, today))
    }

    @Test
    fun `a preview shows what the setting would do and nothing else`() {
        val less = assertNotNull(AmountDraft(AmountKind.LESS, "10").preview(puppy))
        assertEquals(447.44, assertIs<DayPlan.Calculated>(less.plan(today)).dailyKcal, 0.005)
        val one = MealSlots(listOf(slot("dinner", 100)))
        assertEquals(
            listOf("dinner"),
            assertIs<DayPlan.Calculated>(puppy.with(one).plan(today)).meals.map { it.slotId },
        )
        assertEquals(puppy.plan(today), puppy.with(puppy.amount).plan(today))
    }

    @Test
    fun `shares must be whole and add up to all of the food`() {
        fun problem(vararg shares: String) =
            FoodMixDraft(shares.withIndex().associate { "${it.index}" to it.value }).problem()
        assertNull(problem("70", "30"))
        assertNull(problem("100", "", "0"))
        assertEquals(FoodMixProblem.SUM, problem("70", "20"))
        assertEquals(FoodMixProblem.SUM, problem("", ""))
        assertEquals(FoodMixProblem.NUMBER, problem("70", "x"))
        assertEquals(FoodMixProblem.TOO_MANY, problem("20", "20", "20", "20", "20"))
        assertEquals(dryAndWet, puppy.toFoodMixDraft(today).check(puppy, today))
        assertNull(FoodMixDraft(mapOf("dry" to "70", "gone" to "30")).check(puppy, today))
    }

    @Test
    fun `changing shares keeps a food change that is under way`() {
        val change = FoodChange.Paused("wet", 20)
        val changing = puppy.with(FoodMix(listOf(FoodPart("dry", 100, change))))
        val mix = FoodMixDraft(mapOf("dry" to "80", "wet" to "20")).check(changing, today)
        assertEquals(FoodMix(listOf(FoodPart("dry", 80, change), FoodPart("wet", 20))), mix)
    }

    @Test
    fun `a deleted food leaves the shares, so that the plan can be mended`() {
        val without = puppy.copy(foods = puppy.foods.map { if (it.id == "wet") it.copy(deleted = true) else it })
        assertEquals(mapOf("dry" to "70"), without.toFoodMixDraft(today).shares)
        assertEquals(FoodMixProblem.SUM, without.toFoodMixDraft(today).problem())
        assertTrue(without.uses("wet", today))
        assertFalse(without.uses("other", today))
    }

    @Test
    fun `only the very first food becomes the whole mix by itself`() {
        val first = food("first", 3_800)
        val empty = record(emptyList())
        assertEquals(FoodMix(listOf(FoodPart("first", 100))), empty.mixForFirstFood(first))
        assertNull(empty.copy(foods = listOf(food("other", 3_800))).mixForFirstFood(first))
        assertNull(puppy.copy(foods = emptyList()).mixForFirstFood(first))
    }

    @Test
    fun `meals are shared equally until somebody changes the shares`() {
        val three = MealSlotsDraft.threeMeals()
        assertEquals(listOf("34", "33", "33"), three.slots.map { it.percent })
        assertEquals(listOf("25", "25", "25", "25"), three.plusMeal().slots.map { it.percent })
        assertEquals(listOf("50", "50"), three.withoutMeal(three.slots[0].slotId).slots.map { it.percent })
        val own =
            MealSlotsDraft(three.slots.zip(listOf("50", "30", "20")) { slot, share -> slot.copy(percent = share) })
        assertEquals(listOf("50", "30", "20", ""), own.plusMeal().slots.map { it.percent })
        assertEquals(listOf("30", "20"), own.withoutMeal(own.slots[0].slotId).slots.map { it.percent })
        for (count in 1..MOST_MEALS) {
            val draft = MealSlotsDraft(List(count) { MealSlotDraft(usual = null, own = "m", time = LocalTime.NOON) })
            assertEquals(100, draft.sharedEqually().sum)
        }
    }

    @Test
    fun `meals need a name and a share, and are stored in the order of the day`() {
        val three = MealSlotsDraft.threeMeals()
        assertEquals(threeUsual, assertNotNull(three.check()).slots.map { it.name })
        assertEquals(threeUsual, assertNotNull(MealSlotsDraft(three.slots.reversed()).check()).slots.map { it.name })
        val slots = assertNotNull(three.check())
        assertTrue(slots.isValid)
        assertEquals(slots, slots.toDraft().check())
        assertEquals(MealSlotsProblem.SUM, three.withoutMeal("none").withPercent("40").problem())
        assertEquals(MealSlotsProblem.PERCENT, three.withPercent("0").problem())
        assertEquals(MealSlotsProblem.NUMBER_OF_MEALS, MealSlotsDraft(emptyList()).problem())
        val unnamed = MealSlotsDraft(three.slots.map { it.copy(usual = null) })
        assertEquals(MealSlotsProblem.NAME, unnamed.problem())
    }

    private val threeUsual = listOf(UsualMeal.BREAKFAST, UsualMeal.LUNCH, UsualMeal.DINNER).map { MealName.Usual(it) }

    private fun MealSlotsDraft.withPercent(percent: String) =
        MealSlotsDraft(slots.mapIndexed { index, slot -> if (index == 0) slot.copy(percent = percent) else slot })

    @Test
    fun `new meals wait until tomorrow, except for a dog's first`() {
        val new = setting(MealSlots(listOf(slot("dinner", 100))), dayOld(84, 9))
        val changed = puppy.copy(settings = puppy.settings + new)
        assertEquals<SettingValue?>(new.value, changed.savedMealSlots)
        assertTrue(changed.mealSlotsWaitUntilTomorrow(today))
        assertFalse(changed.mealSlotsWaitUntilTomorrow(today.plusDays(1)))
        val first = puppy.copy(settings = puppy.settings.filterNot { it.value is MealSlots } + new)
        assertFalse(first.mealSlotsWaitUntilTomorrow(today))
    }
}
