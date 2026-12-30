package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.FakeClosedNotices
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeEvents
import logre.app.FakeMeals
import logre.app.FakeMembers
import logre.app.FakeSessions
import logre.app.Samples
import logre.app.TestClock
import logre.app.data.AccessLostException
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.writtenAndRead
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.event.Event
import logre.domain.event.Happened
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.toDraft
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TripsTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val events = FakeEvents(clock)
    private var saved = SavedStateHandle()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today), fedPuppy("Bob", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val meals = FakeMeals()

    private fun TestScope.open(watch: (TodayViewModel) -> Unit = { backgroundScope.launch { it.state.collect {} } }) =
        TodayViewModel(
            FakeSessions(session),
            dogs,
            meals,
            events,
            FakeMembers(),
            FakeClosedNotices(),
            FakeContacts(clock) { testScheduler.currentTime }.follow(),
            clock,
            saved,
        ).also { viewModel ->
            watch(viewModel)
            runCurrent()
        }

    private fun TodayViewModel.ready() = assertNotNull(state.value.ready)

    private fun TodayViewModel.shownEvents() = assertNotNull(ready().shown).events

    private fun TestScope.after(minutes: Long) {
        clock.now = clock.now + Duration.ofMinutes(minutes)
        advanceTimeBy(1.minutes)
        runCurrent()
    }

    private fun stored(dogId: String = "Ada") = events.stored.value[dogId].orEmpty()

    private fun TestScope.log(
        viewModel: TodayViewModel,
        happened: Happened,
        dogId: String = "Ada",
    ) {
        viewModel.trips.open(dogId)
        viewModel.trips.log(happened, isAccident = false, stool = null)
        runCurrent()
    }

    @Test
    fun `two taps log a trip, which shows before the server has answered`() =
        runTest {
            events.server = CompletableDeferred()
            val viewModel = open()
            log(viewModel, Happened.NOTHING)
            val trip = stored().single()
            assertEquals(Toilet(pee = false, poop = false), trip.details)
            assertEquals(clock.now, trip.startedAt)
            assertEquals("ann", trip.doneBy)
            assertEquals(listOf(trip), viewModel.shownEvents().trips)
            assertNull(viewModel.trips.form.value)
            after(130)
            assertEquals(
                130,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
        }

    @Test
    fun `the time is when the answer was tapped, not when the sheet was opened`() =
        runTest {
            val viewModel = open()
            viewModel.trips.open("Ada")
            after(10)
            viewModel.trips.log(Happened.PEE, isAccident = false, stool = null)
            assertEquals(clock.now, stored().single().startedAt)
        }

    @Test
    fun `a second tap on an answer logs nothing more`() =
        runTest {
            events.note = CompletableDeferred()
            val viewModel = open()
            viewModel.trips.open("Ada")
            repeat(2) { viewModel.trips.log(Happened.PEE, isAccident = false, stool = null) }
            events.note.complete(Unit)
            runCurrent()
            assertEquals(1, stored().size)
        }

    @Test
    fun `a sheet that comes back after it was saved stores nothing more`() =
        runTest {
            val viewModel = open()
            viewModel.trips.open("Ada")
            val before = saved.writtenAndRead()
            viewModel.trips.log(Happened.PEE, isAccident = false, stool = null)
            runCurrent()
            saved = before
            val again = open()
            val form = assertNotNull(again.trips.form.value)
            assertTrue(form.isStoredIn(again.ready().shown))
            again.trips.log(Happened.PEE, isAccident = false, stool = null)
            runCurrent()
            assertEquals(1, events.writes)
            assertNull(again.trips.form.value)
        }

    @Test
    fun `a trip is stored on the dog that the sheet was opened for`() =
        runTest {
            val viewModel = open()
            viewModel.select("Bob")
            runCurrent()
            viewModel.trips.open("Ada")
            assertNull(viewModel.trips.form.value)
            log(viewModel, Happened.PEE, "Bob")
            assertEquals(1, stored("Bob").size)

            viewModel.trips.open("Bob")
            viewModel.select("Ada")
            runCurrent()
            assertEquals(emptyList(), viewModel.shownEvents().trips)
            viewModel.trips.log(Happened.POOP, isAccident = false, stool = null)
            runCurrent()
            assertEquals(emptyList(), stored("Ada"))
            assertEquals(1, stored("Bob").size)
            assertEquals(
                "Bob",
                viewModel.trips.form.value
                    ?.dogId,
            )
        }

    @Test
    fun `the page logs an earlier time for somebody else, with what was chosen in the sheet`() =
        runTest {
            log(open(), Happened.PEE)
            val viewModel = open()
            viewModel.trips.open("Ada")
            viewModel.trips.openPage(isAccident = true, stool = Stool.LOOSE)
            val form = assertNotNull(viewModel.trips.form.value)
            assertEquals(true to Stool.LOOSE, form.isAccident to form.stool)
            val draft =
                form.event.toDraft().copy(
                    happened = Happened.POOP,
                    isAccident = true,
                    stool = Stool.LOOSE,
                    time = LocalTime.of(12, 0),
                    doneBy = "bo",
                    note = "Hall",
                )
            viewModel.trips.save(draft)
            runCurrent()
            val trip = stored().single { it.doneBy == "bo" }
            assertEquals(Instant.parse("2026-12-28T11:00:00Z"), trip.startedAt)
            assertEquals("Hall", trip.note)
            assertEquals(
                0,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            assertEquals(2, viewModel.shownEvents().trips.size)
        }

    @Test
    fun `anybody's trip can be undone and restored, also twice as fast`() =
        runTest {
            val bos = Samples.trip("bos", clock.now.minusSeconds(3_600), by = "bo")
            events.put("Ada", bos)
            val viewModel = open()
            events.note = CompletableDeferred()
            repeat(2) { viewModel.trips.undo("Ada", bos) }
            events.note.complete(Unit)
            runCurrent()
            assertEquals(1, events.writes)
            val undone = viewModel.shownEvents()
            assertNull(undone.lastTrip.trip)
            assertTrue(undone.trips.single().deleted)
            viewModel.trips.restore("Ada", undone.trips.single())
            runCurrent()
            assertEquals(
                "bos",
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.event
                    ?.id,
            )
            assertEquals("bo", stored().single().doneBy)
        }

    @Test
    fun `an undone trip can be restored for two days, also when it happened before what is shown`() =
        runTest {
            val old = Samples.trip("old", Instant.parse("2026-12-25T10:00:00Z"), deletedAt = clock.now)
            val gone = Samples.trip("gone", Instant.parse("2026-12-25T11:00:00Z"))
            events.put("Ada", old)
            events.put("Ada", gone)
            val viewModel = open()
            assertEquals(listOf("old"), viewModel.shownEvents().trips.map { it.id })
            after(47 * 60)
            assertEquals(listOf("old"), viewModel.shownEvents().trips.map { it.id })
            after(2 * 60)
            assertEquals(emptyList(), viewModel.shownEvents().trips)
        }

    private fun TodayViewModel.correct(
        trip: Event,
        note: String,
    ) {
        trips.correct("Ada", trip)
        trips.save(
            assertNotNull(trips.form.value)
                .event
                .toDraft()
                .copy(note = note),
        )
    }

    @Test
    fun `a trip that somebody undid while it was corrected stays undone, and comes back with the correction`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600))
            events.put("Ada", trip)
            val viewModel = open()
            viewModel.trips.correct("Ada", trip)
            val draft =
                viewModel.trips.form.value!!
                    .event
                    .toDraft()
                    .copy(note = "Mine")
            events.correct(session.copy(uid = "bo"), "Ada", trip, trip.copy(deletedAt = clock.now))
            runCurrent()
            viewModel.trips.save(draft)
            runCurrent()
            assertTrue(assertNotNull(viewModel.trips.form.value).isWarned)
            assertEquals(null, stored().single().note)
            viewModel.trips.save(draft)
            runCurrent()
            assertNull(viewModel.trips.form.value)
            val now = stored().single()
            assertTrue(now.deleted)
            assertEquals("Mine", now.note)
            viewModel.trips.restore("Ada", now)
            runCurrent()
            assertEquals(
                "Mine",
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.event
                    ?.note,
            )
        }

    @Test
    fun `a correction leaves what somebody else changed alone, also on the second press`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600), Toilet(pee = false, poop = true))
            events.put("Ada", trip)
            val viewModel = open()
            viewModel.trips.correct("Ada", trip)
            val draft =
                viewModel.trips.form.value!!
                    .event
                    .toDraft()
                    .copy(note = "Mine")
            val loose = Toilet(pee = false, poop = true, stool = Stool.LOOSE)
            events.correct(session.copy(uid = "bo"), "Ada", trip, trip.copy(details = loose))
            runCurrent()
            repeat(2) { viewModel.trips.save(draft) }
            runCurrent()
            assertEquals(loose, stored().single().details)
            assertEquals("Mine", stored().single().note)
        }

    @Test
    fun `saving anyway stores the whole answer when somebody else has given another`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600), Toilet(pee = false, poop = true))
            val onlyPee = Toilet(pee = true, poop = false)
            val loose = Toilet(pee = false, poop = true, stool = Stool.LOOSE)
            for ((mine, theirs) in listOf(loose to onlyPee, onlyPee to loose)) {
                events.put("Ada", trip)
                val viewModel = open()
                viewModel.trips.correct("Ada", trip)
                val form = assertNotNull(viewModel.trips.form.value)
                val draft = form.event.copy(before = trip.copy(details = mine)).toDraft()
                events.correct(session.copy(uid = "bo"), "Ada", trip, trip.copy(details = theirs, note = "Bo"))
                runCurrent()
                viewModel.trips.save(draft)
                assertEquals(theirs, stored().single().details)
                viewModel.trips.save(draft)
                runCurrent()
                assertEquals(mine, stored().single().details)
                assertEquals("Bo", stored().single().note)
                saved = SavedStateHandle()
            }
        }

    @Test
    fun `a correction right after another builds on it`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600))
            events.put("Ada", trip)
            val viewModel = open()
            events.note = CompletableDeferred()
            viewModel.correct(trip, "First")
            viewModel.correct(trip, "Second")
            assertNull(viewModel.trips.form.value)
            events.note.complete(Unit)
            runCurrent()
            assertEquals("Second", stored().single().note)
        }

    @Test
    fun `a form comes back for the same trip after the app was ended`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600))
            events.put("Ada", trip)
            val first = open()
            first.trips.correct("Ada", trip)
            saved = saved.writtenAndRead()
            assertEquals(first.trips.form.value, open().trips.form.value)
        }

    @Test
    fun `Today is only up to date when the trips are`() =
        runTest {
            val viewModel = open()
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
            events.isCurrent.value = false
            advanceTimeBy(1.minutes)
            runCurrent()
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `a trip that waits is not sent`() =
        runTest {
            val viewModel = open()
            events.note = CompletableDeferred()
            log(viewModel, Happened.PEE)
            assertFalse(viewModel.ready().sent)
            assertEquals(emptyList(), viewModel.shownEvents().trips)
            events.note.complete(Unit)
            runCurrent()
            assertTrue(viewModel.ready().sent)
        }

    @Test
    fun `a trip that failed is left to the list of what wasn't saved`() =
        runTest {
            val viewModel = open()
            events.note = CompletableDeferred<Unit>().also { it.completeExceptionally(NotNotedException()) }
            log(viewModel, Happened.PEE)
            assertFalse(viewModel.refused.value)
            assertEquals(emptyList(), stored())
        }

    @Test
    fun `a trip that can't be read doesn't make the food uncertain`() =
        runTest {
            events.isIncomplete = true
            val viewModel = open()
            assertFalse(viewModel.ready().incomplete)
            assertTrue(viewModel.shownEvents().incomplete)
        }

    @Test
    fun `the meals never wait for the trips`() =
        runTest {
            events.neverAnswers = true
            val viewModel = open()
            assertEquals(
                3,
                viewModel
                    .ready()
                    .shown
                    ?.meals
                    ?.size,
            )
            assertFalse(viewModel.shownEvents().isRead)
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `the last trip doesn't wait for those that were deleted`() =
        runTest {
            events.put("Ada", Samples.trip("a", clock.now.minusSeconds(600)))
            events.neverAnswersAboutDeleted = true
            val viewModel = open()
            assertEquals(
                10,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `a server that only refuses the trips leaves the rest of Today as it is`() =
        runTest {
            events.isRefused = true
            val viewModel = open()
            assertEquals(
                3,
                viewModel
                    .ready()
                    .shown
                    ?.meals
                    ?.size,
            )
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
            assertFalse(viewModel.ready().incomplete)
            assertTrue(viewModel.shownEvents().run { incomplete && !isRead })
        }

    @Test
    fun `a person who was removed is still told so`() =
        runTest {
            events.isRefused = true
            meals.observeFails = AccessLostException()
            assertEquals(PageState.AccessLost, open().state.value)
        }

    @Test
    fun `the time since the last trip is right when Today comes back and nothing answers`() =
        runTest {
            events.put("Ada", Samples.trip("a", clock.now.minusSeconds(300)))
            var watching: Job? = null
            val viewModel = open { watching = backgroundScope.launch { it.state.collect {} } }
            assertEquals(
                5,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            watching?.cancel()
            advanceTimeBy(1.minutes)
            clock.now += Duration.ofHours(6)
            meals.neverAnswers = true
            events.neverAnswers = true
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertEquals(
                365,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            after(10)
            assertEquals(
                375,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `the trips stay on the screen while they are read again`() =
        runTest {
            events.put("Ada", Samples.trip("a", clock.now.minusSeconds(300)))
            var watching: Job? = null
            val viewModel = open { watching = backgroundScope.launch { it.state.collect {} } }
            events.neverAnswers = true
            viewModel.select("Bob")
            runCurrent()
            assertEquals(emptyList(), viewModel.shownEvents().trips)
            assertFalse(viewModel.shownEvents().isRead)

            events.neverAnswers = false
            viewModel.select("Ada")
            runCurrent()
            assertTrue(viewModel.shownEvents().isRead)
            watching?.cancel()
            advanceTimeBy(1.minutes)
            clock.now += Duration.ofHours(24)
            events.neverAnswers = true
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertEquals(LocalDate.of(2026, 12, 29), viewModel.ready().shown?.date)
            assertEquals(listOf("a"), viewModel.shownEvents().trips.map { it.id })
            assertFalse(viewModel.shownEvents().isRead)
        }

    @Test
    fun `only the trips of the dog on the screen are read`() =
        runTest {
            val viewModel = open()
            assertEquals(setOf("Ada", "Bob"), viewModel.ready().needsAnswer.keys)
            assertEquals(listOf("Ada"), events.observed)
            viewModel.select("Bob")
            runCurrent()
            assertEquals(listOf("Ada", "Bob"), events.observed)
        }

    @Test
    fun `the trips are still there when Today moves to a new day and nothing answers`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T22:50:00Z")
            events.put("Ada", Samples.trip("a", clock.now.minusSeconds(300)))
            val viewModel = open()
            meals.neverAnswers = true
            events.neverAnswers = true
            after(20)
            assertEquals(LocalDate.of(2026, 12, 29), viewModel.ready().shown?.date)
            assertEquals(
                25,
                viewModel
                    .shownEvents()
                    .lastTrip.trip
                    ?.minutesAgo,
            )
            assertEquals(listOf("a"), viewModel.shownEvents().trips.map { it.id })
        }

    @Test
    fun `a correction that comes back can't be saved before the trip has been read`() =
        runTest {
            val trip = Samples.trip("a", clock.now.minusSeconds(3_600))
            events.put("Ada", trip)
            open().trips.correct("Ada", trip)
            saved = saved.writtenAndRead()
            events.neverAnswers = true
            val again = open()
            val form = assertNotNull(again.trips.form.value)
            assertNull(again.ready().dayFor(form))
            again.trips.save(form.event.toDraft().copy(note = "Mine"))
            runCurrent()
            assertEquals(0, events.writes)
            assertEquals(form, again.trips.form.value)
        }

    @Test
    fun `three days of trips are read, from midnight in the household`() {
        assertEquals(Instant.parse("2026-12-25T23:00:00Z"), session.eventsFrom(today))
    }
}
