package logre.domain.meal

import logre.domain.born
import logre.domain.dog.DogRecord
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.food.ServedFood
import logre.domain.oslo
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MealLogTest {
    private val puppy = fedPuppy()
    private val today: LocalDate = born.plusDays(90)
    private val now = at(today, 17, 5)

    private fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Instant = date.atTime(hour, minute).atZone(oslo).toInstant()

    private fun dinner(
        date: LocalDate = today,
        entries: List<MealEntry> = emptyList(),
        record: DogRecord = puppy,
    ) = record.mealsOn(date, listOf(Meal(MealKey(date, "dinner"), entries))).last()

    private fun start(
        shown: ShownMeal = dinner(),
        entry: MealEntry? = null,
        now: Instant = this.now,
    ) = puppy.mealToLog(shown, entry, "ann", now)

    @Test
    fun `saving the form untouched logs the planned meal now`() {
        val form = start()
        val later = now.plusSeconds(90)
        val entry = assertNotNull(form.check(form.toDraft(), later))
        assertEquals(dinner().givenAsPlanned("ann", now).copy(loggedAt = later), entry)
    }

    @Test
    fun `other amounts, person and time are stored, and the plan stays as it was`() {
        val form = start()
        val draft = form.toDraft().copy(time = LocalTime.of(16, 30), doneBy = "bo", grams = mapOf("dry" to "20"))
        val entry = assertNotNull(form.check(draft, now))
        assertEquals(at(today, 16, 30), entry.at)
        assertEquals("ann" to "bo", entry.by to entry.doneBy)
        assertEquals(listOf("dry" to 20), entry.foods.map { it.foodId to it.grams })
        assertEquals(dinner().planned, entry.planned)
    }

    @Test
    fun `a food that wasn't planned can be given`() {
        val more = puppy.copy(foods = puppy.foods + food("new", 4_000))
        val form = more.mealToLog(dinner(), null, "ann", now)
        assertEquals("", form.toDraft().grams["new"])
        val entry = assertNotNull(form.check(form.toDraft().copy(grams = mapOf("new" to "50")), now))
        assertEquals(ServedFood("new", "Food new", 50, 4_000), entry.foods.single())
    }

    @Test
    fun `amounts that aren't whole grams, or none at all, are asked about`() {
        val form = start()
        for (grams in listOf("", "0", "6,2", "62 g", "-5", "5001")) {
            val draft = form.toDraft().copy(grams = mapOf("dry" to grams))
            assertEquals(setOf(MealField.GRAMS), form.problems(draft, now), grams)
            assertNull(form.check(draft, now))
        }
    }

    @Test
    fun `without a plan a meal can be logged without amounts`() {
        val form = start(dinner(record = puppy.copy(weights = emptyList())))
        val entry = assertNotNull(form.check(form.toDraft(), now))
        assertEquals(emptyList(), entry.foods)
        assertNull(entry.planned)
    }

    @Test
    fun `a skipped meal has no food, and can be corrected to given`() {
        val form = start()
        val skipped = assertNotNull(form.check(form.toDraft().copy(state = MealEntry.State.SKIPPED), now))
        assertEquals(emptyList(), skipped.foods)
        val again = start(dinner(entries = listOf(skipped)), skipped)
        val given = assertNotNull(again.check(again.toDraft().copy(state = MealEntry.State.GIVEN), now))
        assertEquals(dinner().planned?.foods, given.foods)
    }

    @Test
    fun `a correction that changes nothing keeps everything, to the second`() {
        val entry =
            dinner()
                .givenAsPlanned("bo", at(today, 17).plusSeconds(42))
                .copy(eatenPercent = 50, key = "other")
        val form = start(dinner(entries = listOf(entry)), entry)
        assertEquals(entry, form.check(form.toDraft(), now.plusSeconds(3_600)))
        val skipped = form.check(form.toDraft().copy(state = MealEntry.State.SKIPPED), now)
        assertNull(assertNotNull(skipped).eatenPercent)
    }

    @Test
    fun `an entry without amounts stays without them when something else is corrected`() {
        val old = MealEntry("ann", "ann", MealEntry.State.GIVEN, at(today, 17))
        val form = start(dinner(entries = listOf(old)), old)
        val corrected = assertNotNull(form.check(form.toDraft().copy(doneBy = "bo"), now))
        assertEquals(emptyList(), corrected.foods)
    }

    @Test
    fun `a correction says whether it replaces all the amounts`() {
        val log = start()
        val draft = log.toDraft()
        assertFalse(log.changesFoods(draft.copy(time = LocalTime.of(7, 5), doneBy = "bo")))
        assertTrue(log.changesFoods(draft.copy(grams = draft.grams + (log.foods.first().foodId to "10"))))
        assertTrue(log.changesFoods(draft.copy(state = MealEntry.State.SKIPPED)))
    }

    @Test
    fun `a time that hasn't come yet is refused`() {
        val form = start()
        val draft = form.toDraft().copy(time = LocalTime.of(17, 6))
        assertEquals(setOf(MealField.TIME), form.problems(draft, now))
        assertNull(form.check(draft, now))
    }

    @Test
    fun `a time after midnight belongs to the evening before, for that evening's meal`() {
        val yesterday = today.minusDays(1)
        val night = at(today, 1, 30)
        val form = start(dinner(yesterday), now = night)
        assertEquals(night, assertNotNull(form.check(form.toDraft(), night)).at)
        assertEquals(at(today, 0, 45), form.check(form.toDraft().copy(time = LocalTime.of(0, 45)), night)?.at)
        assertEquals(at(yesterday, 18), form.check(form.toDraft().copy(time = LocalTime.of(18, 0)), night)?.at)
        assertEquals(at(yesterday, 2), form.check(form.toDraft().copy(time = LocalTime.of(2, 0)), night)?.at)
    }

    @Test
    fun `an early breakfast is the same morning`() {
        val breakfast = puppy.mealsOn(today, emptyList()).first()
        val early = breakfast.copy(slot = breakfast.slot?.copy(time = LocalTime.of(7, 0)))
        val form = start(early)
        assertEquals(at(today, 3), form.check(form.toDraft().copy(time = LocalTime.of(3, 0)), now)?.at)
    }

    @Test
    fun `yesterday's meal gets its own time when it is logged in the morning`() {
        val yesterday = today.minusDays(1)
        val form = start(dinner(yesterday), now = at(today, 9))
        assertEquals(at(yesterday, 12), form.check(form.toDraft(), at(today, 9))?.at)
    }

    @Test
    fun `times on the days the clock changes`() {
        val spring = LocalDate.of(2026, 3, 29)
        val form = start(dinner(spring), now = at(spring, 9))
        val gone = form.check(form.toDraft().copy(time = LocalTime.of(2, 30)), at(spring, 9))
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), gone?.at)
        val autumn = LocalDate.of(2026, 10, 25)
        val second = Instant.parse("2026-10-25T01:30:00Z")
        val entry = dinner(autumn).givenAsPlanned("ann", second)
        val correction = start(dinner(autumn, listOf(entry)), entry, at(autumn, 9))
        assertEquals(second, correction.check(correction.toDraft(), at(autumn, 9))?.at)
    }
}
