package logre.domain.meal

import logre.domain.fedPuppy
import logre.domain.oslo
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LastFedTest {
    private val today = LocalDate.of(2026, 3, 10)
    private val yesterday = today.minusDays(1)

    private fun at(
        time: String,
        date: LocalDate = today,
    ): Instant = date.atTime(LocalTime.parse(time)).atZone(oslo).toInstant()

    private fun given(
        time: String,
        by: String = "ann",
        date: LocalDate = today,
    ) = MealEntry(by, by, MealEntry.State.GIVEN, at(time, date))

    private fun meal(
        slot: String,
        vararg entries: MealEntry,
        date: LocalDate = today,
    ) = Meal(MealKey(date, slot), entries.toList())

    private fun Meal.answered(answer: Resolution.Answer) =
        copy(resolution = (status as MealStatus.LoggedBySeveral).answered(answer, "ann", at("20:00")))

    private fun lastFed(vararg logged: Meal) = fedPuppy().lastFed(logged.toList())

    private fun assertFed(
        expected: MealEntry?,
        vararg logged: Meal,
    ) {
        for (order in listOf(logged.toList(), logged.reversed())) {
            assertEquals(LastFed(listOfNotNull(expected), mayBeLater = false), fedPuppy().lastFed(order))
        }
    }

    private val breakfast = given("07:05", "bo")
    private val lunch = given("12:10")

    @Test
    fun `it is the log with the latest time, not the last meal in the plan or the last to be logged`() {
        assertFed(lunch, meal("breakfast", breakfast), meal("lunch", lunch))
        val late = breakfast.copy(at = at("12:30"))
        assertFed(late, meal("breakfast", late), meal("lunch", lunch))
        val loggedLater = breakfast.copy(loggedAt = at("18:00"))
        assertFed(lunch, meal("breakfast", loggedLater), meal("lunch", lunch))
        assertFed(lunch, meal("breakfast", given("12:10", "bo").copy(loggedAt = at("12:09"))), meal("lunch", lunch))
    }

    @Test
    fun `it tells who fed the dog, not who logged it`() {
        val forBo = lunch.copy(doneBy = "bo")
        assertEquals("bo", lastFed(meal("lunch", forBo)).entry?.doneBy)
    }

    @Test
    fun `skipped and undone meals never count`() {
        val skipped = lunch.copy(state = MealEntry.State.SKIPPED)
        val undone = lunch.copy(deleted = true)
        assertFed(breakfast, meal("breakfast", breakfast), meal("lunch", skipped))
        assertFed(breakfast, meal("breakfast", breakfast), meal("lunch", undone))
        assertFed(null, meal("lunch", skipped))
        assertFed(null, meal("lunch", undone))
        assertFed(null)
        assertNull(lastFed().entry)
    }

    @Test
    fun `a skipped or undone log beside a given one changes nothing`() {
        val skipped = given("12:20", "bo").copy(state = MealEntry.State.SKIPPED)
        val undone = given("12:30", "cy").copy(deleted = true)
        assertFed(lunch, meal("lunch", lunch, skipped, undone))
    }

    @Test
    fun `it goes back to earlier days, and the time decides across midnight`() {
        val dinner = given("17:02", "bo", yesterday)
        assertFed(dinner, meal("dinner", dinner, date = yesterday))
        val afterMidnight = given("00:40")
        assertFed(
            afterMidnight,
            meal("dinner", afterMidnight, date = yesterday),
            meal("lunch", dinner, date = yesterday),
        )
        val old = given("07:00", date = today.minusDays(4))
        assertFed(old, meal("breakfast", old, date = today.minusDays(4)))
    }

    @Test
    fun `a meal that is no longer in the plan counts`() {
        assertFed(lunch, meal("breakfast", breakfast), meal("old", lunch))
    }

    private val again = given("12:20", "bo")
    private val both = meal("lunch", lunch, again)

    @Test
    fun `the same meal counts as the earliest log, and fed twice as the latest`() {
        assertFed(lunch, both.answered(Resolution.Answer.SAME))
        assertFed(again, both.answered(Resolution.Answer.TWICE))
        val three = meal("lunch", lunch, again, given("12:30", "cy"))
        assertFed(lunch, three.answered(Resolution.Answer.SAME))
        assertFed(three.entries.last(), three.answered(Resolution.Answer.TWICE))
    }

    @Test
    fun `without an answer it says both, and never one of them`() {
        val fed = lastFed(meal("breakfast", breakfast), both)
        assertEquals(listOf(lunch, again), fed.possible)
        assertNull(fed.entry)
        val sameTime = again.copy(at = lunch.at)
        assertEquals(setOf(lunch, sameTime), lastFed(meal("lunch", lunch, sameTime)).possible.toSet())
        val late = both.answered(Resolution.Answer.SAME).copy(entries = both.entries + given("12:30", "cy"))
        assertNull(lastFed(late).entry)
    }

    @Test
    fun `without an answer the possible logs are those that either answer would give`() {
        val meals =
            listOf(
                meal("breakfast", breakfast, given("12:30")),
                meal("lunch", lunch, again),
                meal("dinner", given("06:00"), given("06:30", "bo")),
            )
        val answers = Resolution.Answer.entries
        val either =
            answers.flatMap { a ->
                answers.flatMap { b ->
                    answers.map { c -> lastFed(meals[0].answered(a), meals[1].answered(b), meals[2].answered(c)).entry }
                }
            }
        assertEquals(either.toSet(), lastFed(*meals.toTypedArray()).possible.toSet())
        assertEquals(3, either.toSet().size)
    }

    @Test
    fun `an unanswered meal from before the last one raises no doubt`() {
        assertFed(given("17:00"), both, meal("dinner", given("17:00")))
    }

    @Test
    fun `a meal that can't be read is never used, but says that the dog may have been fed later`() {
        val unreadable = meal("dinner", given("17:00")).copy(hasUnreadable = true)
        assertEquals(LastFed(listOf(lunch), mayBeLater = true), lastFed(meal("lunch", lunch), unreadable))
        assertEquals(LastFed(emptyList(), mayBeLater = true), lastFed(unreadable))
    }

    @Test
    fun `a meal that can't be read stops mattering when the night after it is over`() {
        val unreadable = meal("dinner", date = yesterday).copy(hasUnreadable = true)

        fun mayBeLater(time: String) = lastFed(unreadable, meal("breakfast", given(time))).mayBeLater
        assertTrue(mayBeLater("03:59"))
        assertFalse(mayBeLater("04:00"))
        assertTrue(lastFed(unreadable, meal("lunch", given("12:00", date = yesterday), date = yesterday)).mayBeLater)
    }
}
