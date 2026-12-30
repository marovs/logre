package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.writtenAndRead
import logre.domain.event.Event
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import logre.domain.event.Sleep
import logre.domain.event.SpanDraft
import logre.domain.event.toSpanDraft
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
class NapsTest {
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

    private fun TestScope.start(viewModel: TodayViewModel) {
        viewModel.naps.open("Ada")
        viewModel.naps.start()
        runCurrent()
    }

    private fun TestScope.end(
        viewModel: TodayViewModel,
        nap: Event = stored().single(),
    ) {
        viewModel.naps.open("Ada")
        viewModel.naps.end(nap)
        runCurrent()
    }

    private fun TodayViewModel.asleep() = shownEvents().sleep.asleep.map { it.event.id to it.minutesAgo }

    @Test
    fun `a nap is started and ended, and shows before the server has answered`() =
        runTest {
            events.server = CompletableDeferred()
            val viewModel = open()
            start(viewModel)
            val nap = stored().single()
            assertEquals(Sleep to clock.now, nap.details to nap.startedAt)
            after(40)
            assertEquals(listOf(nap.id to 40L), viewModel.asleep())
            end(viewModel)
            assertEquals(clock.now, stored().single().endedAt)
            assertNull(viewModel.naps.form.value)
            after(130)
            assertEquals(
                130,
                viewModel
                    .shownEvents()
                    .sleep.woke
                    ?.minutesAgo,
            )
        }

    @Test
    fun `a second tap starts or ends nothing more`() =
        runTest {
            val viewModel = open()
            events.note = CompletableDeferred()
            viewModel.naps.open("Ada")
            repeat(2) { viewModel.naps.start() }
            events.note.complete(Unit)
            runCurrent()
            val nap = stored().single()
            events.note = CompletableDeferred()
            repeat(2) {
                viewModel.naps.open("Ada")
                viewModel.naps.end(nap)
                clock.now += Duration.ofSeconds(1)
            }
            events.note.complete(Unit)
            runCurrent()
            assertEquals(2, events.writes)
            assertEquals(clock.now.minusSeconds(2), stored().single().endedAt)
        }

    @Test
    fun `a sheet that comes back after a nap was started stores nothing more`() =
        runTest {
            val viewModel = open()
            viewModel.naps.open("Ada")
            val before = saved.writtenAndRead()
            viewModel.naps.start()
            runCurrent()
            saved = before
            val again = open()
            again.naps.start()
            runCurrent()
            assertEquals(1, events.writes)
            assertNull(again.naps.form.value)
        }

