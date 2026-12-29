package logre.domain.meal

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MealTest {
    private val key = MealKey(LocalDate.of(2026, 12, 28), "dinner")

    private fun entry(
        by: String,
        at: String,
        deleted: Boolean = false,
    ) = MealEntry(by, by, MealEntry.State.GIVEN, Instant.parse(at), deleted)

    @Test
    fun `a meal without entries is not logged`() {
        assertEquals(MealStatus.NotLogged, Meal(key).status)
    }

    @Test
    fun `one entry is a logged meal`() {
        val a = entry("a", "2026-12-28T16:00:00Z")
        assertEquals(MealStatus.Logged(a), Meal(key, listOf(a)).status)
    }

    @Test
    fun `two entries are both shown, earliest first`() {
        val a = entry("a", "2026-12-28T16:05:00Z")
        val b = entry("b", "2026-12-28T16:00:00Z")
        assertEquals(MealStatus.LoggedBySeveral(listOf(b, a)), Meal(key, listOf(a, b)).status)
    }

    @Test
    fun `an unreadable entry is never hidden`() {
        val a = entry("a", "2026-12-28T16:00:00Z")
        assertEquals(MealStatus.Unreadable, Meal(key, hasUnreadable = true).status)
        assertEquals(MealStatus.Unreadable, Meal(key, listOf(a), hasUnreadable = true).status)
    }

    @Test
    fun `undone entries do not count`() {
        val a = entry("a", "2026-12-28T16:00:00Z", deleted = true)
        val b = entry("b", "2026-12-28T16:05:00Z")
        assertEquals(MealStatus.NotLogged, Meal(key, listOf(a)).status)
        assertEquals(MealStatus.Logged(b), Meal(key, listOf(a, b)).status)
    }

    private val a = entry("a", "2026-12-28T16:00:00Z")
    private val b = entry("b", "2026-12-28T16:05:00Z")
    private val c = entry("c", "2026-12-28T16:10:00Z")

    private fun Meal.answered(answer: Resolution.Answer): Meal {
        val question = assertIs<MealStatus.LoggedBySeveral>(status)
        return copy(resolution = question.answered(answer, "a", Instant.parse("2026-12-28T17:00:00Z")))
    }

    @Test
    fun `the same meal counts once, as the earliest log`() {
        val meal = Meal(key, listOf(b, a))
        assertEquals(MealStatus.Logged(a, listOf(b)), meal.answered(Resolution.Answer.SAME).status)
        assertEquals(MealStatus.GivenTwice(listOf(a, b)), meal.answered(Resolution.Answer.TWICE).status)
    }

    @Test
    fun `conflict 6 - a log that the answer didn't cover brings the question back`() {
        val meal = Meal(key, listOf(a, b)).answered(Resolution.Answer.SAME)
        assertEquals(MealStatus.LoggedBySeveral(listOf(a, b, c)), meal.copy(entries = listOf(a, b, c)).status)
        val again = b.copy(loggedAt = b.loggedAt.plusSeconds(60))
        assertEquals(MealStatus.LoggedBySeveral(listOf(a, again)), meal.copy(entries = listOf(a, again)).status)
    }

    @Test
    fun `an answer survives a correction, and undoing one of the logs`() {
        val meal = Meal(key, listOf(a, b)).answered(Resolution.Answer.TWICE)
        val corrected = b.copy(doneBy = "a", at = b.at.plusSeconds(60))
        assertEquals(MealStatus.GivenTwice(listOf(a, corrected)), meal.copy(entries = listOf(a, corrected)).status)
        assertEquals(MealStatus.Logged(a), meal.copy(entries = listOf(a, b.copy(deleted = true))).status)
    }

    @Test
    fun `a skipped log beside a given one asks nothing, because the dog was fed`() {
        val skipped = a.copy(state = MealEntry.State.SKIPPED)
        assertEquals(MealStatus.Logged(b, listOf(skipped)), Meal(key, listOf(skipped, b)).status)
        assertEquals(MealStatus.Logged(skipped), Meal(key, listOf(skipped)).status)
        assertEquals(MealStatus.LoggedBySeveral(listOf(b, c), listOf(skipped)), Meal(key, listOf(skipped, b, c)).status)
    }
}
