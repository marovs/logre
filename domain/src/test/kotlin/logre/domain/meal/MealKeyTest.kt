package logre.domain.meal

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MealKeyTest {
    private val oslo = ZoneId.of("Europe/Oslo")

    private fun dateAt(
        instant: String,
        zone: ZoneId = oslo,
    ) = MealKey.at(Instant.parse(instant), zone, "dinner").date

    @Test
    fun `id is the date and the slot`() {
        assertEquals("2026-12-28_dinner", MealKey(LocalDate.of(2026, 12, 28), "dinner").id)
    }

    @Test
    fun `the household's midnight starts a new day`() {
        assertEquals(LocalDate.of(2026, 12, 28), dateAt("2026-12-28T22:59:59Z"))
        assertEquals(LocalDate.of(2026, 12, 29), dateAt("2026-12-28T23:00:00Z"))
    }

    @Test
    fun `summer time moves midnight`() {
        assertEquals(LocalDate.of(2026, 6, 30), dateAt("2026-06-30T21:59:59Z"))
        assertEquals(LocalDate.of(2026, 7, 1), dateAt("2026-06-30T22:00:00Z"))
    }

    @Test
    fun `days when the clocks change are still one day`() {
        assertEquals(LocalDate.of(2026, 3, 29), dateAt("2026-03-28T23:00:00Z"))
        assertEquals(LocalDate.of(2026, 3, 29), dateAt("2026-03-29T21:59:59Z"))
        assertEquals(LocalDate.of(2026, 10, 25), dateAt("2026-10-24T22:00:00Z"))
        assertEquals(LocalDate.of(2026, 10, 25), dateAt("2026-10-25T22:59:59Z"))
    }

    @Test
    fun `the household's time zone decides, not the phone's`() {
        val now = "2026-12-28T23:30:00Z"
        assertEquals(LocalDate.of(2026, 12, 29), dateAt(now))
        assertEquals(LocalDate.of(2026, 12, 28), dateAt(now, ZoneId.of("Europe/London")))
    }

    @Test
    fun `slot IDs that would break the document ID are refused`() {
        for (bad in listOf("", "a_b", "a/b", ".", "a b")) {
            assertFailsWith<IllegalArgumentException>(bad) { MealKey(LocalDate.of(2026, 12, 28), bad) }
        }
    }
}