    @Test
    fun `a nap that somebody else has ended or undone meanwhile stays as they left it`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minusSeconds(3_600))
            val changes = listOf(nap.copy(endedAt = clock.now.minusSeconds(600)), nap.copy(deletedAt = clock.now))
            for (theirs in changes) {
                events.put("Ada", nap)
                val viewModel = open()
                viewModel.naps.open("Ada")
                events.put("Ada", theirs)
                runCurrent()
                viewModel.naps.end(nap)
                runCurrent()
                assertEquals(theirs, stored().single())
                assertNotNull(viewModel.naps.form.value)
                saved = SavedStateHandle()
            }
            assertEquals(0, events.writes)
        }

    @Test
    fun `two open naps are ended or deleted one by one`() =
        runTest {
            val anns = Samples.nap("anns", clock.now.minusSeconds(3_600))
            val bos = Samples.nap("bos", clock.now.minusSeconds(3_000), by = "bo")
            for (nap in listOf(anns, bos)) events.put("Ada", nap)
            val viewModel = open()
            assertEquals(listOf("bos", "anns"), viewModel.asleep().map { it.first })
            viewModel.naps.undo("Ada", bos)
            runCurrent()
            assertEquals(listOf("anns"), viewModel.asleep().map { it.first })
            viewModel.naps.restore("Ada", stored().first { it.id == "bos" })
            runCurrent()
            end(viewModel, bos)
            assertEquals(emptyList(), viewModel.asleep())
            assertEquals(
                "anns",
                viewModel
                    .shownEvents()
                    .sleep.doubted
                    .single()
                    .event
                    .id,
            )
            viewModel.naps.undo("Ada", anns)
            runCurrent()
            assertEquals(
                0,
                viewModel
                    .shownEvents()
                    .sleep.woke
                    ?.minutesAgo,
            )
        }

    private fun TodayViewModel.openCorrection(nap: Event): SpanDraft {
        naps.correct("Ada", nap)
        return assertNotNull(naps.form.value).event.toSpanDraft(null)
    }

    @Test
    fun `a nap that was never ended can get the right end the day after`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minus(Duration.ofHours(26)))
            events.put("Ada", nap)
            val viewModel = open()
            assertEquals(
                "a",
                viewModel
                    .shownEvents()
                    .sleep.doubted
                    .single()
                    .event
                    .id,
            )
            end(viewModel, nap)
            val form = assertNotNull(viewModel.naps.form.value)
            assertTrue(form.isPage)
            val draft = form.event.toSpanDraft(null)
            assertTrue(draft.hasEnd)
            viewModel.naps.save(draft)
            assertNotNull(viewModel.naps.form.value)
            assertEquals(0, events.writes)
            assertEquals(today.minusDays(1), draft.endDate)
            viewModel.naps.save(draft.copy(endTime = LocalTime.of(17, 0)))
            runCurrent()
            assertEquals(Instant.parse("2026-12-27T16:00:00Z"), stored().single().endedAt)
            assertFalse(viewModel.shownEvents().sleep.isAwake)
        }

    @Test
    fun `with one nap that goes on and one forgotten, one tap ends only the first`() =
        runTest {
            val forgotten = Samples.nap("forgotten", clock.now.minus(Duration.ofHours(26)))
            val new = Samples.nap("new", clock.now.minusSeconds(600))
            for (nap in listOf(forgotten, new)) events.put("Ada", nap)
            val viewModel = open()
            assertEquals(listOf("new" to 10L), viewModel.asleep())
            end(viewModel, forgotten)
            assertEquals(
                "forgotten",
                viewModel.naps.form.value
                    ?.event
                    ?.id,
            )
            assertEquals(0, events.writes)
            end(viewModel, new)
            assertNull(viewModel.naps.form.value)
            assertEquals(mapOf("forgotten" to null, "new" to clock.now), stored().associate { it.id to it.endedAt })
        }

    @Test
    fun `a nap that stops being believed while the sheet is open isn't ended now`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minus(Duration.ofMinutes(719)))
            events.put("Ada", nap)
            val viewModel = open()
            viewModel.naps.open("Ada")
            clock.now += Duration.ofMinutes(2)
            viewModel.naps.end(nap)
            runCurrent()
            assertEquals(0, events.writes)
            assertEquals(
                true,
                viewModel.naps.form.value
                    ?.isPage,
            )
        }

    @Test
    fun `a correction of a forgotten nap doesn't suggest that it ended now`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minus(Duration.ofHours(26)))
            events.put("Ada", nap)
            val viewModel = open()
            val draft = viewModel.openCorrection(nap)
            assertFalse(draft.hasEnd)
            viewModel.naps.save(draft.copy(hasEnd = true))
            assertEquals(0, events.writes)
            viewModel.naps.save(draft.copy(note = "Sofa"))
            runCurrent()
            assertEquals("Sofa" to null, stored().single().run { note to endedAt })
        }

    @Test
    fun `a correction of the start keeps the end that somebody else has given meanwhile`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minusSeconds(3_600))
            events.put("Ada", nap)
            val viewModel = open()
            val draft = viewModel.openCorrection(nap).copy(time = LocalTime.of(16, 30))
            val bos = nap.copy(endedAt = clock.now.minusSeconds(600))
            events.correct(session.copy(uid = "bo"), "Ada", nap, bos)
            runCurrent()
            viewModel.naps.save(draft)
            runCurrent()
            assertTrue(assertNotNull(viewModel.naps.form.value).isWarned)
            assertEquals(nap.startedAt, stored().single().startedAt)
            viewModel.naps.save(draft)
            runCurrent()
            assertEquals(
                Instant.parse("2026-12-28T15:30:00Z") to bos.endedAt,
                stored().single().run {
                    startedAt to
                        endedAt
                },
            )
        }

    @Test
    fun `a start after the end that somebody else has given is stored with everything in the form`() =
        runTest {
            val nap = Samples.nap("a", clock.now.minusSeconds(3_600))
            events.put("Ada", nap)
            val viewModel = open()
            val draft = viewModel.openCorrection(nap).copy(time = LocalTime.of(17, 55))
            events.correct(session.copy(uid = "bo"), "Ada", nap, nap.copy(endedAt = clock.now.minusSeconds(600)))
            runCurrent()
            repeat(2) { viewModel.naps.save(draft) }
            runCurrent()
            assertEquals(Instant.parse("2026-12-28T16:55:00Z") to null, stored().single().run { startedAt to endedAt })
        }

    @Test
    fun `the page logs a nap over midnight in the household, wherever the phone is`() =
        runTest {
            val viewModel = open()
            viewModel.naps.open("Ada")
            viewModel.naps.openPage()
            val draft = assertNotNull(viewModel.naps.form.value).event.toSpanDraft(Sleep)
            val night = draft.copy(date = today.minusDays(1), time = LocalTime.of(23, 30), endTime = LocalTime.of(7, 0))
            viewModel.naps.save(night)
            runCurrent()
            val nap = stored().single()
            assertEquals(
                Instant.parse("2026-12-27T22:30:00Z") to Instant.parse("2026-12-28T06:00:00Z"),
                nap.startedAt to nap.endedAt,
            )
        }

    @Test
    fun `how long the dog has slept is still right when Today moves to a new day and nothing answers`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T22:50:00Z")
            events.put("Ada", Samples.nap("a", clock.now.minusSeconds(300)))
            val viewModel = open()
            events.neverAnswers = true
            meals.neverAnswers = true
            after(20)
            assertEquals(LocalDate.of(2026, 12, 29), viewModel.ready().shown?.date)
            assertEquals(listOf("a" to 25L), viewModel.asleep())
        }

    @Test
    fun `a nap that failed is left to the list of what wasn't saved`() =
        runTest {
            val viewModel = open()
            events.note = CompletableDeferred<Unit>().also { it.completeExceptionally(NotNotedException()) }
            start(viewModel)
            assertFalse(viewModel.refused.value)
            assertEquals(emptyList(), stored())
        }

    @Test
    fun `an activity is logged with one tap, and gets an end later`() =
        runTest {
            val viewModel = open()
            viewModel.exercises.open("Ada")
            repeat(2) { viewModel.exercises.log(ExerciseKind.WALK) }
            runCurrent()
            val walk = stored().single()
            assertEquals(Exercise(ExerciseKind.WALK) to null, walk.details to walk.endedAt)
            after(60)
            viewModel.exercises.correct("Ada", walk)
            val draft = assertNotNull(viewModel.exercises.form.value).event.toSpanDraft(null)
            viewModel.exercises.save(draft.copy(hasEnd = true))
            runCurrent()
            assertEquals(clock.now, stored().single().endedAt)
            assertEquals(
                0,
                viewModel
                    .shownEvents()
                    .lastExercise.exercise
                    ?.minutesAgo,
            )
            assertEquals(emptyList(), viewModel.shownEvents().naps)
            assertEquals(emptyList(), viewModel.shownEvents().trips)
        }

    @Test
    fun `sleep and activity never change the food`() =
        runTest {
            val viewModel = open()
            val before = assertNotNull(viewModel.ready().shown)
            events.put("Ada", Samples.nap("a", clock.now.minusSeconds(3_600)))
            events.put("Ada", Samples.walk("b", clock.now.minusSeconds(600)))
            runCurrent()
            val after = assertNotNull(viewModel.ready().shown)
            assertEquals(2, after.events.stored.size)
            assertEquals(before, after.copy(events = before.events))
        }
}
