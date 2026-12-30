package logre.domain.event

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepingTest {
    private val now = Instant.parse("2026-12-28T14:00:00Z")

    private fun ago(minutes: Long) = now.minusSeconds(minutes * 60)

    /** Minutes ago. Without an end the nap still goes on. */
    private fun nap(
        id: String,
        from: Long,
        to: Long? = null,
        details: EventDetails = Sleep,
        deleted: Boolean = false,
    ) = Event(
        id = id,
        startedAt = ago(from),
        doneBy = "ann",
        details = details,
        updatedAt = ago(from),
        updatedBy = "ann",
        deletedAt = now.takeIf { deleted },
        endedAt = to?.let(::ago),
    )

    private fun sleep(vararg events: Event) = events.toList().sleepNow(now)

    private fun List<TimedEvent>.told() = map { it.event.id to it.minutesAgo }

    @Test
    fun `without naps nothing is known`() {
        assertEquals(SleepNow(), sleep())
        assertEquals(SleepNow(), sleep(nap("trip", 10, details = Toilet(pee = true, poop = false))))
    }

    @Test
    fun `a nap that nobody has ended goes on, and one that has ended tells since when the dog is awake`() {
        val asleep = sleep(nap("a", 40), nap("before", 300, 200))
        assertEquals(listOf("a" to 40L), asleep.asleep.told())
        assertNull(asleep.woke)
        val awake = sleep(nap("a", 40, 10), nap("before", 300, 200))
        assertEquals("a" to 10L, awake.woke?.run { event.id to minutesAgo })
        assertTrue(awake.isAwake)
        assertEquals(emptyList(), awake.asleep)
    }

    @Test
    fun `two open naps are never made into one`() {
        val both = sleep(nap("ann", 60), nap("bo", 50))
        assertEquals(listOf("bo" to 50L, "ann" to 60L), both.asleep.told())
        assertEquals(listOf("bo" to 50L), sleep(nap("ann", 60, deleted = true), nap("bo", 50)).asleep.told())
    }

    @Test
    fun `when one of two open naps is ended, the other may be over too`() {
        val one = sleep(nap("ann", 60), nap("bo", 50, 5))
        assertEquals(emptyList(), one.asleep)
        assertEquals(
            "ann",
            one.doubted
                .firstOrNull()
                ?.event
                ?.id,
        )
        assertNull(one.woke)
        assertEquals("bo", sleep(nap("ann", 60, deleted = true), nap("bo", 50, 5)).woke?.event?.id)
    }

    @Test
    fun `the nap that ended last decides, also when naps overlap or are logged late`() {
        assertEquals("long", sleep(nap("long", 180, 60), nap("inside", 150, 120)).woke?.event?.id)
        assertEquals("known", sleep(nap("known", 100, 30), nap("late", 400, 300)).woke?.event?.id)
        assertEquals("late", sleep(nap("known", 100, 30), nap("late", 90, 20)).woke?.event?.id)
    }

    @Test
    fun `a nap that nobody ended is not believed for more than twelve hours`() {
        assertEquals(listOf("night" to 719L), sleep(nap("night", 719)).asleep.told())
        val forgotten = sleep(nap("forgotten", 720))
        assertEquals(emptyList(), forgotten.asleep)
        assertEquals(
            "forgotten",
            forgotten.doubted
                .firstOrNull()
                ?.event
                ?.id,
        )
        assertEquals(listOf("new"), sleep(nap("forgotten", 2_880), nap("new", 10)).asleep.map { it.event.id })
    }

    @Test
    fun `the dog is not said to be awake long after the last nap that was logged`() {
        assertTrue(sleep(nap("a", 900, 719)).isAwake)
        val old = sleep(nap("a", 900, 720))
        assertFalse(old.isAwake)
        assertEquals("a", old.woke?.event?.id)
    }

    @Test
    fun `anything logged after the nap began says that it may be over`() {
        val pee = Toilet(pee = true, poop = false)
        for (details in listOf(pee, Treat("Chew", 45), Exercise(ExerciseKind.WALK))) {
            assertEquals(
                "a",
                sleep(nap("a", 60), nap("later", 30, details = details))
                    .doubted
                    .firstOrNull()
                    ?.event
                    ?.id,
            )
            assertEquals(1, sleep(nap("a", 60), nap("earlier", 90, details = details)).asleep.size)
            assertEquals(1, sleep(nap("a", 60), nap("undone", 30, details = details, deleted = true)).asleep.size)
        }
        val asHeFellAsleep = nap("trip", 57, details = pee)
        assertEquals(1, sleep(nap("a", 60), asHeFellAsleep).asleep.size)
        assertEquals(
            "a",
            sleep(nap("a", 60), nap("walk", 90, 30, Exercise(ExerciseKind.WALK)))
                .doubted
                .firstOrNull()
                ?.event
                ?.id,
        )
    }

    @Test
    fun `up to five minutes ahead is the difference between two clocks`() {
        val asleep = sleep(nap("a", -5))
        assertEquals(listOf("a" to 0L), asleep.asleep.told())
        assertNull(asleep.ahead)
        val awake = sleep(nap("a", 60, -5))
        assertEquals("a" to 0L, awake.woke?.run { event.id to minutesAgo })
        assertNull(awake.ahead)
    }

    @Test
    fun `a time that hasn't come decides nothing, and is told about`() {
        val start = sleep(nap("ahead", -90), nap("known", 60, 30))
        assertEquals(ago(-90), start.ahead)
        assertEquals("known", start.woke?.event?.id)
        assertEquals(emptyList(), start.asleep)
        val end = sleep(nap("ahead", 60, -90), nap("known", 200, 100))
        assertEquals(ago(-90), end.ahead)
        assertEquals(listOf("ahead"), end.asleep.map { it.event.id })
        assertNull(sleep(nap("ahead", -90, deleted = true)).ahead)
    }

    @Test
    fun `only a nap that has begun and isn't ended can be ended, and a doubted one never now`() {
        val over = listOf(nap("over", 90, 80), nap("undone", 40, deleted = true), nap("ahead", -6))
        val both = (over + nap("a", 60) + nap("b", 50)).sleepNow(now)
        assertEquals(listOf("b", "a"), both.open.map { it.id })
        assertEquals(emptyList(), both.doubted)
        val one = sleep(nap("forgotten", 2_880), nap("new", 10), nap("night", 1_500, -90))
        assertEquals(listOf("new", "forgotten"), one.open.map { it.id })
        assertEquals(listOf("new" to 10L), one.asleep.told())
        assertEquals(listOf("night", "forgotten"), one.doubted.map { it.event.id })
        assertEquals(now, nap("a", 60).ended(now).endedAt)
        assertEquals(ago(-3), nap("a", -3).ended(now).endedAt)
    }

    @Test
    fun `every open nap is in sight, and the one that decides`() {
        val naps = listOf(nap("new", 10), nap("open", 200), nap("middle", 300, 250), nap("old", 400, 350))
        assertEquals(listOf("new", "open"), naps.toShowFirst().map { it.id })
        val over = listOf(nap("inside", 150, 120), nap("long", 180, 60))
        assertEquals(listOf("inside", "long"), over.toShowFirst().map { it.id })
    }

    @Test
    fun `time asleep is real time, also when the clock is changed`() {
        val zone = ZoneId.of("Europe/Oslo")

        fun at(
            date: LocalDate,
            hour: Int,
        ) = date.atTime(LocalTime.of(hour, 0)).atZone(zone).toInstant()
        for ((sunday, hours) in listOf(LocalDate.of(2026, 3, 29) to 9L, LocalDate.of(2026, 10, 25) to 11L)) {
            val night = nap("night", 0).copy(startedAt = at(sunday.minusDays(1), 22))
            val morning = at(sunday, 8)
            assertEquals(listOf("night" to hours * 60), listOf(night).sleepNow(morning).asleep.told())
        }
    }

    @Test
    fun `the last activity counts from its end when that is known`() {
        val walk = nap("walk", 90, 20, Exercise(ExerciseKind.WALK))
        val play = nap("play", 40, details = Exercise(ExerciseKind.PLAY))

        fun last(vararg events: Event) = events.toList().lastExercise(now)
        assertEquals("walk" to 20L, last(walk, play).exercise?.run { event.id to minutesAgo })
        assertEquals("play" to 40L, last(walk.copy(endedAt = null), play).exercise?.run { event.id to minutesAgo })
        assertEquals("play", last(walk.copy(deletedAt = now), play).exercise?.event?.id)
        val ahead = last(walk.copy(endedAt = ago(-90)), play)
        assertEquals(ago(-90) to "play", ahead.ahead to ahead.exercise?.event?.id)
        assertEquals(LastExercise(), last(nap("nap", 60)))
    }
}
