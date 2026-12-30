package logre.domain.event

import logre.domain.dog.ChangedBy
import logre.domain.dog.differsFrom
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripDraftTest {
    private val zone = ZoneId.of("Europe/Oslo")
    private val now = Instant.parse("2026-12-28T14:05:37Z")
    private val today = LocalDate.of(2026, 12, 28)
    private val new = EventToLog("id", before = null, at = now, by = "ann", householdZone = zone)
    private val draft = new.toDraft().copy(happened = Happened.PEE)
    private val stored =
        Event(
            id = "id",
            startedAt = now.minusSeconds(3_600),
            doneBy = "bo",
            details = Toilet(pee = false, poop = true, stool = Stool.SOFT),
            updatedAt = now.minusSeconds(3_000),
            updatedBy = "bo",
            note = "By the gate",
        )
    private val correction = EventToLog("id", stored, stored.startedAt, by = "ann", householdZone = zone)

    private fun TripDraft.stored(at: Instant = now) = assertNotNull(new.check(this, at))

    @Test
    fun `one tap logs what happened now, by the person who taps`() {
        val later = now.plusSeconds(20)
        for (happened in Happened.entries) {
            val trip = assertNotNull(new.now(happened, isAccident = false, stool = null, now = later))
            assertEquals(Toilet(happened.pee, happened.poop), trip.details)
            assertEquals(later, trip.startedAt)
            assertEquals("ann", trip.doneBy)
            assertEquals("id", trip.id)
            assertNull(trip.note)
        }
        val accident = new.now(Happened.BOTH, isAccident = true, stool = Stool.LOOSE, now = later)
        assertEquals(Toilet(pee = true, poop = true, accident = true, stool = Stool.LOOSE), accident?.details)
    }

    @Test
    fun `what can't be true together is never stored`() {
        assertNull(new.now(Happened.NOTHING, isAccident = true, stool = null, now = now))
        assertNull(new.now(Happened.PEE, isAccident = false, stool = Stool.FIRM, now = now))
        assertNull(new.now(Happened.NOTHING, isAccident = false, stool = Stool.FIRM, now = now))
        val accident = draft.copy(happened = Happened.NOTHING, isAccident = true)
        assertEquals(setOf(TripField.ACCIDENT), new.problems(accident, now))
        assertNull(new.check(accident, now))
    }

    @Test
    fun `somebody has to say what happened`() {
        assertEquals(setOf(TripField.HAPPENED), new.problems(new.toDraft(), now))
        assertNull(new.check(new.toDraft(), now))
    }

    @Test
    fun `an earlier time is in the household's time zone, on the day that was chosen`() {
        val trip = draft.copy(date = today.minusDays(1), time = LocalTime.of(23, 40)).stored()
        assertEquals(Instant.parse("2026-12-27T22:40:00Z"), trip.startedAt)
    }

    @Test
    fun `a time that nobody changed is kept to the second`() {
        assertEquals(now, draft.stored(now.plusSeconds(90)).startedAt)
        assertEquals(stored.startedAt, correction.check(correction.toDraft(), now)?.startedAt)
    }

    @Test
    fun `a time that hasn't come is refused`() {
        assertEquals(setOf(TripField.TIME), new.problems(draft.copy(time = LocalTime.of(15, 6)), now))
        assertEquals(emptySet(), new.problems(draft.copy(time = LocalTime.of(15, 4)), now))
    }

    @Test
    fun `a trip that is ahead of this clock can still be corrected`() {
        val ahead = correction.copy(at = now.plusSeconds(7_200))
        assertEquals(emptySet(), ahead.problems(ahead.toDraft(), now))
    }

    @Test
    fun `a note is trimmed, and may be left out or removed`() {
        assertEquals("Windy", draft.copy(note = " Windy ").stored().note)
        assertNull(draft.copy(note = "  ").stored().note)
        assertNull(correction.check(correction.toDraft().copy(note = ""), now)?.note)
        assertEquals(setOf(TripField.NOTE), new.problems(draft.copy(note = "x".repeat(501)), now))
    }

    @Test
    fun `the stool goes when there was none`() {
        val corrected = correction.check(correction.toDraft().copy(happened = Happened.PEE), now)
        assertEquals(Toilet(pee = true, poop = false), corrected?.details)
        assertFalse(draft.copy(stool = Stool.FIRM).differsFrom(draft))
        assertTrue(draft.copy(happened = Happened.POOP, stool = Stool.FIRM).differsFrom(draft))
    }

    @Test
    fun `a correction leaves an undone trip undone`() {
        val undone = correction.copy(before = stored.copy(deletedAt = now))
        assertEquals(now, undone.check(undone.toDraft(), now)?.deletedAt)
    }

    @Test
    fun `only corrections of the same thing replace each other`() {
        val loose = stored.copy(details = Toilet(pee = false, poop = true, stool = Stool.LOOSE))
        val note = stored.copy(note = "By the door")
        assertFalse(stored.isReplacedBy(corrected = loose, now = note))
        assertTrue(stored.isReplacedBy(corrected = loose.copy(note = "Home"), now = note))
        assertFalse(stored.isReplacedBy(corrected = stored, now = note))
        val onlyPee = stored.copy(details = Toilet(pee = true, poop = false))
        assertTrue(stored.isReplacedBy(corrected = onlyPee, now = loose))
        assertFalse(stored.isReplacedBy(corrected = onlyPee, now = note))
        assertTrue(stored.isReplacedBy(corrected = loose, now = onlyPee))
        assertFalse(stored.isReplacedBy(corrected = stored.copy(note = "Home"), now = onlyPee))
    }

    @Test
    fun `who stored it is no difference, but that it is undone is`() {
        assertTrue(stored.saysTheSameAs(stored.copy(updatedBy = "ann", updatedAt = now)))
        assertFalse(stored.saysTheSameAs(stored.copy(deletedAt = now)))
        assertFalse(stored.saysTheSameAs(stored.copy(startedAt = now)))
    }

    @Test
    fun `a change that is back at what it was built on was never saved`() {
        val mine = stored.copy(note = "Mine", updatedBy = "ann", updatedAt = now)
        val under = setOf(stored)
        assertEquals(ChangedBy.NOBODY, stored.changedBy(mine, under, "ann"))
        assertTrue(mine.asItCame(stored, under).saysTheSameAs(stored))
        val late = stored.copy(note = "Bo", updatedAt = stored.updatedAt.minusSeconds(60))
        assertEquals(ChangedBy.SOMEBODY_ELSE, late.changedBy(mine, under, "ann"))
        assertEquals(mine, mine.asItCame(late, under))
    }

    /** What Bo stored just before keeps its value under the stamp of what this phone stored. */
    @Test
    fun `each part of a trip is judged by itself`() {
        fun Event.toilet(change: Toilet.() -> Toilet) = copy(details = (details as Toilet).change())
        val poop = stored.copy(details = Toilet(pee = false, poop = true))
        val parts =
            listOf<Event.() -> Event>(
                { copy(startedAt = startedAt.minusSeconds(60)) },
                { copy(doneBy = "carl") },
                { copy(note = "Another") },
                { copy(deletedAt = now) },
                { toilet { copy(pee = true) } },
                { toilet { copy(accident = true) } },
                { toilet { copy(stool = Stool.LOOSE) } },
            )
        for ((index, lost) in parts.withIndex()) {
            val mine = poop.lost().copy(updatedBy = "ann", updatedAt = now)
            for ((other, theirs) in parts.withIndex()) {
                if (other == index) continue
                val back = poop.theirs()
                assertEquals(ChangedBy.SOMEBODY_ELSE, back.changedBy(mine, setOf(poop), "ann"), "$index, $other")
                val came = mine.asItCame(back, setOf(poop))
                assertTrue(came.saysTheSameAs(poop), "$index, $other")
            }
            assertEquals(ChangedBy.NOBODY, poop.changedBy(mine, setOf(poop), "ann"), "$index")
            assertTrue(mine.asItCame(poop, setOf(poop)).saysTheSameAs(poop), "$index")
        }
    }
}
