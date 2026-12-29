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
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.puppyWithQuestions
import logre.domain.dog.AdultWeight
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.settingChangedBy
import logre.domain.dog.toDraft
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

/** Changes of the dog and its weights before the phone has noted the one before. */
@OptIn(ExperimentalCoroutinesApi::class)
class DogSavedTwiceTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        DogViewModel(FakeSessions(session), dogs, clock, SavedStateHandle()).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun record() = dogs.records.value.first()

    private fun first() = record().weights.first()

    private fun hold() {
        dogs.note = CompletableDeferred()
    }

    private fun TestScope.noted() {
        dogs.note.complete(Unit)
        dogs.note = CompletableDeferred(Unit)
        runCurrent()
    }

    private fun TestScope.notNoted() {
        dogs.note.completeExceptionally(NotNotedException())
        dogs.note = CompletableDeferred(Unit)
        runCurrent()
    }

    private fun DogViewModel.ready() = assertIs<DogState.Ready>(state.value)

    private fun DogViewModel.edit() = startEditing(record().dog.id, reviewsAdultWeight = false)

    private fun DogViewModel.draft() = assertNotNull(form.value?.before).toDraft('.')

    @Test
    fun `lowest and highest changed one after the other are both kept`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(low = "8"), null)
            assertEquals(AdultWeight(7_000, 9_000), viewModel.ready().shown?.adultWeight)
            viewModel.edit()
            assertEquals("8" to "9", viewModel.draft().low to viewModel.draft().high)
            val draft = viewModel.draft().copy(high = "10")
            noted()
            viewModel.save(draft, null)
            assertNull(viewModel.form.value)
            assertEquals(AdultWeight(8_000, 10_000), record().adultWeight)
        }

    @Test
    fun `everything the form shows of the dog is stored when the change before it was lost`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(name = "Renamed", low = "8"), null)
            viewModel.edit()
            val draft = viewModel.draft().copy(breed = "Mixed")
            assertEquals("Renamed", draft.name)
            notNoted()
            assertTrue(viewModel.refused.value)
            val form = assertNotNull(viewModel.form.value)
            val (before, now) = assertNotNull(form.before) to assertNotNull(viewModel.ready().expected)
            assertEquals(ChangedBy.NOBODY, now.settingChangedBy(before, form.under, "ann") { it is AdultWeight })
            viewModel.save(draft, null)
            assertEquals("Ada", record().dog.name)
            assertTrue(assertNotNull(viewModel.form.value).isWarned)
            viewModel.save(draft, null)
            assertEquals("Renamed" to "Mixed", record().dog.name to record().dog.breed)
            assertEquals(AdultWeight(8_000, 9_000), record().adultWeight)
        }

    @Test
    fun `a deleted weight comes back when undo is pressed at once`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.setDeleted("Ada", first(), deleted = true)
            viewModel.setDeleted("Ada", first(), deleted = true)
            val undo = assertNotNull(viewModel.notice.value?.undo)
            viewModel.setDeleted("Ada", undo, undo.deleted)
            noted()
            assertFalse(first().deleted)
            assertEquals(3_470, record().review?.inUse?.grams)
        }

    @Test
    fun `a new weight can be undone at once`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.log("Ada", WeightDraft("3.6", today))
            val undo = assertNotNull(viewModel.notice.value?.undo)
            viewModel.setDeleted("Ada", undo, undo.deleted)
            noted()
            assertFalse(viewModel.refused.value)
            assertTrue(record().weights.last().deleted)
            assertEquals(3_470, record().review?.inUse?.grams)
        }

    @Test
    fun `a weight can be corrected back at once`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            hold()
            viewModel.correct("Ada", first(), viewModel.ready().under, WeightDraft("3.6", day))
            val shown = assertNotNull(viewModel.ready().expected).weights.first()
            assertEquals(3_600, shown.grams)
            viewModel.correct("Ada", shown, viewModel.ready().under, WeightDraft("3.47", day))
            noted()
            assertEquals(3_470, first().grams)
        }

    @Test
    fun `an answer about a figure that has just been corrected does not count for the new one`() =
        runTest {
            val viewModel = open()
            val shown = first()
            hold()
            viewModel.correct(
                "Ada",
                shown,
                viewModel.ready().under,
                WeightDraft("3.6", shown.measuredAt.atZone(session.timeZone).toLocalDate()),
            )
            viewModel.decide("Ada", shown, use = false)
            noted()
            assertEquals(3_600, first().grams)
            assertNull(first().use)
        }

    @Test
    fun `still right does not bring back an adult weight that is being replaced`() =
        runTest {
            dogs.records.value = listOf(puppyWithQuestions(clock.now, session.timeZone))
            val viewModel = open()
            hold()
            assertTrue(viewModel.ready().adultWeightQuestions.isNotEmpty())
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(low = "8", high = "10"), null)
            viewModel.keepAdultWeight(record().dog.id)
            noted()
            assertEquals(AdultWeight(8_000, 10_000), record().adultWeight)
            assertTrue(viewModel.ready().adultWeightQuestions.isEmpty())
            assertEquals(5, record().settings.size)
        }

    private fun TestScope.arrives(change: DogRecord.(Instant) -> DogRecord) {
        dogs.edit("Ada") { it.change(clock.now.minusSeconds(3_600)) }
        runCurrent()
    }

    private fun DogRecord.firstWeight(change: Weight.() -> Weight) =
        copy(weights = listOf(weights.first().change()) + weights.drop(1))

    @Test
    fun `a correction that somebody made before mine and arrives after it is kept`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            dogs.server = CompletableDeferred()
            viewModel.correct("Ada", first(), viewModel.ready().under, WeightDraft("3.6", day))
            val (shown, under) = first() to viewModel.ready().under
            assertTrue(under.isNotEmpty())
            arrives { at -> firstWeight { copy(grams = 3_400, changedAt = at, changedBy = "bo") } }
            viewModel.correct("Ada", shown, under, WeightDraft("3.6", day.minusDays(1)))
            assertEquals(3_400, first().grams)
            assertEquals(day.minusDays(1), first().measuredAt.atZone(session.timeZone).toLocalDate())
        }

    @Test
    fun `everything shown in a correction is stored when the one before it was lost`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            hold()
            viewModel.correct("Ada", first(), viewModel.ready().under, WeightDraft("3.6", day))
            val (shown, under) = assertNotNull(viewModel.ready().expected).weights.first() to viewModel.ready().under
            notNoted()
            assertEquals(3_470, first().grams)
            viewModel.correct("Ada", shown, under, WeightDraft("3.6", day.minusDays(1)))
            assertEquals(3_600, first().grams)
        }

    @Test
    fun `a birth date that somebody changed before me and arrives late is kept when I change the breed`() =
        runTest {
            val viewModel = open()
            dogs.server = CompletableDeferred()
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(name = "Renamed"), null)
            viewModel.edit()
            val draft = viewModel.draft().copy(breed = "Mixed")
            val theirs = record().dog.birthDate.minusDays(20)
            arrives { at -> copy(dog = dog.copy(birthDate = theirs, changedAt = at, changedBy = "bo")) }
            viewModel.save(draft, null)
            if (viewModel.form.value != null) viewModel.save(draft, null)
            assertEquals(theirs to "Mixed", record().dog.birthDate to record().dog.breed)
        }
}
