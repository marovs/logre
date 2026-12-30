package logre.domain.event

import logre.domain.dog.ChangedBy
import logre.domain.dog.differsFrom
import java.time.Duration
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

class SpanDraftTest {
    private val zone = ZoneId.of("Europe/Oslo")
    private val now = Instant.parse("2026-12-28T14:05:37Z")
    private val today = LocalDate.of(2026, 12, 28)
    private val new = EventToLog("id", before = null, at = now, by = "ann", householdZone = zone)
    private val walk = Exercise(ExerciseKind.WALK)
    private val stored =
        Event(
            id = "id",
            startedAt = now.minusSeconds(3_600),
            doneBy = "bo",
            details = Sleep,
            updatedAt = now.minusSeconds(3_000),
            updatedBy = "bo",
        )

    private fun correcting(
        event: Event,
        opened: Instant = now,
    ) = EventToLog("id", event, event.startedAt, "ann", zone, end = event.endedAt ?: opened)

    private fun Instant.at(time: String) =
        atZone(zone)
            .toLocalDate()
            .atTime(LocalTime.parse(time))
            .atZone(zone)
            .toInstant()

    @Test
    fun `one tap starts a nap now, without an end`() {
        val later = now.plusSeconds(20)
        val nap = new.begins(Sleep, later)
        assertEquals(Sleep, nap.details)
        assertEquals(later, nap.startedAt)
        assertNull(nap.endedAt)
        assertEquals("ann" to "id", nap.doneBy to nap.id)
        assertEquals(walk, new.begins(walk, later).details)
    }

    @Test
    fun `a nap that is logged afterwards has an end, which must be after the start`() {
        val draft = new.toSpanDraft(Sleep)
        assertTrue(draft.hasEnd)
        assertEquals(setOf(SpanField.END), new.problems(draft, now))
        assertEquals(setOf(SpanField.END), new.problems(draft.copy(endTime = LocalTime.of(13, 0)), now))
        val nap = assertNotNull(new.check(draft.copy(time = LocalTime.of(13, 0)), now))
        assertEquals(now.at("13:00") to now, nap.startedAt to nap.endedAt)
    }

    @Test
    fun `an activity needs a kind, and may lack an end`() {
        val draft = new.toSpanDraft(null)
        assertFalse(draft.hasEnd)
        assertEquals(setOf(SpanField.KIND), new.problems(draft, now))
        assertNull(new.check(draft, now))
        assertNull(assertNotNull(new.check(draft.copy(details = walk), now)).endedAt)
    }

    @Test
    fun `a nap over midnight has a day for each end, and moving the start moves both`() {
        val draft = new.toSpanDraft(Sleep).copy(time = LocalTime.of(22, 10), endTime = LocalTime.of(7, 0))
        val night = draft.copy(date = today.minusDays(1))
        val nap = assertNotNull(new.check(night, now))
        assertEquals(Duration.ofMinutes(530), Duration.between(nap.startedAt, nap.endedAt))
        val dayBefore = night.startingOn(today.minusDays(2))
        assertEquals(today.minusDays(1), dayBefore.endDate)
        assertEquals(Duration.ofMinutes(530), new.length(dayBefore))
        assertEquals(today.minusDays(1), new.toSpanDraft(Sleep).startingOn(today.minusDays(1)).endDate)
    }

    @Test
    fun `nights when the clock is changed last as long as they did`() {
        for ((sunday, hours) in listOf(LocalDate.of(2026, 3, 29) to 8L, LocalDate.of(2026, 10, 25) to 10L)) {
            val noon = sunday.atTime(12, 0).atZone(zone).toInstant()
            val event = new.copy(at = noon, end = noon)
            val draft =
                event.toSpanDraft(Sleep).copy(
                    date = sunday.minusDays(1),
                    time = LocalTime.of(22, 0),
                    endTime = LocalTime.of(7, 0),
                )
            assertEquals(Duration.ofHours(hours), event.length(draft))
        }
    }

    @Test
    fun `when a time comes twice, the end is the one after the start`() {
        val noon = Instant.parse("2026-10-25T11:00:00Z")
        val event = new.copy(at = noon, end = noon)
        val draft = event.toSpanDraft(Sleep).copy(time = LocalTime.of(2, 50), endTime = LocalTime.of(2, 10))
        assertEquals(Duration.ofMinutes(20), event.length(draft))
        assertEquals(emptySet(), event.problems(draft, noon))
    }

