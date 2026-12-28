package logre.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AppetiteTest {
    private val puppy = fedPuppy()
    private val today: LocalDate = born.plusDays(95)

    /** Everything in each slot is given as planned, and [eaten] says how much of it the dog ate. */
    private fun day(
        daysAgo: Long,
        vararg eaten: Int?,
        dog: DogRecord = puppy,
        change: (MealEntry) -> MealEntry = { it },
    ): List<Meal> {
        val date = today.minusDays(daysAgo)
        val at = date.atTime(18, 0).atZone(oslo).toInstant()
        return dog.mealsOn(date, emptyList()).zip(eaten.toList()) { shown, percent ->
            shown.meal.copy(entries = listOf(change(shown.givenAsPlanned("ann", at).copy(eatenPercent = percent))))
        }
    }

    private fun days(
        vararg daysAgo: Long,
        percent: Int = 90,
        dog: DogRecord = puppy,
    ) = daysAgo.toList().flatMap { day(it, percent, percent, percent, dog = dog) }

    private fun nineOClock(daysAgo: Long) = dayOld(95 - daysAgo.toInt(), hour = 9)

    @Test
    fun `450 of 500 kcal for several days proposes ten percent less, and changes nothing by itself`() {
        val poor = assertNotNull(puppy.poorAppetite(days(1, 2, 3), today))
        assertEquals(PoorAppetite(3, 3, 90, Amount.Calculated(0), Amount.Calculated(-10)), poor)
        assertEquals(Amount.Calculated(0), puppy.amount)
    }

    @Test
    fun `one poor meal, one poor day or two poor days propose nothing`() {
        assertNull(puppy.poorAppetite(day(1, 0, null, null), today))
        assertNull(puppy.poorAppetite(day(1, 0, null, null) + days(2, 3, 4, percent = 100), today))
        assertNull(puppy.poorAppetite(days(1, percent = 0), today))
        assertNull(puppy.poorAppetite(days(1, 2, percent = 50), today))
    }

    @Test
    fun `a meal with nothing noted counts as eaten, also when less than planned was given`() {
        assertNull(puppy.poorAppetite((1L..5L).flatMap { day(it, null, null, null) }, today))
        val less =
            (1L..5L).flatMap { daysAgo ->
                day(daysAgo, null, null, null) { entry ->
                    entry.copy(foods = entry.foods.map { it.copy(grams = it.grams / 2) })
                }
            }
        assertNull(puppy.poorAppetite(less, today))
    }

    @Test
    fun `skipped, unlogged, undone and doubly logged meals are not poor appetite`() {
        val skipped = { entry: MealEntry -> entry.copy(state = MealEntry.State.SKIPPED, foods = emptyList()) }
        assertNull(puppy.poorAppetite((1L..5L).flatMap { day(it, 0, 0, 0, change = skipped) }, today))
        assertNull(puppy.poorAppetite((1L..5L).flatMap { day(it, 0, 0, 0) { e -> e.copy(deleted = true) } }, today))
        assertNull(puppy.poorAppetite(emptyList(), today))
        val twice =
            days(1, 2, 3, 4, 5, percent = 50).map { meal ->
                meal.copy(entries = meal.entries + meal.entries.map { it.copy(by = "bo", key = "bo") })
            }
        assertNull(puppy.poorAppetite(twice, today))
    }

    @Test
    fun `a day counts only when at least half of its food is certain`() {
        val onlyDinner = (1L..5L).flatMap { day(it, 0, 0, 0).takeLast(1) }
        assertNull(puppy.poorAppetite(onlyDinner, today))
        val breakfastAndDinner = (1L..3L).flatMap { day(it, 90, 90, 90).filterIndexed { index, _ -> index != 1 } }
        assertEquals(3, puppy.poorAppetite(breakfastAndDinner, today)?.countedDays)
    }

    @Test
    fun `good days count against the proposal`() {
        val mixed = days(1, 3, 5, percent = 85) + days(2, 4, percent = 100)
        assertNull(puppy.poorAppetite(mixed, today))
        val poorer = assertNotNull(puppy.poorAppetite(days(1, 3, 5, percent = 75) + days(2, 4, percent = 100), today))
        assertEquals(Amount.Calculated(-15), poorer.proposed)
    }

    @Test
    fun `today and days too long ago are left out`() {
        assertNull(puppy.poorAppetite(days(0, 1, 2), today))
        assertNull(puppy.poorAppetite(days(4, 5, 6), today))
        assertNotNull(puppy.poorAppetite(days(3, 4, 5), today))
    }

    @Test
    fun `leftovers from before the amount was changed never lower the food again`() {
        val logged = days(1, 2, 3, 4, 5)

        fun changed(
            daysAgo: Long,
            deleted: Boolean = false,
            value: SettingValue = Amount.Calculated(-5),
        ): DogRecord {
            val at = nineOClock(daysAgo)
            val new = setting(value, from = if (deleted) dayOld(55) else at, deletedAt = at.takeIf { deleted })
            return puppy.copy(settings = puppy.settings + new)
        }
        assertNull(changed(0).poorAppetite(logged, today))
        assertNull(changed(3).poorAppetite(logged, today))
        assertNotNull(changed(4).poorAppetite(logged, today))
        assertNull(changed(1, deleted = true).poorAppetite(logged, today))
        assertNull(changed(1, value = Amount.Calculated(0)).poorAppetite(logged, today))
        assertNull(changed(1, value = dryAndWet).poorAppetite(logged, today))
        assertNotNull(changed(1, value = threeMeals).poorAppetite(logged, today))
    }

    @Test
    fun `leftovers from a much larger plan say nothing about this one`() {
        val logged =
            days(1, 2, 3, 4, 5).map { meal ->
                val entry = meal.entries.single()
                meal.copy(entries = listOf(entry.copy(planned = entry.planned?.copy(dailyKcal = 700))))
            }
        assertNull(puppy.poorAppetite(logged, today))
    }

    @Test
    fun `a food whose energy was corrected starts the count again`() {
        val at = nineOClock(daysAgo = 1)
        val corrected = puppy.copy(foods = puppy.foods.map { it.copy(updatedAt = at) })
        assertNull(corrected.poorAppetite(days(1, 2, 3, 4, 5), today))
    }

    @Test
    fun `the percentage builds on the one that is set, and a fixed amount stays fixed`() {
        val less = fedPuppy(Amount.Calculated(-10))
        assertEquals(Amount.Calculated(-19), less.poorAppetite(days(1, 2, 3, dog = less), today)?.proposed)
        val pinned = fedPuppy(Amount.Pinned(450))
        assertEquals(Amount.Pinned(405), pinned.poorAppetite(days(1, 2, 3, dog = pinned), today)?.proposed)
    }

    @Test
    fun `a large drop is told about, but no smaller amount is proposed`() {
        val poor = assertNotNull(puppy.poorAppetite(days(1, 2, 3, percent = 50), today))
        assertEquals(50, poor.eatenPercent)
        assertNull(poor.proposed)
        assertEquals(Amount.Calculated(-30), puppy.poorAppetite(days(1, 2, 3, percent = 70), today)?.proposed)
        val less = fedPuppy(Amount.Calculated(-25))
        assertNull(assertNotNull(less.poorAppetite(days(1, 2, 3, dog = less), today)).proposed)
    }

    @Test
    fun `nothing smaller is proposed while a lower weight waits, or when the puppy is behind in growth`() {
        val lighter = puppy.copy(weights = puppy.weights + weight(3_300, dayOld(90)))
        assertNotNull(lighter.review?.question)
        assertNull(assertNotNull(lighter.poorAppetite(days(1, 2, 3), today)).proposed)
        val behind = puppy.copy(weights = listOf(weight(2_700, dayOld(84), use = true)))
        assertEquals(Growth.Position.BELOW, behind.growthAt(behind.weights.single())?.position)
        val poor = assertNotNull(behind.poorAppetite(days(1, 2, 3, dog = behind), today))
        assertNull(poor.proposed)
    }

    @Test
    fun `without a plan there is nothing to compare with`() {
        assertNull(puppy.copy(hasUnreadable = true).poorAppetite(days(1, 2, 3), today))
    }
}
