package logre.app.dog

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
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.writtenAndRead
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.dog.WeightDraft
import logre.domain.dog.day
import logre.domain.dog.weightQuestion
import logre.domain.food.DayPlan
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ann has the dialog for a weight open while Bo changes the same weight. */
@OptIn(ExperimentalCoroutinesApi::class)
class WeightChangedMeanwhileTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private var saved = SavedStateHandle()
    private val day = today.minusWeeks(1)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.start() =
        DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TestScope.open() = start().apply { startCorrecting("Ada", "first") }

    private fun record() = dogs.records.value.single()

    private fun weight() = record().weights.first()

    private fun food(record: DogRecord = record()) =
        (record.plan(today) as? DayPlan.Calculated)?.run { dailyKcal to foods }

    private fun TestScope.bo(
        at: Instant = clock.now.plusSeconds(1),
        change: Weight.() -> Weight,
    ) {
        dogs.edit("Ada") { record ->
            val theirs = record.weights.first().change()
            record.copy(weights = listOf(theirs.copy(changedAt = at, changedBy = "bo")) + record.weights.drop(1))
        }
        runCurrent()
    }

    private fun DogViewModel.isWarned() = assertNotNull(weightForm.value).isWarned

    /** The first tap stores nothing, and the second stores the correction. */
    private fun TestScope.assertTold(
        viewModel: DogViewModel,
        draft: WeightDraft,
    ) {
        val before = record()
        viewModel.save(draft)
        runCurrent()
        assertTrue(viewModel.isWarned())
        assertEquals(before, record())
        assertEquals(emptyList(), dogs.changes)
        clock.now = clock.now.plusSeconds(5)
        viewModel.save(draft)
        runCurrent()
        assertNull(viewModel.weightForm.value)
    }

    @Test
    fun `a figure that somebody else has stored is not replaced without a word`() =
        runTest {
            for (offset in listOf(1L, -3_600L)) {
                dogs.records.value = listOf(fedPuppy("Ada", today))
                dogs.changes.clear()
                val viewModel = open()
                bo(clock.now.plusSeconds(offset)) { copy(grams = 3_600) }
                assertTold(viewModel, WeightDraft("3.9", day))
                assertEquals(3_900, weight().grams)
                assertEquals(3_600 to 3_900, viewModel.notice.value?.run { usedBefore?.grams to usedAfter?.grams })
                val expected = fedPuppy("Ada", today).run { copy(weights = weights.map { it.copy(grams = 3_900) }) }
                assertEquals(food(expected), food())
            }
        }

    @Test
    fun `their figure stays, and decides the food, when the dialog is left`() =
        runTest {
            val viewModel = open()
            bo { copy(grams = 3_600) }
            val theirs = food()
            viewModel.save(WeightDraft("3.9", day))
            viewModel.closeWeight()
            runCurrent()
            assertEquals(3_600, weight().grams)
            assertEquals(theirs, food())
        }

    @Test
    fun `their day is told, and stays when only the figure is mine`() =
        runTest {
            val viewModel = open()
            bo { copy(measuredAt = measuredAt - Duration.ofDays(2)) }
            assertTold(viewModel, WeightDraft("3.9", day))
            assertEquals(3_900 to day.minusDays(2), weight().run { grams to day(session.timeZone) })
        }

    @Test
    fun `their figure is told, and stays when only the day is mine`() =
        runTest {
            val viewModel = open()
            bo { copy(grams = 3_600) }
            assertTold(viewModel, WeightDraft("3.47", day.minusDays(1)))
            assertEquals(3_600 to day.minusDays(1), weight().run { grams to day(session.timeZone) })
        }

    @Test
    fun `both are told, and both are replaced by mine`() =
        runTest {
            val viewModel = open()
            bo { copy(grams = 3_600, measuredAt = measuredAt - Duration.ofDays(2)) }
            assertTold(viewModel, WeightDraft("3.9", day.minusDays(1)))
            assertEquals(3_900 to day.minusDays(1), weight().run { grams to day(session.timeZone) })
        }

    @Test
    fun `what somebody changes after I was told is told too`() =
        runTest {
            val viewModel = open()
            bo { copy(grams = 3_600) }
            viewModel.save(WeightDraft("3.9", day))
            bo(clock.now.plusSeconds(2)) { copy(grams = 3_700) }
            viewModel.save(WeightDraft("3.9", day))
            assertEquals(3_700, weight().grams)
            assertEquals(
                3_700,
                viewModel.weightForm.value
                    ?.seen
                    ?.grams,
            )
            viewModel.save(WeightDraft("3.9", day))
            assertEquals(3_900, weight().grams)
        }

    @Test
    fun `there is nothing to ask when they stored the same figure or have changed it back`() =
        runTest {
            val same = open()
            bo { copy(grams = 3_900) }
            val theirs = weight()
            same.save(WeightDraft("3,900", day))
            assertNull(same.weightForm.value)
            assertEquals(theirs, weight())
            assertNull(same.notice.value)

            same.startCorrecting("Ada", "first")
            bo { copy(grams = 3_600) }
            same.save(WeightDraft("4.0", day))
            assertTrue(same.isWarned())
            bo { copy(grams = 3_900) }
            same.save(WeightDraft("4.0", day))
            assertNull(same.weightForm.value)
            assertEquals(4_000, weight().grams)
        }

    @Test
    fun `the same day from both is stored once, with their time`() =
        runTest {
            val viewModel = open()
            bo { copy(measuredAt = measuredAt - Duration.ofHours(27)) }
            val theirs = weight()
            viewModel.save(WeightDraft("3.47", day.minusDays(1)))
            assertNull(viewModel.weightForm.value)
            assertEquals(theirs, weight())
        }

    @Test
    fun `their answer is told, and counts only for the figure it was given for`() =
        runTest {
            for (use in listOf(true, false)) {
                dogs.records.value = listOf(fedPuppy("Ada", today))
                dogs.changes.clear()
                val viewModel = open()
                bo { copy(decision = WeightDecision(use, grams), decidedAt = clock.now) }
                assertTold(viewModel, WeightDraft("3.9", day))
                assertEquals(3_900 to null, weight().run { grams to this.use })
            }
        }

    @Test
    fun `their answer is told, and stays when only the day is mine`() =
        runTest {
            val viewModel = open()
            bo { copy(decision = WeightDecision(false, grams), decidedAt = clock.now) }
            assertTold(viewModel, WeightDraft("3.47", day.minusDays(1)))
            assertEquals(false, weight().use)
            assertNull(record().review?.inUse)
        }

    @Test
    fun `the figure I type is told about when they stored the same and marked it as wrong`() =
        runTest {
            val viewModel = open()
            bo { copy(grams = 3_900, decision = WeightDecision(false, 3_900), decidedAt = clock.now) }
            viewModel.save(WeightDraft("3.9", day))
            assertTrue(viewModel.isWarned())
            assertEquals(false, weight().use)
        }

    private fun addHeavier() =
        dogs.edit("Ada") { it.copy(weights = it.weights + Weight("last", 3_800, clock.now, clock.now)) }

    @Test
    fun `a weight that they deleted stays deleted, and the food is the same, until it is restored with my figure`() =
        runTest {
            for (kilos in listOf("2.9", "4.1")) {
                for (hasOther in listOf(true, false)) {
                    dogs.records.value = listOf(fedPuppy("Ada", today))
                    if (hasOther) addHeavier()
                    dogs.changes.clear()
                    val viewModel = open()
                    bo { copy(deleted = true) }
                    val before = food()
                    assertTold(viewModel, WeightDraft(kilos, day))
                    assertTrue(weight().deleted)
                    assertEquals(before, food(), "$kilos $hasOther")
                    viewModel.setDeleted("Ada", weight(), deleted = false)
                    runCurrent()
                    assertEquals(kilos, (weight().grams / 1_000.0).toString())
                    val used = if (hasOther) maxOf(3_800, weight().grams) else weight().grams
                    assertEquals(used, record().review?.inUse?.grams)
                }
            }
        }

    /** The newest one, so that a puppy would get less food because of it. */
    @Test
    fun `a lower figure on a deleted weight is asked about when it is restored`() =
        runTest {
            addHeavier()
            val viewModel = start()
            viewModel.startCorrecting("Ada", "last")

            fun last() = record().weights.last()
            dogs.edit("Ada") { record ->
                val theirs = last().copy(deleted = true, changedAt = clock.now.plusSeconds(1), changedBy = "bo")
                record.copy(weights = record.weights.dropLast(1) + theirs)
            }
            runCurrent()
            val before = food()
            assertTold(viewModel, WeightDraft("3.1", today))
            assertEquals(before, food())
            viewModel.setDeleted("Ada", last(), deleted = false)
            runCurrent()
            assertEquals(3_100, record().weightQuestion?.grams)
            assertEquals(before, food())
        }

    @Test
    fun `my own change that is on its way is not somebody else's`() =
        runTest {
            val viewModel = open()
            dogs.server = CompletableDeferred()
            dogs.note = CompletableDeferred()
            viewModel.save(WeightDraft("3.6", day))
            viewModel.startCorrecting("Ada", "first")
            assertEquals(
                3_600,
                viewModel.weightForm.value
                    ?.before
                    ?.grams,
            )
            dogs.note.complete(Unit)
            runCurrent()
            viewModel.save(WeightDraft("3.7", day))
            runCurrent()
            assertNull(viewModel.weightForm.value)
            assertEquals(3_700, weight().grams)
        }

    @Test
    fun `the dialog, and what I have been told, come back after the app was ended`() =
        runTest {
            val first = open()
            bo { copy(grams = 3_600) }
            first.save(WeightDraft("3.9", day))
            val form = assertNotNull(first.weightForm.value)
            saved = saved.writtenAndRead()
            clock.now = clock.now.plus(Duration.ofDays(1))
            val second = start()
            assertEquals(form.copy(today = today.plusDays(1)), second.weightForm.value)
            second.save(WeightDraft("3.9", day))
            assertNull(second.weightForm.value)
            assertEquals(3_900, weight().grams)
        }

    @Test
    fun `nothing is stored on another dog, or while the dog can't be judged, and the dialog stays`() =
        runTest {
            val viewModel = open()
            val settings = record().settings
            dogs.edit("Ada") { it.copy(settings = emptyList()) }
            runCurrent()
            viewModel.save(WeightDraft("3.9", day))
            assertNotNull(viewModel.weightForm.value)
            dogs.edit("Ada") { it.copy(settings = settings) }
            dogs.records.value += fedPuppy("Bob", today)
            viewModel.select("Bob")
            runCurrent()
            viewModel.save(WeightDraft("3.9", day))
            assertNotNull(viewModel.weightForm.value)
            assertEquals(emptyList(), dogs.changes)
            assertEquals(listOf(3_470, 3_470), dogs.records.value.map { it.weights.first().grams })
        }
}
