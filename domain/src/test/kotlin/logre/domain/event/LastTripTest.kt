package logre.domain.event

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LastTripTest {
    private val now = Instant.parse("2026-12-28T14:00:00Z")
    private val pee = Toilet(pee = true, poop = false)
    private val nothing = Toilet(pee = false, poop = false)

    private fun trip(
        id: String,
        minutesAgo: Long,
        details: Toilet = pee,
        changedMinutesAgo: Long = minutesAgo,
        deletedHoursAgo: Long? = null,
    ) = Event(
        id = id,
        startedAt = now.minusSeconds(minutesAgo * 60),
        doneBy = "ann",
        details = details,
        updatedAt = now.minusSeconds(changedMinutesAgo * 60),
        updatedBy = "ann",
        deletedAt = deletedHoursAgo?.let { now - Duration.ofHours(it) },
    )

    private fun List<Event>.ids() = map { it.id }

    @Test
    fun `without trips nothing is known`() = assertEquals(LastTrip(), emptyList<Event>().lastTrip(now))

    @Test
    fun `a trip that is logged afterwards is the last one only if it happened last`() {
        val noon = trip("noon", 120)
        val earlier = trip("earlier", 180, changedMinutesAgo = 0)
        val later = trip("later", 60, changedMinutesAgo = 0)
        assertEquals(
            "noon",
            listOf(noon, earlier)
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
        assertEquals(
            "later",
            listOf(noon, earlier, later)
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
    }

    @Test
    fun `a corrected time moves the last trip both ways`() {
        val trips = listOf(trip("a", 60), trip("b", 120))
        assertEquals(
            "a",
            trips
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
        val corrected = trips.map { if (it.id == "a") it.copy(startedAt = now.minusSeconds(180 * 60)) else it }
        assertEquals(
            "b",
            corrected
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
    }

    @Test
    fun `an undone trip doesn't count, and counts again when it is restored`() {
        val undone = trip("a", 10, deletedHoursAgo = 0)
        val before = trip("b", 90)
        assertEquals(
            "b",
            listOf(undone, before)
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
        assertEquals(
            "a",
            listOf(undone.copy(deletedAt = null), before)
                .lastTrip(now)
                .trip
                ?.event
                ?.id,
        )
    }

    @Test
    fun `a trip where nothing happened says when something last did`() {
        val trips = listOf(trip("nothing", 10, nothing), trip("nothing too", 60, nothing), trip("pee", 200))
        val last = trips.lastTrip(now)
        assertEquals("nothing", last.trip?.event?.id)
        assertEquals("pee", last.withResult?.event?.id)
        assertNull(trips.take(2).lastTrip(now).withResult)
        assertNull(trips.drop(2).lastTrip(now).withResult)
    }

    @Test
    fun `an accident counts as something that happened`() {
        val accident = trip("accident", 100, pee.copy(accident = true))
        assertEquals(
            "accident",
            listOf(trip("nothing", 5, nothing), accident)
                .lastTrip(now)
                .withResult
                ?.event
                ?.id,
        )
    }

    @Test
    fun `a small difference between two clocks is no time in the future`() {
        val last = listOf(trip("a", -4)).lastTrip(now)
        assertNull(last.ahead)
        assertEquals(0, last.trip?.minutesAgo)
    }

    @Test
    fun `a time that hasn't come is never the last trip, and is told about`() {
        val last = listOf(trip("ahead", -90), trip("known", 30)).lastTrip(now)
        assertEquals("ahead", last.ahead?.id)
        assertEquals("known", last.trip?.event?.id)
        assertEquals(30, last.trip?.minutesAgo)
        assertNull(listOf(trip("ahead", -90)).lastTrip(now).trip)
        assertNull(listOf(trip("ahead", -90, deletedHoursAgo = 0)).lastTrip(now).ahead)
    }

    @Test
    fun `recent trips are listed newest first, with undone ones for two days`() {
        val trips =
            listOf(
                trip("old", 300),
                trip("gone", 200, deletedHoursAgo = 48),
                trip("undone", 100, deletedHoursAgo = 47),
                trip("new", 1),
            )
        assertEquals(listOf("new", "undone", "old"), trips.recent(now).ids())
    }

    @Test
    fun `what was logged or undone last is shown first beside the last trip`() {
        val trips = listOf(trip("new", 10), trip("middle", 100), trip("old", 300))
        assertEquals(listOf("new"), trips.toShowFirst().ids())
        val logged = trip("logged afterwards", 200, changedMinutesAgo = 0)
        assertEquals(listOf("new", "logged afterwards"), (trips + logged).toShowFirst().ids())
        val undone = trips.first().copy(deletedAt = now, updatedAt = now)
        assertEquals(listOf("new", "middle"), (trips.drop(1) + undone).toShowFirst().ids())
        assertEquals(emptyList(), emptyList<Event>().toShowFirst())
    }
}
