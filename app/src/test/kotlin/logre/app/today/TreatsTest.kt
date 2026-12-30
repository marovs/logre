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
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.writtenAndRead
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import logre.domain.event.toTreatDraft
import logre.domain.event.treatsOf
import logre.domain.food.DayPlan
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TreatsTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val events = FakeEvents(clock)
    private var saved = SavedStateHandle()
    private val chew = Treat("Chew", 45)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today), fedPuppy("Bob", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        TodayViewModel(
            FakeSessions(session),
            dogs,
            FakeMeals(),
            events,
            FakeMembers(),
            FakeClosedNotices(),
            FakeContacts(clock) { testScheduler.currentTime }.follow(),
            clock,
            saved,
        ).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TodayViewModel.day() = assertNotNull(assertIs<TodayState.Ready>(state.value).shown)

    private fun TodayViewModel.today() = day().run { events.stored.treatsOf(date, session.timeZone, plan) }

    private fun stored(dogId: String = "Ada") = events.stored.value[dogId].orEmpty()

    private fun TodayViewModel.logChew() {
        treats.open("Ada")
        val form = assertNotNull(treats.form.value)
        treats.save(form.event.toTreatDraft().copy(name = "Chew", kcal = "45"))
    }

    @Test
    fun `a treat is stored without waiting for the server, and changes no meal and no time of feeding`() =
        runTest {
            events.server = CompletableDeferred()
            val viewModel = open()
            val before = viewModel.day()
            viewModel.logChew()
            runCurrent()
            val treat = stored().single()
            assertEquals(chew to "ann", treat.details to treat.doneBy)
            assertNull(viewModel.treats.form.value)
            assertEquals(45, viewModel.today().kcal)
            val after = viewModel.day()
            assertEquals(before.plan, after.plan)
            assertEquals(before.meals, after.meals)
            assertEquals(before.lastFed, after.lastFed)
            assertEquals(before.next, after.next)
            assertNull(after.events.lastTrip.trip)
        }

    @Test
    fun `the first treat opens the page, and later the same can be given with one tap`() =
        runTest {
            val viewModel = open()
            viewModel.treats.open("Ada")
            assertTrue(assertNotNull(viewModel.treats.form.value).isPage)
            viewModel.treats.close()
            viewModel.logChew()
            runCurrent()
            clock.now = clock.now.plusSeconds(60)
            viewModel.treats.open("Ada")
            assertFalse(assertNotNull(viewModel.treats.form.value).isPage)
            clock.now = clock.now.plusSeconds(20)
            repeat(2) { viewModel.treats.give(chew) }
            runCurrent()
            assertEquals(listOf(chew, chew), stored().map { it.details })
            assertEquals(clock.now, stored().last().startedAt)
            assertEquals(90, viewModel.today().kcal)
        }

    @Test
    fun `some of the dog's own food is worked out from the food as it is now`() =
        runTest {
            val viewModel = open()
            viewModel.treats.open("Ada")
            val form = assertNotNull(viewModel.treats.form.value)
            dogs.edit("Ada") { record ->
                record.copy(foods = record.foods.map { if (it.id == "dry") it.copy(kcalPerKg = 4_000) else it })
            }
            runCurrent()
            viewModel.treats.save(form.event.toTreatDraft().copy(foodId = "dry", grams = "10"))
            runCurrent()
            assertEquals(Treat("Dry test", 40, TreatFood("dry", 10)), stored().single().details)
            assertIs<DayPlan.Calculated>(viewModel.day().plan)
        }

    @Test
    fun `a treat can be undone twice and restored, by anybody`() =
        runTest {
            val bos = Samples.treat("bos", clock.now.minusSeconds(600), by = "bo")
            events.put("Ada", bos)
            val viewModel = open()
            repeat(2) { viewModel.treats.undo("Ada", bos) }
            runCurrent()
            assertEquals(1, events.writes)
            assertEquals(0, viewModel.today().kcal)
            val undone =
                viewModel
                    .day()
                    .events.treats
                    .single()
            assertTrue(undone.deleted)
            viewModel.treats.restore("Ada", undone)
            runCurrent()
            assertEquals(45, viewModel.today().kcal)
        }

    @Test
    fun `what two people correct is never mixed, and the second one is told`() =
        runTest {
            val treat = Samples.treat("a", clock.now.minusSeconds(600))
            events.put("Ada", treat)
            val viewModel = open()
            viewModel.treats.correct("Ada", treat)
            val draft = assertNotNull(viewModel.treats.form.value).event.toTreatDraft().copy(kcal = "90")
            events.correct(session.copy(uid = "bo"), "Ada", treat, treat.copy(details = Treat("Biscuit", 12)))
            runCurrent()
            viewModel.treats.save(draft)
            runCurrent()
            assertEquals(Treat("Biscuit", 12), stored().single().details)
            assertTrue(assertNotNull(viewModel.treats.form.value).isWarned)
            viewModel.treats.save(draft)
            runCurrent()
            assertEquals(Treat("Chew", 90), stored().single().details)
        }

    @Test
    fun `only the day that is shown counts, also when it turns midnight`() =
        runTest {
            events.put("Ada", Samples.treat("a", clock.now))
            val viewModel = open()
            assertEquals(45, viewModel.today().kcal)
            clock.now = Instant.parse("2026-12-28T23:00:30Z")
            advanceTimeBy(1.minutes)
            runCurrent()
            assertEquals(today.plusDays(1), viewModel.day().date)
            assertEquals(0, viewModel.today().kcal)
            assertEquals(
                listOf("a"),
                viewModel
                    .day()
                    .events.treats
                    .map { it.id },
            )
        }

    @Test
    fun `a form that comes back after it was saved doesn't store another, and a trip has its own form`() =
        runTest {
            val viewModel = open()
            viewModel.treats.open("Ada")
            assertNull(viewModel.trips.form.value)
            val before = saved.writtenAndRead()
            val draft = assertNotNull(viewModel.treats.form.value).event.toTreatDraft()
            viewModel.treats.save(draft.copy(name = "Chew", kcal = "45"))
            runCurrent()
            saved = before
            val again = open()
            assertNotNull(again.treats.form.value)
            again.treats.save(draft.copy(name = "Chew", kcal = "45"))
            runCurrent()
            assertEquals(1, stored().size)
            assertNull(again.treats.form.value)
        }
}
