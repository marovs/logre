package logre.domain.meal

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.MealSlots
import logre.domain.fedPuppy
import logre.domain.oslo
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YesterdayTest {
    private val puppy = fedPuppy()

    private fun at(
        date: LocalDate,
        time: String,
    ): Instant = date.atTime(LocalTime.parse(time)).atZone(oslo).toInstant()

    @Test
    fun `the night lasts until four on the household's clock, also when the clock changes`() {
        for (date in listOf("2026-03-10", "2026-03-29", "2026-10-25").map(LocalDate::parse)) {
            assertFalse(isNight(at(date.minusDays(1), "23:59"), oslo))
            assertTrue(isNight(at(date, "00:00"), oslo))
            assertTrue(isNight(at(date, "03:59"), oslo))
            assertFalse(isNight(at(date, "04:00"), oslo))
        }
        assertTrue(isNight(Instant.parse("2026-03-29T01:59:59Z"), oslo))
        assertFalse(isNight(Instant.parse("2026-03-29T02:00:00Z"), oslo))
        assertTrue(isNight(Instant.parse("2026-10-25T02:59:59Z"), oslo))
        assertFalse(isNight(Instant.parse("2026-10-25T03:00:00Z"), oslo))
    }

    @Test
    fun `a phone in another time zone sees the household's night`() {
        val now = at(LocalDate.of(2026, 3, 10), "01:00")
        assertEquals(LocalDate.of(2026, 3, 9), now.atZone(ZoneId.of("America/New_York")).toLocalDate())
        assertTrue(isNight(now, oslo))
        assertEquals(
            LocalDate.of(2026, 3, 9),
            puppy
                .yesterdaysMeals(now, emptyList())
                .first()
                .meal.key.date,
        )
    }

    @Test
    fun `one tap gives a meal of today, and one of yesterday only until four on the household's clock`() {
        val today = LocalDate.of(2026, 3, 10)
        val inNewYork = at(today, "03:59").atZone(ZoneId.of("America/New_York")).toLocalDate()
        assertEquals(today.minusDays(1), inNewYork)
        for ((time, days) in listOf("00:00" to 0L..1L, "03:59" to 0L..1L, "04:00" to 0L..0L, "23:59" to 0L..0L)) {
            val possible = (-1L..3L).filter { canBeGiven(today.minusDays(it), at(today, time), oslo) }
            assertEquals(days.toList(), possible, time)
        }
    }

    @Test
    fun `a log at night of a meal that wasn't logged yesterday may be about yesterday`() {
        val today = LocalDate.of(2026, 3, 10)
        val now = at(today, "00:30")
        val yesterday = puppy.yesterdaysMeals(now, emptyList())
        val dinner = puppy.mealsOn(today, emptyList()).last()
        assertEquals(yesterday.last(), puppy.mayBeYesterday(dinner, now, yesterday))
        assertNull(puppy.mayBeYesterday(yesterday.last(), now, yesterday))
        assertNull(puppy.mayBeYesterday(dinner, at(today, "04:00"), yesterday))
        val entry = yesterday.last().givenAsPlanned("ann", now)
        val logged = puppy.yesterdaysMeals(now, listOf(yesterday.last().meal.copy(entries = listOf(entry))))
        assertEquals(3, logged.size)
        assertNull(puppy.mayBeYesterday(dinner, now, logged))
    }

    @Test
    fun `meals from before anybody chose the day's meals were never missed`() {
        val today = LocalDate.of(2026, 3, 10)

        fun missedWhenChosen(at: Instant): Int {
            val settings = puppy.settings.map { if (it.value is MealSlots) it.copy(effectiveFrom = at) else it }
            return puppy.copy(settings = settings).yesterdaysMeals(at(today, "00:30"), emptyList()).size
        }
        assertEquals(0, missedWhenChosen(at(today, "00:10")))
        assertEquals(3, missedWhenChosen(at(today.minusDays(1), "11:00")))
        assertEquals(0, missedWhenChosen(at(today.minusDays(1), "13:00")))
    }

    @Test
    fun `a double log that arrives days later still asks its question`() {
        val entry = MealEntry("ann", "ann", MealEntry.State.GIVEN, dayOld(90))
        val today = born.plusDays(93)

        fun both(
            daysAgo: Long,
            slot: String,
        ) = Meal(MealKey(today.minusDays(daysAgo), slot), listOf(entry, entry.copy(by = "bo", key = "bo")))
        val single = Meal(MealKey(today.minusDays(1), "breakfast"), listOf(entry))
        val logged = listOf(both(3, "dinner"), both(1, "dinner"), both(0, "dinner"), both(1, "gone"), single)
        val asked = fedPuppy().unansweredBefore(today, logged).map { it.meal.key }
        assertEquals(listOf(logged[1], logged[3], logged[0]).map { it.key }, asked)
    }

    @Test
    fun `an answered double log from an earlier day can still be found`() {
        val entry = MealEntry("ann", "ann", MealEntry.State.GIVEN, dayOld(90))
        val today = born.plusDays(93)

        fun answered(
            daysAgo: Long,
            answer: Resolution.Answer,
        ): Meal {
            val both =
                Meal(MealKey(today.minusDays(daysAgo), "dinner"), listOf(entry, entry.copy(by = "bo", key = "bo")))
            val question = both.status as MealStatus.LoggedBySeveral
            return both.copy(resolution = question.answered(answer, "ann", dayOld(92)))
        }
        val same = answered(2, Resolution.Answer.SAME)
        val twice = answered(3, Resolution.Answer.TWICE)
        val single = Meal(MealKey(today.minusDays(4), "dinner"), listOf(entry))
        val logged =
            listOf(
                answered(1, Resolution.Answer.SAME),
                twice,
                same,
                single,
                same.copy(resolution = null, key = same.key.copy(slotId = "lunch")),
            )
        val found = fedPuppy().answeredBefore(today.minusDays(1), logged)
        assertEquals(listOf(same.key, twice.key), found.map { it.meal.key })
    }
}