    @Test
    fun `times that nobody changed are kept to the second`() {
        val over = stored.copy(endedAt = now.minusSeconds(61))
        val same = correcting(over).toSpanDraft(null)
        val noted = assertNotNull(correcting(over).check(same.copy(note = "x"), now))
        assertEquals(over.startedAt to over.endedAt, noted.startedAt to noted.endedAt)
        val sameMinute = same.copy(endTime = same.time)
        assertEquals(over.startedAt, correcting(over).check(sameMinute, now)?.endedAt)
    }

    @Test
    fun `an open nap can be ended at any time since, and an end can be taken away`() {
        val draft = correcting(stored).toSpanDraft(null)
        assertFalse(draft.hasEnd)
        assertEquals(now, correcting(stored).check(draft.copy(hasEnd = true), now)?.endedAt)
        val over = stored.copy(endedAt = now)
        val open = correcting(over).toSpanDraft(null).copy(hasEnd = false)
        assertNull(assertNotNull(correcting(over).check(open, now)).endedAt)
    }

    @Test
    fun `a nap that is asked when it ended can't be saved before somebody has said it`() {
        val asked = EventToLog("id", stored, stored.startedAt, "ann", zone, end = stored.startedAt, asksForEnd = true)
        val draft = asked.toSpanDraft(null)
        assertTrue(draft.hasEnd)
        assertEquals(setOf(SpanField.END), asked.problems(draft, now))
        assertNull(asked.check(draft, now))
        val said = draft.copy(endTime = LocalTime.of(14, 40))
        assertEquals(now.at("14:40"), asked.check(said, now)?.endedAt)
        assertEquals(stored, asked.check(draft.copy(hasEnd = false), now))
    }

    @Test
    fun `a time that hasn't come is refused, unless it was logged so`() {
        val draft = new.toSpanDraft(Sleep).copy(time = LocalTime.of(13, 0))
        assertEquals(setOf(SpanField.END_AHEAD), new.problems(draft.copy(endTime = LocalTime.of(23, 0)), now))
        val late = draft.copy(time = LocalTime.of(22, 0), hasEnd = false)
        assertEquals(setOf(SpanField.TIME), new.problems(late, now))
        val ahead = stored.copy(endedAt = now.plusSeconds(600))
        assertEquals(emptySet(), correcting(ahead).problems(correcting(ahead).toSpanDraft(null), now))
    }

    @Test
    fun `an end that is hidden is nothing to lose`() {
        val draft = new.toSpanDraft(walk)
        assertFalse(draft.copy(endTime = LocalTime.of(1, 0)).differsFrom(draft))
        assertTrue(draft.copy(hasEnd = true).differsFrom(draft))
    }

    @Test
    fun `an end from one and a start from another are both kept when they fit`() {
        val mine = stored.copy(startedAt = stored.startedAt.minusSeconds(600))
        val theirs = stored.copy(endedAt = now.minusSeconds(60), updatedAt = now)
        assertFalse(stored.isReplacedBy(mine, theirs))
        assertEquals(stored, stored.comparedWith(mine, theirs, emptySet()))
    }

    @Test
    fun `a start after the end that somebody else has given replaces both`() {
        val mine = stored.copy(startedAt = now.minusSeconds(60))
        val theirs = stored.copy(endedAt = now.minusSeconds(600), updatedAt = now)
        assertTrue(stored.isReplacedBy(mine, theirs))
        val compared = stored.comparedWith(mine, theirs, emptySet())
        assertEquals(theirs.startedAt to theirs.endedAt, compared.startedAt to compared.endedAt)
    }

    @Test
    fun `an end that was never stored is stored with the next correction`() {
        val shown = stored.copy(endedAt = now, updatedAt = now, updatedBy = "ann")
        assertEquals(ChangedBy.NOBODY, stored.changedBy(shown, setOf(stored), "ann"))
        assertNull(shown.asItCame(stored, setOf(stored)).endedAt)
        assertFalse(shown.saysTheSameAs(stored))
        val walked = shown.copy(details = walk)
        val before = stored.copy(details = Exercise(ExerciseKind.PLAY))
        assertEquals(before.details, walked.asItCame(before, setOf(before)).details)
    }
}
