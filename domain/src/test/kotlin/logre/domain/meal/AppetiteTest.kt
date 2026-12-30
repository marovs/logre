package logre.domain.meal

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.Growth
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.growthAt
import logre.domain.dog.question
import logre.domain.dryAndWet
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.FoodChangeDraft
import logre.domain.food.StopAt
import logre.domain.food.StopChangeDraft
import logre.domain.food.check
import logre.domain.food.pausedChange
import logre.domain.oslo
import logre.domain.setting
import logre.domain.slot
import logre.domain.threeMeals
import logre.domain.weight
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppetiteTest {
    private val puppy = wide()
    private val today: LocalDate = born.plusDays(95)

    /** Expected to weigh 7 to 9 kg, so that 3.47 kg is inside the area. */
    private fun wide(vararg values: SettingValue): DogRecord = fedPuppy(AdultWeight(7_000, 9_000), *values)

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
        assertEquals(PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10)), poor)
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

    private val halves = MealSlots(listOf(slot("breakfast", 50), slot("dinner", 50)))
    private val dayAndNight = wide(halves)

    /** Breakfast is noted as 75% eaten three days in a row, and [dinner] is what happened to the other half. */
    private fun withDinner(dinner: (Meal, MealEntry) -> Meal): PoorAppetite? {
        val logged =
            (1L..3L).flatMap { daysAgo ->
                val (breakfast, other) = day(daysAgo, 75, null, dog = dayAndNight)
                listOf(breakfast, dinner(other, other.entries.single()))
            }
        return dayAndNight.poorAppetite(logged, today)
    }

    private fun MealEntry.byBo() = copy(by = "bo", key = "bo", doneBy = "bo")

    @Test
    fun `a meal that nobody knows about counts as eaten`() {
        val eaten = assertNotNull(withDinner { meal, _ -> meal })
        assertEquals(Amount.Calculated(-13), eaten.proposed)
        assertEquals(eaten, withDinner { meal, _ -> meal.copy(entries = emptyList()) })
        val skipped = { entry: MealEntry -> entry.copy(state = MealEntry.State.SKIPPED, foods = emptyList()) }
        assertEquals(eaten, withDinner { meal, entry -> meal.copy(entries = listOf(skipped(entry))) })
        assertEquals(eaten, withDinner { meal, entry -> meal.copy(entries = listOf(entry.copy(foods = emptyList()))) })
    }

    @Test
    fun `a day when the dog may have been fed twice never leads to less food`() {
        assertNull(withDinner { meal, entry -> meal.copy(entries = listOf(entry, entry.byBo())) })
        val twice = { meal: Meal, entry: MealEntry ->
            val both = meal.copy(entries = listOf(entry, entry.byBo()))
            val question = both.status as MealStatus.LoggedBySeveral
            both.copy(resolution = question.answered(Resolution.Answer.TWICE, "ann", entry.at))
        }
        assertNull(withDinner(twice))
        assertNull(withDinner { meal, _ -> meal.copy(hasUnreadable = true) })
    }

    @Test
    fun `a day when the dog may have been fed twice counts as eaten beside the poor days`() {
        fun poorDaysAnd(left: Int) =
            days(1, 2, 3, percent = 100 - left) +
                day(4, 50, 50, 50).map { meal ->
                    meal.copy(entries = meal.entries + meal.entries.single().byBo())
                }
        assertNull(puppy.poorAppetite(poorDaysAnd(left = 12), today))
        val poor = assertNotNull(puppy.poorAppetite(poorDaysAnd(left = 20), today))
        assertEquals(15, poor.leftPercent)
        assertEquals(4, poor.countedDays)
    }

    @Test
    fun `a small part of the day that is left is not a poor day`() {
        assertNull(puppy.poorAppetite((1L..5L).flatMap { day(it, null, null, 65) }, today))
        assertNotNull(puppy.poorAppetite((1L..5L).flatMap { day(it, null, null, 50) }, today))
    }

    @Test
    fun `only what was left in the bowl counts when another amount than planned was given`() {
        fun given(
            factor: Double,
            eaten: Int,
        ) = (1L..3L).flatMap { daysAgo ->
            day(daysAgo, eaten, eaten, eaten) { entry ->
                entry.copy(foods = entry.foods.map { it.copy(grams = (it.grams * factor).toInt()) })
            }
        }
        assertNull(puppy.poorAppetite(given(0.8, eaten = 90), today))
        assertEquals(15, puppy.poorAppetite(given(0.6, eaten = 75), today)?.leftPercent)
        assertNull(puppy.poorAppetite(given(1.5, eaten = 75), today))
        assertEquals(25, puppy.poorAppetite(given(1.5, eaten = 50), today)?.leftPercent)
    }

    @Test
    fun `a note counts whoever wrote it, and the highest counts when two differ`() {
        fun same(
            first: Int?,
            second: Int?,
        ) = days(1, 2, 3).map { meal ->
            val entry = meal.entries.single()
            val both =
                meal.copy(
                    entries = listOf(entry.copy(eatenPercent = first), entry.byBo().copy(eatenPercent = second)),
                )
            val question = both.status as MealStatus.LoggedBySeveral
            both.copy(resolution = question.answered(Resolution.Answer.SAME, "ann", entry.at))
        }
        assertEquals(15, puppy.poorAppetite(same(null, 85), today)?.leftPercent)
        assertEquals(15, puppy.poorAppetite(same(85, 85), today)?.leftPercent)
        assertEquals(15, puppy.poorAppetite(same(85, 50), today)?.leftPercent)
        assertEquals(50, puppy.poorAppetite(same(25, 50), today)?.leftPercent)
        assertNull(puppy.poorAppetite(same(100, 50), today))
    }

    @Test
    fun `half left on every poor day is for a vet, however well the dog ate before`() {
        val full = days(4, 5, percent = 100)
        val double = days(4, 5, percent = 100).map { it.copy(entries = it.entries + it.entries.single().byBo()) }
        for (before in listOf(emptyList(), full, double)) {
            for (eaten in listOf(60, 50)) {
                val poor = assertNotNull(puppy.poorAppetite(days(1, 2, 3, percent = eaten) + before, today))
                assertNull(poor.proposed)
                assertEquals(setOf(NoLessFood.TOO_MUCH_LEFT), poor.reasons)
            }
        }
        val less = assertNotNull(puppy.poorAppetite(days(1, 2, 3, percent = 70) + full, today))
        assertEquals(Amount.Calculated(-18), less.proposed)
        assertEquals(emptySet(), less.reasons)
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
        val shares = assertNotNull(changed(1, value = dryAndWet).poorAppetite(logged, today))
        assertNull(shares.proposed)
        assertEquals(setOf(NoLessFood.FOOD_CHANGED_LATELY), shares.reasons)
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

    private fun DogRecord.weighed(
        grams: Int,
        dayOld: Int,
        use: Boolean? = null,
    ) = copy(weights = weights + weight(grams, dayOld(dayOld), use = use))

    private fun DogRecord.poor(date: LocalDate = today): PoorAppetite {
        val daysLater = born.plusDays(95).until(date, ChronoUnit.DAYS)
        return assertNotNull(poorAppetite(days(1 - daysLater, 2 - daysLater, 3 - daysLater, dog = this), date))
    }

    private fun DogRecord.proposal(date: LocalDate = today) = poor(date).proposed

    @Test
    fun `the reason for not offering less is the real one`() {
        fun reasons(
            dog: DogRecord,
            date: LocalDate = today,
        ) = dog.poor(date).also { assertNull(it.proposed) }.reasons
        assertEquals(setOf(NoLessFood.LOST_WEIGHT), reasons(puppy.weighed(3_900, 88).weighed(3_830, 91)))
        assertEquals(setOf(NoLessFood.BEHIND_IN_GROWTH), reasons(puppy, born.plusDays(110)))
        assertEquals(setOf(NoLessFood.LOST_WEIGHT, NoLessFood.WEIGHT_WAITS), reasons(puppy.weighed(3_300, 91)))
        val adult = wide(LifeStage.Adult(8_000, Activity.MODERATE)).copy(weights = emptyList())
        assertEquals(setOf(NoLessFood.BELOW_TARGET), reasons(adult.weighed(7_950, 91, use = true)))
        val lowered = puppy.copy(settings = puppy.settings + setting(Amount.Calculated(-10), dayOld(90)))
        assertEquals(setOf(NoLessFood.NEW_WEIGHT_NEEDED), reasons(lowered))
        assertEquals(setOf(NoLessFood.AT_THE_LIMIT), reasons(wide(Amount.Calculated(-25))))
        assertEquals(setOf(NoLessFood.FAR_ABOVE), reasons(wide(Amount.Pinned(909))))
        assertEquals(setOf(NoLessFood.FAR_ABOVE), reasons(wide(Amount.Calculated(60))))
        val pinned = wide(Amount.Pinned(500)).copy(weights = emptyList())
        assertEquals(setOf(NoLessFood.NEW_WEIGHT_NEEDED, NoLessFood.NOTHING_TO_COMPARE_WITH), reasons(pinned))
        val young = wide(Amount.Pinned(500)).run { copy(dog = dog.copy(birthDate = born.plusDays(50))) }
        assertTrue(NoLessFood.NO_GROWTH_CURVE in reasons(young))
    }

    @Test
    fun `a weight is too old to go by after thirty days, for an adult dog too`() {
        val adult = wide(LifeStage.Adult(8_000, Activity.MODERATE)).copy(weights = emptyList())
        assertNotNull(adult.weighed(8_200, 65, use = true).proposal())
        assertNull(adult.weighed(8_200, 64, use = true).proposal())
        assertEquals(setOf(NoLessFood.NEW_WEIGHT_NEEDED), adult.weighed(8_200, 64, use = true).poor().reasons)
        assertNotNull(adult.weighed(8_200, 20, use = true).weighed(8_100, 90, use = true).proposal())
    }

    @Test
    fun `an amount that is lowered already is lowered again only after the dog has been weighed`() {
        for ((amount, less) in listOf<Pair<Amount, Amount>>(
            Amount.Calculated(-10) to Amount.Calculated(-19),
            Amount.Pinned(450) to Amount.Pinned(405),
        )) {
            val setOnDay60 = wide(amount)
            assertEquals(less, setOnDay60.proposal())
            val setOnDay90 = puppy.copy(settings = puppy.settings + setting(amount, dayOld(90)))
            assertNull(setOnDay90.proposal())
            assertEquals(less, setOnDay90.weighed(3_600, 91).proposal())
            assertNull(setOnDay90.weighed(3_600, 91, use = false).proposal())
        }
        val more = puppy.copy(settings = puppy.settings + setting(Amount.Calculated(10), dayOld(90)))
        assertEquals(Amount.Calculated(-1), more.proposal())
        val twenty = wide(Amount.Calculated(20))
        val eight = twenty.copy(settings = twenty.settings + setting(Amount.Calculated(8), dayOld(90)))
        assertNull(eight.proposal())
        assertEquals(Amount.Calculated(-3), eight.weighed(3_600, 91).proposal())
        val fixedAbove = puppy.copy(settings = puppy.settings + setting(Amount.Pinned(550), dayOld(90)))
        assertEquals(Amount.Pinned(495), fixedAbove.proposal())
    }

    @Test
    fun `a puppy that has lost weight is never offered less`() {
        assertEquals(Amount.Calculated(-10), puppy.weighed(3_700, 91).proposal())
        assertNull(puppy.weighed(3_900, 88).weighed(3_550, 91, use = true).proposal())
        assertNull(puppy.weighed(3_900, 88).weighed(3_830, 91).proposal())
        assertNotNull(
            puppy
                .weighed(3_900, 88)
                .weighed(3_830, 91)
                .weighed(3_950, 93)
                .proposal(),
        )
        assertNotNull(puppy.weighed(3_300, 91, use = false).proposal())
    }

    @Test
    fun `a puppy is compared with what is expected today, not when it was weighed`() {
        assertEquals(Growth.Position.WITHIN, puppy.growthAt(puppy.weights.single())?.position)
        assertNotNull(puppy.proposal())
        assertNull(puppy.proposal(born.plusDays(126)))
        assertNotNull(puppy.weighed(4_600, 125).proposal(born.plusDays(126)))
    }

    @Test
    fun `an adult dog below its target weight is never offered less`() {
        val adult = wide(LifeStage.Adult(3_400, Activity.MODERATE))
        assertNotNull(adult.proposal())
        assertNull(adult.weighed(3_390, 91).proposal())
        assertNotNull(adult.weighed(3_400, 91).proposal())
        assertNull(adult.copy(weights = emptyList()).proposal())
    }

    @Test
    fun `a large drop is told about, but no smaller amount is proposed`() {
        val poor = assertNotNull(puppy.poorAppetite(days(1, 2, 3, percent = 50), today))
        assertEquals(50, poor.leftPercent)
        assertNull(poor.proposed)
        assertEquals(Amount.Calculated(-30), puppy.poorAppetite(days(1, 2, 3, percent = 70), today)?.proposed)
        val less = wide(Amount.Calculated(-25))
        assertNull(assertNotNull(less.poorAppetite(days(1, 2, 3, dog = less), today)).proposed)
    }

    @Test
    fun `nothing smaller is proposed while a lower weight waits`() {
        val lighter = puppy.copy(weights = puppy.weights + weight(3_300, dayOld(90)))
        assertNotNull(lighter.review?.question)
        assertNull(assertNotNull(lighter.poorAppetite(days(1, 2, 3), today)).proposed)
    }

    @Test
    fun `without a plan there is nothing to compare with`() {
        assertNull(puppy.copy(hasUnreadable = true).poorAppetite(days(1, 2, 3), today))
    }

    private val changedOn = 88L

    private fun DogRecord.saves(
        mix: FoodMix?,
        day: Long,
    ) = copy(
        settings =
            settings +
                setting(
                    assertNotNull(mix),
                    born
                        .plusDays(day)
                        .atTime(6, 0)
                        .atZone(oslo)
                        .toInstant(),
                ),
    )

    private fun DogRecord.leaves(on: LocalDate): PoorAppetite? {
        val logged =
            (1L..5L).flatMap { daysAgo ->
                val date = on.minusDays(daysAgo)
                mealsOn(date, emptyList()).map { shown ->
                    val at = date.atTime(18, 0).atZone(oslo).toInstant()
                    shown.meal.copy(entries = listOf(shown.givenAsPlanned("ann", at).copy(eatenPercent = 85)))
                }
            }
        return poorAppetite(logged, on)
    }

    private val changing =
        puppy.copy(foods = puppy.foods + food("new", 4_000), weights = puppy.weights + weight(4_200, dayOld(87))).let {
            it.saves(
                FoodChangeDraft("dry", "new", born.plusDays(changedOn), "7").check(it, born.plusDays(changedOn)),
                changedOn,
            )
        }

    private fun assertSilentUntil(
        lastChange: Long,
        dog: DogRecord,
        from: Long,
    ) {
        for (day in from..lastChange + 5) {
            val poor = assertNotNull(dog.leaves(born.plusDays(day)), "day $day")
            assertNull(poor.proposed)
            assertTrue(NoLessFood.FOOD_CHANGED_LATELY in poor.reasons, "day $day")
        }
        val after = assertNotNull(dog.leaves(born.plusDays(lastChange + 6)))
        assertEquals(emptySet(), after.reasons)
        assertNotNull(after.proposed)
    }

    @Test
    fun `leftovers during a food change, and for five full days after it, never lead to less food`() {
        assertSilentUntil(lastChange = changedOn + 6, changing, from = changedOn + 4)
    }

    @Test
    fun `the five days count from when the shares last changed, also for a pause and a stop`() {
        val third = changedOn + 2
        val paused = changing.saves(changing.pausedChange(born.plusDays(third)), third)
        assertSilentUntil(lastChange = third, paused, from = third + 4)
        for (at in StopAt.entries) {
            val stopped = changing.saves(StopChangeDraft(at).check(changing, born.plusDays(third)), third)
            assertSilentUntil(lastChange = third, stopped, from = third + 4)
        }
    }

    @Test
    fun `a change that is only planned doesn't count`() {
        val later =
            changing.settings.last().copy(
                value =
                    checkNotNull(changing.foodMix).let { mix ->
                        FoodMix(
                            mix.parts.map { part ->
                                part.copy(
                                    change = (part.change as? FoodChange.Running)?.copy(startsOn = born.plusDays(120)),
                                )
                            },
                        )
                    },
            )
        val dog = changing.copy(settings = changing.settings.dropLast(1) + later)
        assertNotNull(assertNotNull(dog.leaves(born.plusDays(changedOn + 4))).proposed)
    }

    /** The advice about the vet stands beside the leftovers, so they must not be forgotten when the plan is changed. */
    @Test
    fun `no change of a food change makes the leftovers go away, only the suggestion of less food`() {
        val fifth = born.plusDays(changedOn + 4)
        val day = changedOn + 4
        val recent = food("recent", 4_000).copy(createdAt = dayOld(92), updatedAt = dayOld(92))
        val plain = puppy.copy(foods = puppy.foods + recent, weights = changing.weights)
        val changes =
            mapOf(
                "paused" to changing.saves(changing.pausedChange(fifth), day),
                "slower" to changing.saves(ChangeDaysDraft("12").check(changing, fifth), day),
                "stopped" to changing.saves(StopChangeDraft(StopAt.OLD_FOOD).check(changing, fifth), day),
                "planned" to
                    plain.saves(FoodChangeDraft("dry", "recent", fifth.plusDays(20), "10").check(plain, fifth), day),
            )
        for ((what, dog) in changes) {
            for (later in 0L..3L) {
                val poor = assertNotNull(dog.leaves(fifth.plusDays(later)), "$what, $later days later")
                assertEquals(5, poor.countedDays)
                assertNull(poor.proposed, "$what, $later days later")
                assertTrue(NoLessFood.FOOD_CHANGED_LATELY in poor.reasons)
            }
        }
    }

    private fun DogRecord.sets(
        percent: Int,
        daysAgo: Long,
        undoneDaysAgo: Long? = null,
    ): DogRecord {
        val undone = undoneDaysAgo?.let(::nineOClock)
        return copy(settings = settings + setting(TreatShare(percent), nineOClock(daysAgo), deletedAt = undone))
    }

    /** What the dog left on the days before the share was changed was measured against the meals it had then. */
    @Test
    fun `no change of what is set aside for treats makes the advice about the vet go away`() {
        val half = days(1, 2, 3, 4, 5, percent = 50)
        val changes =
            (0L..5L).map { puppy.sets(1, it) } + (0L..3L).map { puppy.sets(20, 4, undoneDaysAgo = it) } +
                puppy.sets(20, 3).sets(0, 1)
        for (dog in changes) {
            val poor = assertNotNull(dog.poorAppetite(half, today))
            assertEquals(5 to 50, poor.poorDays to poor.leftPercent)
            assertNull(poor.proposed)
            assertEquals(NoLessFood.TOO_MUCH_LEFT, poor.reasons.first())
        }
    }

    @Test
    fun `leftovers are measured against the meals of that day, whichever way the share was changed`() {
        for ((then, now) in listOf(0 to 20, 20 to 0, 0 to 50, 50 to 0)) {
            val before = puppy.sets(then, daysAgo = 30)
            val after = before.sets(now, daysAgo = 0)
            for (eaten in listOf(50, 75, 85)) {
                val poor = assertNotNull(after.poorAppetite(days(1, 2, 3, 4, 5, percent = eaten, dog = before), today))
                assertEquals(100 - eaten, poor.leftPercent, "$then to $now")
                assertNull(poor.proposed)
                assertTrue(NoLessFood.TREATS_CHANGED_LATELY in poor.reasons)
            }
            assertNull(after.poorAppetite(days(1, 2, 3, 4, 5, percent = 95, dog = before), today), "$then to $now")
        }
    }

    @Test
    fun `less food is suggested again when all the counted days had the share that applies now`() {
        val before = puppy.sets(0, daysAgo = 30)
        for (daysAgo in 0L..6L) {
            val after = before.sets(10, daysAgo)
            val logged =
                (1L..5L).flatMap { day(it, 85, 85, 85, dog = if (it < daysAgo) after else before) }
            val poor = assertNotNull(after.poorAppetite(logged, today))
            assertEquals(if (daysAgo == 6L) emptySet() else setOf(NoLessFood.TREATS_CHANGED_LATELY), poor.reasons)
            assertEquals(if (daysAgo == 6L) Amount.Calculated(-15) else null, poor.proposed)
        }
    }

    @Test
    fun `exactly thirty percent less may be suggested whatever the dog weighs`() {
        for (grams in 3_400..3_900 step 7) {
            val dog = puppy.copy(weights = listOf(weight(grams, dayOld(84))))
            val poor = assertNotNull(dog.poorAppetite(days(1, 2, 3, 4, 5, percent = 70, dog = dog), today))
            assertEquals(emptySet(), poor.reasons, "$grams g")
            assertEquals(Amount.Calculated(-30), poor.proposed, "$grams g")
        }
    }

    /** The meals were logged with the share that applies now, although it was another one in between. */
    @Test
    fun `less food is suggested again only after three poor days since the share was saved`() {
        val logged = days(1, 2, 3, 4, 5, percent = 85)
        for (daysAgo in 0L..4L) {
            for (dog in listOf(puppy.sets(20, 5, undoneDaysAgo = daysAgo), puppy.sets(0, daysAgo))) {
                val poor = assertNotNull(dog.poorAppetite(logged, today))
                assertEquals(if (daysAgo < 4) setOf(NoLessFood.TREATS_CHANGED_LATELY) else emptySet(), poor.reasons)
            }
        }
    }

    @Test
    fun `less food is never suggested when the meals would be far below the estimate after the share for treats`() {
        fun poor(
            share: Int,
            eaten: Int,
        ) = wide(TreatShare(share)).let {
            assertNotNull(it.poorAppetite(days(1, 2, 3, 4, 5, percent = eaten, dog = it), today))
        }
        assertEquals(Amount.Calculated(-10), poor(share = 20, eaten = 90).proposed)
        assertEquals(Amount.Calculated(-30), poor(share = 0, eaten = 70).proposed)
        for ((share, eaten) in listOf(50 to 85, 30 to 90, 20 to 85)) {
            assertEquals(setOf(NoLessFood.AT_THE_LIMIT), poor(share, eaten).reasons)
            assertNull(poor(share, eaten).proposed)
        }
    }
}
