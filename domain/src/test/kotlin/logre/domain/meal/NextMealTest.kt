package logre.domain.meal

import logre.domain.dog.DogRecord
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.fedPuppy
import logre.domain.oslo
import logre.domain.threeMeals
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NextMealTest {
    private val today = LocalDate.of(2026, 3, 10)
    private val yesterday = today.minusDays(1)
    private val threeADay = eating("breakfast" to "07:00", "lunch" to "12:00", "dinner" to "17:00")

    private fun eating(vararg meals: Pair<String, String>): DogRecord {
        val slots =
            meals.mapIndexed { index, (id, time) ->
                val percent = 100 / meals.size + if (index == 0) 100 % meals.size else 0
                MealSlot(id, percent, MealName.Own(id), LocalTime.parse(time))
            }
        val puppy = fedPuppy(MealSlots(slots))
        return puppy.copy(settings = puppy.settings.filter { it.value != threeMeals })
    }

    private fun at(
        time: String,
        date: LocalDate = today,
    ): Instant = date.atTime(LocalTime.parse(time)).atZone(oslo).toInstant()

    private fun entry(
        by: String = "ann",
        state: MealEntry.State = MealEntry.State.GIVEN,
        deleted: Boolean = false,
    ) = MealEntry(by, by, state, at("00:05"), deleted)

    private fun given(
        vararg slots: String,
        date: LocalDate = today,
    ) = slots.map { Meal(MealKey(date, it), listOf(entry())) }

    private val allOfYesterday = given("breakfast", "lunch", "dinner", date = yesterday)

    private fun DogRecord.next(
        now: Instant,
        logged: List<Meal> = emptyList(),
    ) = nextMeal(now, logged)?.meal?.key?.slotId

    private fun DogRecord.saysNotLogged(
        now: Instant,
        logged: List<Meal>,
        date: LocalDate = today,
    ) = mealsOn(date, logged)
        .filter { it.unlogged(now, householdZone) == Unlogged.NOT_LOGGED }
        .map { it.meal.key.slotId }

    @Test
    fun `the examples in the design by day`() {
        data class Example(
            val time: String,
            val logged: List<Meal>,
            val next: String?,
            val notLogged: List<String>,
        )
        val examples =
            listOf(
                Example("06:50", emptyList(), "breakfast", emptyList()),
                Example("09:00", emptyList(), "breakfast", listOf("breakfast")),
                Example("09:30", emptyList(), "lunch", listOf("breakfast")),
                Example("10:00", emptyList(), "lunch", listOf("breakfast")),
                Example("17:20", given("breakfast", "lunch"), "dinner", listOf("dinner")),
                Example("18:30", given("lunch", "dinner"), null, listOf("breakfast")),
            )
        for (example in examples) {
            assertEquals(example.next, threeADay.next(at(example.time), example.logged), "$example")
            assertEquals(example.notLogged, threeADay.saysNotLogged(at(example.time), example.logged), "$example")
        }
    }

    @Test
    fun `the examples in the design by night`() {
        val now = at("00:40")
        val allButDinner = allOfYesterday.dropLast(1)
        assertNull(threeADay.next(now, allButDinner))
        assertEquals(listOf("dinner"), threeADay.saysNotLogged(now, allButDinner, yesterday))
        assertEquals("breakfast", threeADay.next(now, allOfYesterday))
        assertEquals(emptyList(), threeADay.saysNotLogged(now, allOfYesterday, yesterday))
        assertEquals(emptyList(), threeADay.saysNotLogged(now, allOfYesterday))
    }

    @Test
    fun `the later meal takes over exactly halfway`() {
        assertEquals("breakfast", threeADay.next(at("09:30").minusNanos(1)))
        assertEquals("lunch", threeADay.next(at("09:30")))
        assertEquals("lunch", threeADay.next(at("14:30").minusNanos(1)))
        assertEquals("dinner", threeADay.next(at("14:30")))
        assertEquals("dinner", threeADay.next(at("23:59")))
    }

    @Test
    fun `a meal says not logged from the moment it was planned for`() {
        val lunch = threeADay.mealsOn(today, emptyList())[1]
        assertEquals(Unlogged.NOT_GIVEN_YET, lunch.unlogged(at("12:00").minusNanos(1), oslo))
        assertEquals(Unlogged.NOT_LOGGED, lunch.unlogged(at("12:00"), oslo))
    }

    @Test
    fun `any missing meal from yesterday stops the highlight until four`() {
        for (missing in allOfYesterday) {
            val logged = allOfYesterday - missing
            assertNull(threeADay.next(at("00:00"), logged))
            assertNull(threeADay.next(at("03:59"), logged))
            assertEquals("breakfast", threeADay.next(at("04:00"), logged))
        }
        val undone = allOfYesterday.dropLast(1) + Meal(MealKey(yesterday, "dinner"), listOf(entry(deleted = true)))
        assertNull(threeADay.next(at("00:40"), undone))
    }

    @Test
    fun `meals from before anybody chose the day's meals don't stop the highlight at night`() {
        val chosen = threeADay.settings.map { if (it.value is MealSlots) it.copy(effectiveFrom = at("00:10")) else it }
        assertEquals("breakfast", threeADay.copy(settings = chosen).next(at("00:40")))
    }

    private val ann = entry("ann")
    private val bo = entry("bo")
    private val both = Meal(MealKey(today, "lunch"), listOf(ann, bo))

    private fun answered(answer: Resolution.Answer) =
        both.copy(resolution = (both.status as MealStatus.LoggedBySeveral).answered(answer, "ann", at("12:30")))

    @Test
    fun `everything that is logged counts, however it was logged`() {
        val key = both.key
        val logs =
            listOf(
                both,
                answered(Resolution.Answer.SAME),
                answered(Resolution.Answer.TWICE),
                Meal(key, listOf(ann)),
                Meal(key, listOf(ann.copy(deleted = true), bo)),
                Meal(key, listOf(entry(state = MealEntry.State.SKIPPED))),
                Meal(key, hasUnreadable = true),
                Meal(key, listOf(ann.copy(deleted = true)), hasUnreadable = true),
            )
        for (lunch in logs) {
            assertEquals("dinner", threeADay.next(at("07:00"), listOf(lunch)), "$lunch")
            assertEquals("dinner", threeADay.next(at("12:00"), listOf(lunch)), "$lunch")
            assertNull(threeADay.mealsOn(today, listOf(lunch))[1].unlogged(at("12:00"), oslo), "$lunch")
        }
    }

    @Test
    fun `an undone log counts as nothing`() {
        val undone = Meal(both.key, listOf(ann.copy(deleted = true), bo.copy(deleted = true)))
        assertEquals("lunch", threeADay.next(at("12:10"), listOf(undone)))
        assertEquals("breakfast", threeADay.next(at("07:10"), listOf(undone)))
        assertEquals(listOf("breakfast", "lunch"), threeADay.saysNotLogged(at("12:10"), listOf(undone)))
    }

    @Test
    fun `of two meals at the same time the lower one is next, and never the upper one after it`() {
        val twins = eating("first" to "12:00", "second" to "12:00")
        assertEquals("second", twins.next(at("08:00")))
        assertEquals("second", twins.next(at("12:00")))
        assertEquals("second", twins.next(at("12:00"), given("first")))
        assertNull(twins.next(at("12:00"), given("second")))
    }

    @Test
    fun `one meal a day is next until it is logged`() {
        val once = eating("dinner" to "17:00")
        for (time in listOf("04:00", "17:00", "23:59")) {
            assertEquals("dinner", once.next(at(time)))
            assertNull(once.next(at(time), given("dinner")))
        }
    }

    @Test
    fun `without meals nothing is next`() {
        val noMeals = threeADay.copy(settings = threeADay.settings.filter { it.value !is MealSlots })
        assertNull(noMeals.next(at("12:00")))
        assertNull(noMeals.next(at("00:40")))
        assertNull(noMeals.next(at("12:00"), given("old")))
    }

    @Test
    fun `without a calculation a meal is still next, and has no amount`() {
        val next = assertNotNull(threeADay.copy(weights = emptyList()).nextMeal(at("12:00"), emptyList()))
        assertEquals("lunch", next.meal.key.slotId)
        assertNull(next.planned)
    }

    @Test
    fun `a log of a meal that is no longer in the plan leaves nothing next that day`() {
        val old = given("old")
        for (time in listOf("06:00", "12:00", "23:00")) {
            assertNull(threeADay.next(at(time), old))
            assertNull(threeADay.next(at(time), old + given("breakfast")))
        }
        val undone = listOf(Meal(MealKey(today, "old"), listOf(entry(deleted = true))))
        assertEquals("lunch", threeADay.next(at("12:00"), undone))
        assertEquals("lunch", threeADay.next(at("12:00"), given("old", date = yesterday)))
    }

    @Test
    fun `a meal without a planned time is never said to be on its way`() {
        val gone = ShownMeal(Meal(MealKey(today, "old")), slot = null, planned = null)
        assertEquals(Unlogged.NOT_LOGGED, gone.unlogged(at("06:00"), oslo))
    }

    @Test
    fun `the household's clock decides, not the phone's`() {
        val now = at("00:40")
        assertEquals(yesterday, now.atZone(ZoneId.of("America/New_York")).toLocalDate())
        assertEquals(
            today,
            threeADay
                .nextMeal(now, allOfYesterday)
                ?.meal
                ?.key
                ?.date,
        )
        val away = threeADay.copy(householdZone = ZoneId.of("America/New_York"))
        assertNull(away.next(now, allOfYesterday))
    }

    @Test
    fun `halfway is measured in real hours on the nights when the clock changes`() {
        val early = eating("early" to "01:00", "late" to "05:00")
        for ((date, halfway) in listOf(
            "2026-03-29" to "2026-03-29T01:30:00Z",
            "2026-10-25" to "2026-10-25T01:30:00Z",
        )) {
            val logged = given("early", "late", date = LocalDate.parse(date).minusDays(1))
            assertEquals("early", early.next(Instant.parse(halfway).minusNanos(1), logged), date)
            assertEquals("late", early.next(Instant.parse(halfway), logged), date)
        }
    }

    @Test
    fun `a meal in the hour that is skipped or repeated has one time`() {
        val night = eating("night" to "02:30")
        for ((date, planned) in listOf(
            "2026-03-29" to "2026-03-29T01:30:00Z",
            "2026-10-25" to "2026-10-25T00:30:00Z",
        )) {
            val meal = night.mealsOn(LocalDate.parse(date), emptyList()).single()
            assertEquals(Unlogged.NOT_GIVEN_YET, meal.unlogged(Instant.parse(planned).minusNanos(1), oslo), date)
            assertEquals(Unlogged.NOT_LOGGED, meal.unlogged(Instant.parse(planned), oslo), date)
        }
    }

    @Test
    fun `whatever is logged, the next meal comes after it and none left is closer`() {
        val slots = listOf("breakfast" to "07:00", "lunch" to "12:00", "dinner" to "17:00", "supper" to "21:00")
        val record = eating(*slots.toTypedArray())
        val beforeToday = given(*slots.map { it.first }.toTypedArray(), date = yesterday)
        for (combination in 0 until 16) {
            val done = slots.indices.filter { combination and (1 shl it) != 0 }
            val logged = beforeToday + given(*done.map { slots[it].first }.toTypedArray())
            val left = slots.indices.filter { it > (done.maxOrNull() ?: -1) }
            for (minute in 0 until 24 * 60 step 5) {
                val time = LocalTime.MIN.plusMinutes(minute.toLong())
                val distance = { index: Int ->
                    kotlin.math.abs(
                        LocalTime.parse(slots[index].second).toSecondOfDay() / 60 - minute,
                    )
                }
                val next = record.next(at(time.toString()), logged)?.let { id -> slots.indexOfFirst { it.first == id } }
                if (left.isEmpty()) {
                    assertNull(next)
                } else {
                    assertTrue(next in left, "$time $done gave $next")
                    assertEquals(left.filter { distance(it) == left.minOf(distance) }.max(), next, "$time $done")
                }
            }
        }
    }
}
