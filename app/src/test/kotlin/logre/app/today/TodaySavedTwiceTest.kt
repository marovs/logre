package logre.app.today

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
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
import logre.app.FakeMeals
import logre.app.FakeMembers
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.domain.dog.Activity
import logre.domain.dog.AdultDraft
import logre.domain.dog.Amount
import logre.domain.dog.LifeStage
import logre.domain.dog.adultDraft
import logre.domain.dog.changeWeight
import logre.domain.food.PlanChange
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Today while a change is on its way: the food is what is stored, and answers build on what is coming. */
@OptIn(ExperimentalCoroutinesApi::class)
class TodaySavedTwiceTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val meals = FakeMeals()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        TodayViewModel(
            FakeSessions(session),
            dogs,
            meals,
            FakeMembers(),
            FakeClosedNotices(),
            FakeContacts(clock) { testScheduler.currentTime }.follow(),
            clock,
            SavedStateHandle(),
        ).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun record() = dogs.records.value.first()

    private fun TodayViewModel.ready() = assertIs<TodayState.Ready>(state.value)

    private fun TodayViewModel.day() = assertNotNull(ready().shown)

    private fun TestScope.hold() {
        runCurrent()
        clock.now = clock.now.plusSeconds(1)
        dogs.note = CompletableDeferred()
    }

    private fun TestScope.noted() {
        dogs.note.complete(Unit)
        runCurrent()
    }

    private fun TestScope.change(amount: Amount) {
        backgroundScope.launch { dogs.addSetting(session, "Ada", amount) }
        runCurrent()
    }

    @Test
    fun `the food does not change before the change has been noted, and never when it can't be`() =
        runTest {
            val viewModel = open()
            val before = viewModel.day().copy(expected = record(), under = emptySet())
            hold()
            backgroundScope.launch {
                assertFailsWith<NotNotedException> { dogs.addSetting(session, "Ada", Amount.Calculated(-10)) }
            }
            runCurrent()
            assertEquals(before, viewModel.day().copy(expected = record(), under = emptySet()))
            assertFalse(viewModel.ready().sent)
            dogs.note.completeExceptionally(NotNotedException())
            runCurrent()
            assertEquals(before, viewModel.day().copy(under = emptySet()))
            assertTrue(viewModel.ready().sent)
            dogs.note = CompletableDeferred()
            change(Amount.Calculated(-10))
            noted()
            assertTrue(viewModel.day().plan != before.plan)
        }

    @Test
    fun `undo pressed twice takes the change back once`() =
        runTest {
            val viewModel = open()
            change(Amount.Calculated(-10))
            val change = viewModel.day().changes.single()
            hold()
            repeat(2) { viewModel.undo("Ada", change) }
            assertFalse(viewModel.refused.value)
            noted()
            assertEquals(Amount.Calculated(0), record().amount)
            assertNotNull(record().settings.last().deletedAt)
        }

    @Test
    fun `undo that no longer gives back what it promises because of a change on its way is not done in silence`() =
        runTest {
            val viewModel = open()
            change(Amount.Calculated(-10))
            val change = assertIs<PlanChange.BySetting>(viewModel.day().changes.single())
            hold()
            change(Amount.Pinned(450))
            viewModel.undo("Ada", change)
            assertTrue(viewModel.refused.value)
            noted()
            assertEquals(Amount.Pinned(450), record().amount)
            assertNull(record().settings[4].deletedAt)
            assertEquals(Amount.Pinned(450), viewModel.day().record.amount)
        }

    @Test
    fun `undo of a weight counts one that is on its way`() =
        runTest {
            val viewModel = open()

            fun log(
                id: String,
                grams: Int,
            ) {
                val now = clock.now
                val weight = record().weights.first().copy(id = id, grams = grams, measuredAt = now, createdAt = now)
                backgroundScope.launch {
                    dogs.change(session, "Ada", assertNotNull(viewModel.day().expected.changeWeight(weight)))
                }
                runCurrent()
            }
            log("second", 3_600)
            val change = assertIs<PlanChange.ByWeight>(viewModel.day().changes.single())
            hold()
            log("third", 3_700)
            viewModel.undo("Ada", change)
            assertTrue(viewModel.refused.value)
            noted()
            assertFalse(record().weights.any { it.deleted })
            assertEquals(3_700, record().review?.inUse?.grams)
        }

    private fun TestScope.leaveATenthForThreeDays() {
        dogs.edit("Ada") { it.copy(weights = it.weights + it.weights.first().copy(id = "w", measuredAt = clock.now)) }
        for (day in 1L..3L) {
            for (shown in record().mealsOn(today.minusDays(day), emptyList())) {
                val entry = shown.givenAsPlanned("bo", clock.now.minusSeconds(day * 86_400))
                meals.put("Ada", shown.meal.key, entry.copy(eatenPercent = 90))
            }
        }
        runCurrent()
    }

    @Test
    fun `less food is proposed once, and never replaces an amount that is on its way`() =
        runTest {
            val viewModel = open()
            leaveATenthForThreeDays()
            val appetite = assertNotNull(viewModel.day().appetite)
            assertNotNull(appetite.proposed)
            val before = record()
            hold()
            repeat(2) { viewModel.answer("Ada", appetite, accept = true) }
            assertFalse(viewModel.refused.value)
            noted()
            assertEquals(before.settings.size + 1, record().settings.size)
            dogs.records.value = listOf(before)
            runCurrent()
            hold()
            change(Amount.Calculated(5))
            viewModel.answer("Ada", appetite, accept = true)
            assertTrue(viewModel.refused.value)
            noted()
            assertEquals(Amount.Calculated(5), record().amount)
        }

    @Test
    fun `the adult form shows what was just confirmed in it`() =
        runTest {
            dogs.edit("Ada") { it.copy(dog = it.dog.copy(birthDate = today.minusYears(1))) }
            val viewModel = open()
            hold()
            viewModel.openAdultForm("Ada")
            viewModel.save(AdultDraft("8.2", Activity.LOW))
            viewModel.openAdultForm("Ada")
            val draft = assertNotNull(viewModel.adultForm.value).before.adultDraft('.')
            assertEquals(AdultDraft("8.2", Activity.LOW), draft)
            viewModel.save(draft.copy(activity = Activity.MODERATE))
            assertNull(viewModel.adultForm.value)
            noted()
            assertEquals(LifeStage.Adult(8_200, Activity.MODERATE), record().lifeStage)
        }
}
