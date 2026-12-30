package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import logre.app.KeptChanges
import logre.app.TestClock
import logre.app.data.Session
import logre.app.fedPuppy
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.food.PlanChange
import logre.domain.food.WeightEvent
import logre.domain.food.cameLateAt
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Ann has Today open when something arrives that Bo changed 60 hours ago, on a phone without a connection. */
@OptIn(ExperimentalCoroutinesApi::class)
class LateNoticesTest {
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val closedNotices = FakeClosedNotices()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(uid: String = "ann"): TodayViewModel {
        val sessions = FakeSessions(Session(uid, "home", ZoneId.of("Europe/Oslo")))
        val contacts = FakeContacts(clock) { testScheduler.currentTime }.follow()
        val events = FakeEvents(clock)
        val saved = SavedStateHandle()
        return TodayViewModel(
            sessions,
            dogs,
            FakeMeals(),
            events,
            FakeMembers(),
            closedNotices,
            contacts,
            clock,
            saved,
        ).also {
            backgroundScope.launch { it.state.collect {} }
            runCurrent()
        }
    }

    private fun TodayViewModel.day() = assertNotNull(state.value.ready?.shown)

    private fun hoursAgo(hours: Long) = clock.now - Duration.ofHours(hours)

    private fun TestScope.arrives(change: (DogRecord) -> DogRecord) {
        dogs.edit("Ada", change)
        runCurrent()
    }

    private fun DogRecord.plus(
        value: SettingValue,
        at: Instant,
        by: String = "bo",
    ) = copy(settings = settings + Setting("$value", value, at, at, updatedBy = by))

    private fun DogRecord.does(
        changed: Weight,
        at: Instant,
        by: String = "bo",
    ) = with(assertNotNull(changeWeight(changed)).stored(by, at))

    @Test
    fun `a late setting is told about, with who made it and when`() {
        val values =
            listOf(
                Amount.Pinned(400),
                Amount.Calculated(-10),
                AdultWeight(9_000, 10_000),
                LifeStage.Adult(8_000, Activity.LOW),
            )
        for (value in values) {
            setUp()
            runTest {
                val viewModel = open()
                val before = viewModel.day().plan
                arrives { it.plus(value, hoursAgo(60)) }
                assertTrue(viewModel.day().plan != before)
                val change = assertIs<PlanChange.BySetting>(viewModel.day().changes.single())
                assertEquals("bo" to hoursAgo(60), change.by to change.at)
            }
        }
    }

    @Test
    fun `a late weight is told about`() =
        runTest {
            val viewModel = open()
            arrives { it.does(Weight("new", 3_900, hoursAgo(60), hoursAgo(60)), hoursAgo(60)) }
            val change = assertIs<PlanChange.ByWeight>(viewModel.day().changes.single())
            assertEquals(WeightEvent.NEW, change.event)
            assertEquals("bo" to hoursAgo(60), change.by to change.at)
            assertTrue(change.before != change.after)
        }

    @Test
    fun `a late correction of a food is told about`() =
        runTest {
            val viewModel = open()
            arrives { record ->
                val corrected = record.foods.first().copy(kcalPerKg = 4_200, updatedAt = hoursAgo(60), updatedBy = "bo")
                record.copy(foods = listOf(corrected) + record.foods.drop(1))
            }
            val change = assertIs<PlanChange.FoodCorrected>(viewModel.day().changes.single())
            assertEquals("bo" to hoursAgo(60), change.by to change.at)
        }

    @Test
    fun `a late no to a weight that waited is told about`() =
        runTest {
            dogs.edit("Ada") { it.does(Weight("low", 3_200, hoursAgo(70), hoursAgo(70)), hoursAgo(70), by = "ann") }
            val viewModel = open()
            assertEquals(emptyList(), viewModel.day().changes)
            arrives { record -> record.does(record.weights.last().decided(false), hoursAgo(60)) }
            val change = assertIs<PlanChange.WeightNotUsed>(viewModel.day().changes.single())
            assertEquals("bo" to hoursAgo(60), change.by to change.at)
        }

    @Test
    fun `a late setting that hides the notice about a newer weight is told about itself`() =
        runTest {
            dogs.edit("Ada") { it.does(Weight("new", 3_900, hoursAgo(1), hoursAgo(1)), hoursAgo(1), by = "ann") }
            val viewModel = open()
            assertIs<PlanChange.ByWeight>(viewModel.day().changes.single())
            arrives { it.plus(Amount.Pinned(400), hoursAgo(60)) }
            val change = assertIs<PlanChange.BySetting>(viewModel.day().changes.single())
            assertEquals("bo" to hoursAgo(60), change.by to change.at)
        }

    private val pinned = { record: DogRecord -> record.plus(Amount.Pinned(400), hoursAgo(60)) }

    @Test
    fun `a late change is told about for two days from when it came, also after the app is started again`() =
        runTest {
            open()
            arrives(pinned)
            clock.now += Duration.ofHours(47)
            val change = open().day().changes.single()
            assertEquals(clock.now - Duration.ofHours(47), open().day().record.cameLateAt(change))
            clock.now += Duration.ofHours(2)
            assertEquals(emptyList(), open().day().changes)
        }

    @Test
    fun `a late notice that has been closed stays closed`() =
        runTest {
            val viewModel = open()
            arrives(pinned)
            viewModel.close(viewModel.day().changes.single())
            runCurrent()
            assertEquals(emptyList(), viewModel.day().changes)
            arrives { it.copy(dog = it.dog.copy(name = "Ada II")) }
            assertEquals(emptyList(), viewModel.day().changes)
            clock.now += Duration.ofHours(1)
            assertEquals(emptyList(), open().day().changes)
        }

    @Test
    fun `a phone that has just been taken into use tells about nothing old, and about what comes after`() =
        runTest {
            dogs.edit("Ada", pinned)
            val viewModel = open()
            assertEquals(emptyList(), viewModel.day().changes)
            arrives { it.plus(Amount.Calculated(-10), hoursAgo(50)) }
            assertEquals(
                hoursAgo(50),
                viewModel
                    .day()
                    .changes
                    .single()
                    .at,
            )
            dogs.kept = KeptChanges()
            assertEquals(emptyList(), open().day().changes)
        }

    @Test
    fun `whoever made the change is not told about it as if it came late`() =
        runTest {
            val viewModel = open("bo")
            arrives(pinned)
            assertEquals(emptyList(), viewModel.day().changes)
        }

    @Test
    fun `undo of a late change gives the food from before it`() =
        runTest {
            val viewModel = open()
            val before = viewModel.day().plan
            arrives(pinned)
            viewModel.undo("Ada", viewModel.day().changes.single())
            runCurrent()
            assertEquals(before, viewModel.day().plan)
        }

    @Test
    fun `the amounts are the same whether a change came late or not`() =
        runTest {
            val viewModel = open()
            arrives(pinned)
            val late = viewModel.day().plan
            dogs.kept = KeptChanges()
            assertEquals(late, open().day().plan)
        }
}
