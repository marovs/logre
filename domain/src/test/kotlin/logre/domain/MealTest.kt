package logre.domain

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
