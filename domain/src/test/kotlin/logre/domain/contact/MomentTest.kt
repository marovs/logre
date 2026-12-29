package logre.domain.contact

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MomentTest {
    private val contact = Moment(Instant.parse("2026-12-28T14:02:03.004Z"), Duration.ofHours(10), start = 7)

    /** Some time later, with a clock that somebody has moved by [moved]. */
    private fun later(
        passed: Duration,
        moved: Duration = Duration.ZERO,
    ) = Moment(contact.at + passed + moved, contact.sinceStart + passed, contact.start)

    /** After the phone was turned off, with [on] since it was started again. */
    private fun afterRestart(
        at: Instant,
        on: Duration,
    ) = Moment(at, on, start = 8)

    @Test
    fun `with a clock that nobody touches the time is the one that was stored`() {
        assertEquals(contact.at, contact.seenFrom(later(Duration.ZERO)))
        assertEquals(contact.at, contact.seenFrom(later(Duration.ofDays(3))))
        assertEquals(contact.at, contact.seenFrom(later(Duration.ofHours(1), moved = Duration.ofMillis(-400))))
    }

    @Test
    fun `a clock that was wrong and is put right moves the time along`() {
        for (moved in listOf(Duration.ofHours(-3), Duration.ofHours(3), Duration.ofDays(-400))) {
            val seen = contact.seenFrom(later(Duration.ofHours(1), moved))
            assertEquals(Instant.parse("2026-12-28T14:02:03Z") + moved, seen)
        }
    }

    @Test
    fun `after the phone was turned off, the time is known when it is from before that`() {
        val now = contact.at + Duration.ofHours(5)
        assertEquals(contact.at, contact.seenFrom(afterRestart(now, on = Duration.ofHours(4))))
        assertEquals(contact.at, contact.seenFrom(afterRestart(now, on = Duration.ofHours(5))))
    }

    @Test
    fun `after the phone was turned off, a time from later than that is unknown`() {
        val now = contact.at + Duration.ofHours(5)
        assertNull(contact.seenFrom(afterRestart(now, on = Duration.ofHours(6))))
        assertNull(contact.seenFrom(afterRestart(contact.at - Duration.ofDays(1), on = Duration.ofMinutes(1))))
        assertNull(contact.seenFrom(afterRestart(contact.at, on = Duration.ofMinutes(1))))
    }

    @Test
    fun `a phone that does not tell when it was started is treated as if it had been`() {
        val unknown = contact.copy(start = null)
        val now = later(Duration.ofHours(1)).copy(start = null)
        assertNull(unknown.seenFrom(now))
        assertEquals(contact.at, unknown.seenFrom(now.copy(sinceStart = Duration.ofMinutes(5))))
    }

    @Test
    fun `a time that the phone has not reached yet is unknown`() =
        assertNull(contact.seenFrom(later(Duration.ofSeconds(-1))))

    @Test
    fun `the order does not depend on the clock`() {
        val next = later(Duration.ofSeconds(1), moved = Duration.ofDays(-1))
        assertTrue(contact.isOlderThan(next))
        assertFalse(next.isOlderThan(contact))
        assertFalse(contact.isOlderThan(contact))
        assertFalse(afterRestart(contact.at, Duration.ZERO).isOlderThan(contact))
    }

    @Test
    fun `it can be put right until the phone is started again, and then survives that`() {
        val soon = later(Duration.ofHours(1), moved = Duration.ofHours(-3))
        val right = assertNotNull(contact.putRight(soon))
        assertEquals(contact.at - Duration.ofHours(3), right.at)
        assertNull(right.putRight(soon))
        val restarted = afterRestart(soon.at + Duration.ofHours(2), on = Duration.ofHours(1))
        assertEquals(right.at, right.seenFrom(restarted))
        assertNull(contact.putRight(later(Duration.ofHours(1))))
        assertNull(contact.putRight(restarted))
    }
}
