package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import logre.app.Samples
import logre.app.asReadings
import logre.app.withNothingOnItsWay
import logre.domain.event.Event
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How the events that happened lately and those that were deleted lately become one answer. */
class EventsFromTest {
    private val at = Instant.parse("2026-12-28T12:00:00Z")
    private val new = Samples.trip("new", at)
    private val undone = Samples.trip("undone", at, deletedAt = at)
    private val old = Samples.trip("old", at.minusSeconds(900_000), deletedAt = at)

    private fun read(
        vararg events: Event,
        change: Observed<List<Event>>.() -> Observed<List<Event>> = { this },
    ) = Observed(events.toList(), sent = true, current = true, incomplete = false).change()

    private fun eventsFrom(
        happened: Flow<Observed<List<Event>>>,
        deleted: Flow<Observed<List<Event>>>,
    ) = eventsFrom(happened.asReadings(), deleted.asReadings()) { it.withNothingOnItsWay() }

    private suspend fun last(
        happened: Observed<List<Event>>,
        deleted: Observed<List<Event>>,
    ) = eventsFrom(flowOf(happened), flowOf(deleted)).toList().last()

    private fun refused(error: Exception): Flow<Observed<List<Event>>> = flow { throw error }

    @Test
    fun `it answers at once that nothing has been read`() =
        runTest {
            val never = MutableStateFlow<Observed<List<Event>>?>(null).filterNotNull()
            val first = eventsFrom(never, never).first()
            assertNull(first.value)
            assertFalse(first.current)
            assertFalse(first.incomplete)
        }

    @Test
    fun `the last trips don't wait for the deleted ones, but aren't certain without them`() =
        runTest {
            val never = MutableStateFlow<Observed<List<Event>>?>(null).filterNotNull()
            val read = eventsFrom(flowOf(read(new)), never).first { it.value != null }
            assertEquals(listOf(new), read.value)
            assertFalse(read.current)
            assertNull(eventsFrom(never, flowOf(read(old))).first { it.under.isEmpty() }.value)
        }

    @Test
    fun `an event that both queries find is there once`() =
        runTest {
            val all = last(read(new, undone), read(undone, old))
            assertEquals(listOf("new", "undone", "old"), all.value?.map { it.id })
            assertEquals(listOf("new", "undone", "old"), all.expected?.map { it.id })
            assertTrue(all.sent && all.current && !all.incomplete)
        }

    @Test
    fun `what is true of one query is true of both`() =
        runTest {
            val less = read(old) { copy(sent = false, current = false, incomplete = true, under = setOf(old)) }
            for (all in listOf(last(read(new), less), last(less, read(new)))) {
                assertFalse(all.sent)
                assertFalse(all.current)
                assertTrue(all.incomplete)
                assertEquals(setOf(old), all.under)
            }
        }

    @Test
    fun `a refusal is an answer without events, and never an error`() =
        runTest {
            for (error in listOf(AccessLostException(), NoConnectionException())) {
                val both = listOf(refused(error) to flowOf(read(old)), flowOf(read(new)) to refused(error))
                for ((happened, deleted) in both) {
                    val last = eventsFrom(happened, deleted).toList().last()
                    assertNull(last.value)
                    assertTrue(last.incomplete)
                    assertTrue(last.current)
                }
            }
            assertFailsWith<IllegalStateException> {
                eventsFrom(refused(IllegalStateException()), flowOf(read())).toList()
            }
        }
}
