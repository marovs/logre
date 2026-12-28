package logre.app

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
import logre.domain.DayPlan
import logre.domain.MealEntry
import logre.domain.MealKey
import logre.domain.MealSlots
import logre.domain.MealStatus
import logre.domain.NotCalculatedReason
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val sessions = FakeSessions(session)
    private val dogs = FakeDogs(clock)
    private val meals = FakeMeals()
    private val saved = SavedStateHandle()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        TodayViewModel(sessions, dogs, meals, FakeMembers(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TodayViewModel.ready() = assertIs<TodayState.Ready>(state.value)

    private fun TodayViewModel.day() = assertNotNull(ready().shown)

    private fun entryBy(uid: String) = MealEntry(uid, uid, MealEntry.State.GIVEN, clock.now)

    @Test
    fun `trying again works once the connection is back`() =
        runTest {
            sessions.fails = NoConnectionException()
            val viewModel = open()
            assertEquals(TodayState.CannotStart, viewModel.state.value)
            sessions.fails = null
            viewModel.tryAgain()
            runCurrent()
            viewModel.ready()
        }

    @Test
    fun `a phone without access is told so`() =
        runTest {
            sessions.fails = AccessLostException()
            assertEquals(TodayState.AccessLost, open().state.value)
            sessions.fails = null
            meals.observeFails = AccessLostException()
            assertEquals(TodayState.AccessLost, open().state.value)
        }

    @Test
    fun `a refused log is shown until the next one`() =
        runTest {
            val viewModel = open()
            meals.writeFails = RefusedException()
            viewModel.given("Ada", viewModel.day().meals.first())
            runCurrent()
            assertTrue(viewModel.refused.value)
            meals.writeFails = null
            viewModel.given("Ada", viewModel.day().meals.first())
            runCurrent()
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a tap logs the planned foods with the plan behind them, and undo takes it back`() =
        runTest {
            val viewModel = open()
            val breakfast = viewModel.day().meals.first()
            val planned = assertNotNull(breakfast.planned)
            assertTrue(planned.foods.isNotEmpty())
            viewModel.given("Ada", breakfast)
            runCurrent()
            val logged = viewModel.day().meals.first()
            val entry = assertIs<MealStatus.Logged>(logged.meal.status).entry
            assertEquals(planned.foods, entry.foods)
            assertEquals(planned, entry.planned)
            assertEquals("ann", entry.doneBy)
            viewModel.undo("Ada", logged, entry)
            runCurrent()
            assertEquals(
                MealStatus.NotLogged,
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status,
            )
            val key = breakfast.meal.key
            assertTrue(
                meals.stored.value
                    .getValue("Ada" to key)
                    .entries
                    .single()
                    .deleted,
            )
        }

    @Test
    fun `a log keeps the amounts that were shown, also when the plan has changed since`() =
        runTest {
            val viewModel = open()
            val shown = viewModel.day().meals.first()
            dogs.edit("Ada") { it.copy(weights = it.weights.map { weight -> weight.copy(grams = 3_900) }) }
            runCurrent()
            assertTrue(
                viewModel
                    .day()
                    .meals
                    .first()
                    .planned != shown.planned,
            )
            viewModel.given("Ada", shown)
            runCurrent()
            val status =
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status
            assertEquals(shown.planned?.foods, assertIs<MealStatus.Logged>(status).entry.foods)
        }

    @Test
    fun `a tap on a meal that somebody else has just logged does not log it twice`() =
        runTest {
            val viewModel = open()
            val shown = viewModel.day().meals.first()
            meals.put("Ada", shown.meal.key, entryBy("bo"))
            runCurrent()
            viewModel.given("Ada", shown)
            runCurrent()
            val status =
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status
            assertEquals("bo", assertIs<MealStatus.Logged>(status).entry.by)
        }

    @Test
    fun `an open screen moves to the next day, but a tap logs the meal it was shown`() =
        runTest {
            val viewModel = open()
            val yesterday = viewModel.day().meals.first()
            clock.now = Instant.parse("2026-12-28T23:00:00Z")
            advanceTimeBy(1.minutes)
            assertEquals(today.plusDays(1), viewModel.day().date)
            assertTrue(viewModel.day().meals.all { it.meal.key.date == today.plusDays(1) })
            viewModel.given("Ada", yesterday)
            runCurrent()
            assertEquals(setOf("Ada" to MealKey(today, yesterday.meal.key.slotId)), meals.stored.value.keys)
        }

    @Test
    fun `each dog has its own meals, and the selected one is shown again after a restart`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            val viewModel = open()
            val adas = viewModel.day().meals.first()
            viewModel.given("Ada", adas)
            viewModel.select("Bob")
            runCurrent()
            assertEquals(
                "Bob",
                viewModel
                    .day()
                    .record.dog.name,
            )
            assertTrue(viewModel.day().meals.all { it.meal.status == MealStatus.NotLogged })
            viewModel.given("Ada", viewModel.day().meals.last())
            runCurrent()
            assertTrue(
                meals.stored.value.keys
                    .all { (dog, _) -> dog == "Ada" },
            )
            assertEquals(
                "Bob",
                open()
                    .day()
                    .record.dog.name,
            )
        }

    @Test
    fun `without meals or foods the day says what is missing`() =
        runTest {
            dogs.edit("Ada") { record ->
                record.copy(settings = record.settings.filterNot { it.value is MealSlots }, foods = emptyList())
            }
            val day = open().day()
            val plan = assertIs<DayPlan.NotCalculated>(day.plan)
            assertEquals(setOf(NotCalculatedReason.MEAL_SLOTS_MISSING, NotCalculatedReason.FOOD_MISSING), plan.reasons)
            assertEquals(emptyList(), day.meals)
        }

    @Test
    fun `it is known when meals or the dog were not read from the server`() =
        runTest {
            val viewModel = open()
            assertTrue(viewModel.ready().current)
            meals.isCurrent.value = false
            runCurrent()
            assertFalse(viewModel.ready().current)
            meals.isCurrent.value = true
            dogs.isCurrent.value = false
            runCurrent()
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `a log does not wait for the server`() =
        runTest {
            meals.server = CompletableDeferred()
            val viewModel = open()
            viewModel.given("Ada", viewModel.day().meals.first())
            runCurrent()
            assertIs<MealStatus.Logged>(
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status,
            )
        }
}
