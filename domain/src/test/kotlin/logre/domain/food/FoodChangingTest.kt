package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.SettingValue
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import logre.domain.meal.yesterdaysMeals
import logre.domain.setting
import logre.domain.weight
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodChangingTest {
    private val today: LocalDate = born.plusDays(84)
    private val puppy =
        fedPuppy().let { it.copy(foods = it.foods + food("new", 4_000)) }.saves(FoodMix(listOf(FoodPart("dry", 100))))

    private fun DogRecord.saves(
        value: SettingValue,
        day: Int = 61,
    ) = copy(settings = settings + setting(value, dayOld(day, 9)))

    private fun DogRecord.starts(
        on: LocalDate,
        days: Int,
        from: String = "dry",
        to: String = "new",
    ): DogRecord {
        val mix = FoodChangeDraft(from, to, on, days.toString()).check(this, today)
        return saves(assertNotNull(mix), 62)
    }

    private fun DogRecord.grams(date: LocalDate): Map<String, Int> =
        assertIs<DayPlan.Calculated>(plan(date)).foods.associate { it.foodId to it.grams }

    private fun DogRecord.gotOn(date: LocalDate): Map<String, Int> =
        assertIs<DayPlan.Calculated>(planOfPast(date)).foods.associate { it.foodId to it.grams }

    private fun DogRecord.step(date: LocalDate) = foodMix?.changeOn(date)?.step

    @Test
    fun `day two of four matches the reference case`() {
        val changing = puppy.starts(today, 4)
        val second = today.plusDays(1)
        assertEquals(mapOf("dry" to 65, "new" to 62), changing.grams(second))
        assertEquals(OngoingChange.Step.Day(2, 4), changing.step(second))
        assertEquals(50.0, changing.foodMix?.changeOn(second)?.percent)
    }

    @Test
    fun `the dog gets only the old food before the first day, and only the new one from the last`() {
        val changing = puppy.starts(today.plusDays(2), 4)
        val old = puppy.grams(today)
        assertEquals(old, changing.grams(today))
        assertEquals(old, changing.grams(today.plusDays(1)))
        assertEquals(OngoingChange.Step.Starts(today.plusDays(2), 4), changing.step(today.plusDays(1)))
        assertEquals(mapOf("dry" to 98, "new" to 31), changing.grams(today.plusDays(2)))
        assertEquals(mapOf("new" to 124), changing.grams(today.plusDays(5)))
        assertEquals(OngoingChange.Step.Day(4, 4), changing.step(today.plusDays(5)))
        assertEquals(mapOf("new" to 124), changing.grams(today.plusDays(6)))
        assertNull(changing.step(today.plusDays(6)))
    }

    @Test
    fun `a pause keeps the shares of the day, and the next step comes the day after it is resumed`() {
        val changing = puppy.starts(today, 7)
        val third = today.plusDays(2)
        val paused = changing.saves(assertNotNull(changing.pausedChange(third)), 63)
        val month = third.plusDays(30)
        assertEquals(
            43,
            paused.foodMix
                ?.changeOn(month)
                ?.percent
                ?.toInt(),
        )
        assertEquals(paused.grams(third), paused.grams(month))
        assertEquals(4, paused.changeDaysLeft(month))
        val resumed = paused.saves(assertNotNull(ChangeDaysDraft("4").check(paused, month)), 64)
        assertEquals(paused.grams(month), resumed.grams(month))
        assertEquals(OngoingChange.Step.DaysLeft(4), resumed.step(month))
        assertTrue(resumed.grams(month.plusDays(1)).getValue("new") > paused.grams(month).getValue("new"))
        assertEquals(OngoingChange.Step.DaysLeft(0), resumed.step(month.plusDays(4)))
        assertEquals(setOf("new"), resumed.grams(month.plusDays(4)).keys)
        assertNull(resumed.step(month.plusDays(5)))
    }

    @Test
    fun `before it begins there is nothing to pause, and it can be cancelled without another gram`() {
        val waiting = puppy.starts(today.plusDays(3), 5)
        assertNull(waiting.pausedChange(today))
        assertNull(puppy.pausedChange(today))
        val slower = waiting.saves(assertNotNull(ChangeDaysDraft("10").check(waiting, today)), 63)
        assertEquals(OngoingChange.Step.Starts(today.plusDays(3), 10), slower.step(today))
        assertEquals(FoodChangeProblem.DAYS, ChangeDaysDraft("1").problem(waiting, today))
        assertEquals(puppy.foodMix, waiting.cancelledChange(today))
        assertNull(waiting.cancelledChange(today.plusDays(3)))
    }

    @Test
    fun `on the last day there is nothing left to pause or slow down, but it can be stopped`() {
        val changing = puppy.starts(today, 4)
        val last = today.plusDays(3)
        assertNull(changing.pausedChange(last))
        assertEquals(FoodChangeProblem.NOT_CHANGING, ChangeDaysDraft("4").problem(changing, last))
        assertEquals(puppy.foodMix, StopChangeDraft(StopAt.OLD_FOOD).check(changing, last))
        assertEquals(
            FoodChangeProblem.NOT_CHANGING,
            StopChangeDraft(StopAt.OLD_FOOD).problem(changing, last.plusDays(1)),
        )
    }

    @Test
    fun `stopping gives one of the two foods, and leaves the rest of the mix alone`() {
        val both = puppy.saves(FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))))
        val changing = both.starts(today, 7)
        val third = today.plusDays(2)
        assertEquals(both.foodMix, StopChangeDraft(StopAt.OLD_FOOD).check(changing, third))
        val new = assertNotNull(StopChangeDraft(StopAt.NEW_FOOD).check(changing, third))
        assertEquals(mapOf("wet" to 30.0, "new" to 70.0), new.percentPerFood(third))
        assertEquals(FoodChangeProblem.CHOICE, StopChangeDraft().problem(changing, third))
    }

    @Test
    fun `a stopped change can't go back to a food that is deleted or missing`() {
        val changing = puppy.starts(today, 7)
        val deleted = changing.copy(foods = changing.foods.map { if (it.id == "dry") it.copy(deleted = true) else it })
        val missing = changing.copy(foods = changing.foods.filterNot { it.id == "dry" })
        for (record in listOf(deleted, missing)) {
            assertFalse(record.canStopAt(StopAt.OLD_FOOD, today))
            assertTrue(record.canStopAt(StopAt.NEW_FOOD, today))
            assertEquals(FoodChangeProblem.FOOD_DELETED, StopChangeDraft(StopAt.OLD_FOOD).problem(record, today))
            assertIs<DayPlan.NotCalculated>(record.plan(today))
            val stopped = record.saves(assertNotNull(StopChangeDraft(StopAt.NEW_FOOD).check(record, today)), 63)
            assertEquals(setOf("new"), stopped.grams(today).keys)
        }
    }

    @Test
    fun `with several foods only one is changed, also to one that is in the mix already`() {
        val both = puppy.saves(FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))))
        val toNew = both.starts(today, 7)
        val toWet = both.starts(today, 7, to = "wet")
        for (day in 0L..8L) {
            val date = today.plusDays(day)
            assertEquals(both.grams(today)["wet"], toNew.grams(date)["wet"])
            assertEquals(setOf("dry", "wet").takeIf { day < 6 } ?: setOf("wet"), toWet.grams(date).keys)
        }
        val done = today.plusDays(7)
        assertEquals(FoodMix(listOf(FoodPart("wet", 100))), toWet.foodMix?.settledOn(done))
        assertEquals(mapOf("dry" to "", "wet" to "100", "new" to ""), toWet.toFoodMixDraft(done).shares)
    }

    @Test
    fun `corrected energy and a new weight give other grams on the way, and the same shares of the energy`() {
        val changing = puppy.starts(today, 4)
        val second = today.plusDays(1)
        val corrected =
            changing.copy(
                foods =
                    changing.foods.map {
                        if (it.id ==
                            "new"
                        ) {
                            it.copy(kcalPerKg = 5_000)
                        } else {
                            it
                        }
                    },
            )
        assertEquals(mapOf("dry" to 65, "new" to 50), corrected.grams(second))
        val heavier = changing.copy(weights = changing.weights + weight(3_700, dayOld(85, 8)))
        assertTrue(heavier.grams(second).all { (food, grams) -> grams > changing.grams(second).getValue(food) })
        assertEquals(changing.foodMix, heavier.foodMix)
    }

    @Test
    fun `a food in a change can't be deleted until yesterday's meals no longer need it`() {
        val changing = puppy.starts(today, 4)
        val last = today.plusDays(3)
        assertTrue(changing.uses("new", today))
        assertTrue(puppy.starts(today.plusDays(9), 4).uses("new", today))
        assertTrue(changing.uses("dry", last))
        assertFalse(changing.uses("dry", last.plusDays(1)))
        assertTrue(changing.uses("new", last.plusDays(1)))
    }

    @Test
    fun `a meal logged before the change is started the same day keeps what was logged`() {
        val breakfast = puppy.mealsOn(today, emptyList()).first()
        val logged = breakfast.meal.copy(entries = listOf(breakfast.givenAsPlanned("ann", dayOld(84, 7))))
        val changing = puppy.starts(today, 2)
        val (first, second) = changing.mealsOn(today, listOf(logged))
        assertEquals(
            listOf("dry"),
            first.meal.entries
                .single()
                .foods
                .map { it.foodId },
        )
        assertEquals(listOf("dry", "new"), second.planned?.foods?.map { it.foodId })
        val kcal = { record: DogRecord ->
            record.mealsOn(today, emptyList())[1].planned!!.foods.sumOf {
                it.grams *
                    it.kcalPerKg
            }
        }
        assertEquals(kcal(puppy) / 1000.0, kcal(changing) / 1000.0, 5.0)
    }

    @Test
    fun `the steps follow the household's date, also when the clocks change`() {
        for (zone in listOf("Europe/Oslo", "Pacific/Auckland", "America/St_Johns").map(ZoneId::of)) {
            for (start in listOf(LocalDate.of(2026, 3, 27), LocalDate.of(2026, 10, 23), LocalDate.of(2026, 4, 3))) {
                val change = FoodChange.Running("new", start, 5)
                for (day in 0L..4L) {
                    for (time in listOf(0 to 0, 12 to 0, 23 to 59)) {
                        val date = start.plusDays(day)
                        val at = LocalDateTime.of(date, java.time.LocalTime.of(time.first, time.second)).atZone(zone)
                        assertEquals((day + 1) * 20.0, change.percentOn(at.toInstant().atZone(zone).toLocalDate()))
                    }
                }
            }
        }
    }

    @Test
    fun `through starts, pauses and other paces the energy stays, and neither food ever goes back`() {
        val random = Random(11)
        repeat(1_500) {
            val share = random.nextInt(1, 101)
            val mix = FoodMix(listOf(FoodPart("dry", share), FoodPart("wet", 100 - share)).filter { it.percent > 0 })
            val amount =
                if (random.nextBoolean()) {
                    Amount.Pinned(
                        random.nextInt(300, 900),
                    )
                } else {
                    Amount.Calculated(random.nextInt(-20, 60))
                }
            val foods =
                listOf(
                    food("dry", random.nextInt(2_500, 5_000)),
                    food("wet", 900),
                    food("new", random.nextInt(2_500, 5_000)),
                )
            var dog = puppy.copy(foods = foods).saves(mix).saves(amount)
            val to = if (random.nextInt(4) == 0) "wet" else "new"
            dog =
                dog.with(
                    assertNotNull(
                        FoodChangeDraft(
                            "dry",
                            to,
                            today.plusDays(random.nextLong(3)),
                            "${random.nextInt(2, 31)}",
                        ).check(dog, today),
                    ),
                )
            var before = dog.grams(today)
            val dailyKcal = assertIs<DayPlan.Calculated>(dog.plan(today)).dailyKcal
            for (day in 0L..40L) {
                val date = today.plusDays(day)
                repeat(random.nextInt(3)) {
                    val other =
                        if (random.nextBoolean()) {
                            dog.pausedChange(
                                date,
                            )
                        } else {
                            ChangeDaysDraft("${random.nextInt(2, 31)}").check(dog, date)
                        }
                    if (other != null && random.nextInt(4) == 0) dog = dog.with(other)
                }
                val now = dog.grams(date)
                val fed = now.entries.sumOf { (id, grams) -> grams * foods.first { it.id == id }.kcalPerKg / 1000.0 }
                val rounding = now.keys.sumOf { id -> foods.first { it.id == id }.kcalPerKg / 2000.0 }
                assertEquals(dailyKcal, fed, rounding + 1e-6)
                assertTrue(now.values.all { it >= 0 })
                assertTrue((now["dry"] ?: 0) <= (before["dry"] ?: 0), "$before then $now")
                assertTrue((now[to] ?: 0) >= (before[to] ?: 0), "$before then $now")
                before = now
            }
        }
    }

    @Test
    fun `each day until only the new food is left can be shown`() {
        val changing = puppy.starts(today.plusDays(1), 3)
        val days = changing.foodDayByDay(today)
        assertEquals((0L..3L).map { today.plusDays(it) }, days.map { it.date })
        assertEquals(
            listOf(listOf("dry"), listOf("dry", "new"), listOf("dry", "new"), listOf("new")),
            days.map { day ->
                day.foods!!.map { it.foodId }
            },
        )
        assertEquals(1, puppy.foodDayByDay(today).size)
    }

    @Test
    fun `a pause and another pace round the new food up to whole percent today, and never by more`() {
        val dog = puppy.copy(foods = listOf(food("dry", 3_800), food("new", 800))).saves(Amount.Pinned(1_500))
        for (days in 2..30) {
            val changing = dog.starts(today, days)
            for (day in 0L..days - 2L) {
                val date = today.plusDays(day)
                val before = changing.grams(date)
                val exact = assertNotNull(changing.foodMix).percentPerFood(date)
                for (mix in listOf(changing.pausedChange(date), ChangeDaysDraft("5").check(changing, date))) {
                    val after = changing.with(assertNotNull(mix)).grams(date)
                    assertTrue(after.getValue("new") >= before.getValue("new"))
                    assertTrue((after["dry"] ?: 0) <= before.getValue("dry"))
                    val share = assertNotNull(mix).percentPerFood(date).getValue("new")
                    assertTrue(share - exact.getValue("new") in -1e-9..<1.0, "$days days, day $day: $share")
                    if (exact.getValue("new") % 1 == 0.0) assertEquals(before, after)
                }
            }
        }
    }

    @Test
    fun `a change that is rounded up to the whole is over, so nothing hangs at the end`() {
        val change = FoodChange.Running("new", today, 30, fromPercent = 80)
        val changing = puppy.with(FoodMix(listOf(FoodPart("dry", 100, change))))
        val day = today.plusDays(28)
        assertNotNull(changing.step(day))
        assertTrue(changing.isChangeNearlyDone(day))
        assertFalse(changing.isChangeNearlyDone(day.minusDays(1)) && changing.pausedChange(day.minusDays(1)) != null)
        assertNull(changing.pausedChange(day))
        assertNull(ChangeDaysDraft("10").check(changing, day))
        assertNotNull(StopChangeDraft(StopAt.NEW_FOOD).check(changing, day))
        val hanging = puppy.with(FoodMix(listOf(FoodPart("dry", 100, change.copy(fromPercent = 100)))))
        assertNull(hanging.step(today))
        assertEquals(FoodMix(listOf(FoodPart("new", 100))), hanging.foodMix?.settledOn(today))
    }

    /** Yesterday's dinner may be given until four, and what is stored then is what was planned for it. */
    @Test
    fun `a change after midnight leaves yesterday's dinner as it was`() {
        val changing = puppy.starts(today, 4)
        val yesterday = today.plusDays(1)
        val night = today.plusDays(2)
        val before = changing.grams(yesterday)
        val changes =
            listOf(
                changing.pausedChange(night),
                ChangeDaysDraft("5").check(changing, night),
                StopChangeDraft(StopAt.NEW_FOOD).check(changing, night),
                StopChangeDraft(StopAt.OLD_FOOD).check(changing, night),
                FoodMix(listOf(FoodPart("wet", 100))),
            )
        for (mix in changes) {
            val changed = changing.saves(assertNotNull(mix), 86)
            assertEquals(before, changed.gotOn(yesterday))
            assertEquals(changed.foodMix, mix)
            val foods = changed.foods.map { if (changed.needs(it.id, night)) it else it.copy(deleted = true) }
            assertEquals(before, changed.copy(foods = foods).gotOn(yesterday))
        }
        val stopped = changing.saves(FoodMix(listOf(FoodPart("wet", 100))), 86)
        assertFalse(stopped.uses("dry", night))
        assertTrue(stopped.needs("dry", night))
        assertFalse(stopped.needs("dry", night.plusDays(1)))
    }

    @Test
    fun `a change made yesterday without a connection counts for yesterday when it arrives`() {
        val changing = puppy.starts(today, 4)
        val yesterday = today.plusDays(1)
        val late = changing.saves(assertNotNull(StopChangeDraft(StopAt.OLD_FOOD).check(changing, yesterday)), 85)
        assertEquals(puppy.grams(yesterday), late.gotOn(yesterday))
        assertEquals(changing.grams(today), late.gotOn(today))
        val undone = late.settings.last().let { it.copy(deletedAt = dayOld(86, 1), updatedAt = dayOld(86, 1)) }
        val restored = late.copy(settings = late.settings.dropLast(1) + undone)
        assertEquals(puppy.grams(yesterday), restored.gotOn(yesterday))
        assertEquals(changing.grams(yesterday.plusDays(1)), restored.grams(yesterday.plusDays(1)))
    }

    @Test
    fun `a change from a phone with a fast clock applies today, as the page for food says`() {
        val changing = puppy.starts(today, 4)
        val stop = assertNotNull(StopChangeDraft(StopAt.OLD_FOOD).check(changing, today))
        val at = dayOld(85, 0).plusSeconds(1_800)
        val stopped = changing.copy(settings = changing.settings + setting(stop, at))
        assertEquals(stop, stopped.foodMix)
        assertEquals(puppy.grams(today), stopped.grams(today))
        val meals = stopped.mealsOn(today, emptyList()).map { it.planned }
        assertEquals(puppy.mealsOn(today, emptyList()).map { it.planned?.foods }, meals.map { it?.foods })
    }

    @Test
    fun `yesterday's meals are shown with the food from when that day ended`() {
        val changing = puppy.starts(today, 4)
        val yesterday = today.plusDays(1)
        val stopped = changing.saves(FoodMix(listOf(FoodPart("wet", 100))), 86)
        val before = changing.mealsOn(yesterday, emptyList()).map { it.planned }
        assertEquals(before, stopped.yesterdaysMeals(dayOld(86, 1), emptyList()).map { it.planned })
    }
}
