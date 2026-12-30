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
import logre.app.FakeEvents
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
import logre.domain.dog.Weight
import logre.domain.dog.WeightQuestion
import logre.domain.dog.adultDraft
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.weightQuestion
import logre.domain.dog.with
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
            FakeEvents(clock),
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

    private val low = fedPuppy("Ada", today).weights.first().copy(id = "low", grams = 3_200, measuredAt = clock.now)

    private fun TestScope.openWithQuestion(vararg more: Weight): Pair<TodayViewModel, WeightQuestion> {
        dogs.edit("Ada") { it.copy(weights = it.weights + low + more) }
        val viewModel = open()
        return viewModel to assertNotNull(viewModel.day().record.weightQuestion)
    }

    private fun used() = record().review?.inUse?.grams

    @Test
    fun `an answer about a weight changes the food once it has been noted, also when it is pressed twice`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            val before = viewModel.day().plan
            hold()
            repeat(2) { viewModel.answer("Ada", question, use = true) }
            assertFalse(viewModel.refused.value)
            assertEquals(before, viewModel.day().plan)
            noted()
            assertEquals(3_200, used())
            assertTrue(viewModel.day().plan != before)
            assertEquals(1, dogs.changes.count { !it.changesNothing })
        }

    @Test
    fun `an answer that can't be noted is told about, and can be given again`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            val before = record()
            hold()
            viewModel.answer("Ada", question, use = true)
            assertFalse(viewModel.refused.value)
            dogs.note.completeExceptionally(NotNotedException())
            runCurrent()
            assertTrue(viewModel.refused.value)
            assertEquals(before, record())
            assertEquals(question, viewModel.day().record.weightQuestion)
            dogs.note = CompletableDeferred(Unit)
            viewModel.answer("Ada", question, use = true)
            assertFalse(viewModel.refused.value)
            assertEquals(3_200, used())
        }

    @Test
    fun `the same answer again after it was stored is not told as not saved, but another one is`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            repeat(2) { viewModel.answer("Ada", question, use = true) }
            assertFalse(viewModel.refused.value)
            assertEquals(1, dogs.changes.size)
            viewModel.answer("Ada", question, use = false)
            assertTrue(viewModel.refused.value)
            assertEquals(3_200, used())
        }

    @Test
    fun `the last of two answers right after each other counts`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            hold()
            viewModel.answer("Ada", question, use = true)
            viewModel.answer("Ada", question, use = false)
            noted()
            assertFalse(viewModel.refused.value)
            assertEquals(3_470, used())
            assertEquals(false, record().weights.last().use)
        }

    @Test
    fun `the next question can be answered before the server has the first answer`() =
        runTest {
            val newer = low.copy(id = "lower", grams = 3_100, measuredAt = clock.now.plusSeconds(1))
            val (viewModel, question) = openWithQuestion(newer)
            assertEquals("lower", question.weightId)
            dogs.server = CompletableDeferred()
            viewModel.answer("Ada", question, use = false)
            val next = assertNotNull(viewModel.day().record.weightQuestion)
            assertEquals("low", next.weightId)
            viewModel.answer("Ada", next, use = true)
            assertFalse(viewModel.refused.value)
            assertEquals(3_200, used())
        }

    private fun TestScope.log(
        viewModel: TodayViewModel,
        weight: Weight,
    ) {
        backgroundScope.launch {
            dogs.change(session, "Ada", assertNotNull(viewModel.day().expected.changeWeight(weight)))
        }
        runCurrent()
    }

    @Test
    fun `undo of a no pressed twice asks again once`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            viewModel.answer("Ada", question, use = false)
            val told = viewModel.day().changes.single()
            hold()
            repeat(2) { viewModel.undo("Ada", told) }
            assertFalse(viewModel.refused.value)
            noted()
            assertEquals(question, viewModel.day().record.weightQuestion)
            assertEquals(3_470, used())
            assertEquals(2, dogs.changes.count { !it.changesNothing })
        }

    @Test
    fun `undo of a no is not done in silence when a weight on its way has changed what would be asked`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            viewModel.answer("Ada", question, use = false)
            val told = viewModel.day().changes.single()
            hold()
            log(viewModel, low.copy(id = "new", grams = 3_600, measuredAt = clock.now, createdAt = clock.now))
            viewModel.undo("Ada", told)
            assertTrue(viewModel.refused.value)
            noted()
            assertEquals(3_600, used())
            assertEquals(false, record().weights.first { it.id == "low" }.use)
            assertTrue(viewModel.day().changes.none { it is PlanChange.WeightNotUsed })
        }

    @Test
    fun `an answer right after a new weight builds on it, and counts only while the figures are the same`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            hold()
            val older = low.measuredAt.minusSeconds(86_400)
            log(viewModel, low.copy(id = "late", grams = 3_300, measuredAt = older, createdAt = clock.now))
            viewModel.answer("Ada", question, use = true)
            assertFalse(viewModel.refused.value)
            noted()
            assertEquals(3_200, used())
            assertEquals(3, record().weights.size)
        }

    @Test
    fun `an answer about figures that a new weight on its way has replaced is not stored`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            hold()
            log(viewModel, low.copy(id = "new", grams = 3_600, measuredAt = clock.now, createdAt = clock.now))
            viewModel.answer("Ada", question, use = true)
            assertTrue(viewModel.refused.value)
            noted()
            assertEquals(3_600, used())
            assertNull(record().weights.first { it.id == "low" }.decision)
            assertNull(viewModel.day().record.weightQuestion)
        }

    @Test
    fun `what somebody else did meanwhile is shown before an answer is stored`() =
        runTest {
            val (viewModel, question) = openWithQuestion()

            fun byBo(change: (Weight) -> Weight) {
                clock.now = clock.now.plusSeconds(1)
                dogs.edit("Ada") { record ->
                    val changed = change(record.weights.first { it.id == "low" })
                    record.with(assertNotNull(record.changeWeight(changed)).stored("bo", clock.now))
                }
                runCurrent()
            }
            byBo { it.copy(grams = 3_250) }
            viewModel.answer("Ada", question, use = true)
            assertTrue(viewModel.refused.value)
            assertEquals(3_470, used())
            val corrected = assertNotNull(viewModel.day().record.weightQuestion)
            assertEquals(3_250, corrected.grams)
            byBo { it.decided(false) }
            viewModel.answer("Ada", corrected, use = true)
            assertTrue(viewModel.refused.value)
            assertEquals(3_470, used())
            assertEquals(emptyList(), dogs.changes)
        }

    @Test
    fun `an answer about another dog than the one that is shown is not stored`() =
        runTest {
            val (viewModel, question) = openWithQuestion()
            viewModel.answer("Bea", question, use = true)
            assertTrue(viewModel.refused.value)
            assertEquals(emptyList(), dogs.changes)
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
