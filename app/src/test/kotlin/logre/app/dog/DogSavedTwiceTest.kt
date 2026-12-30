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
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.puppyWithQuestions
import logre.app.writtenAndRead
import logre.domain.dog.AdultWeight
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogDraft
import logre.domain.dog.DogRecord
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.dog.WeightDraft
import logre.domain.dog.day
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
    private var saved = SavedStateHandle()
    private val new = DogDraft("New", today.minusWeeks(12), Sex.FEMALE, "", "8", "")
    private val weight = WeightDraft("3.4", today)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved).also { viewModel ->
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

    private fun DogViewModel.ready() = assertNotNull(state.value.ready)

    private fun DogViewModel.edit() = startEditing(record().dog.id, reviewsAdultWeight = false)

    private fun DogViewModel.correct(draft: WeightDraft) {
        startCorrecting("Ada", "first")
        save(draft)
        assertNull(weightForm.value)
    }

    /** The first tap only tells what has happened to the weight. */
    private fun DogViewModel.saveAnyway(draft: WeightDraft) {
        val before = first()
        save(draft)
        assertTrue(assertNotNull(weightForm.value).isWarned)
        assertEquals(before, first())
        save(draft)
        assertNull(weightForm.value)
    }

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
            val saved = assertNotNull(viewModel.notice.value?.saved)
            viewModel.setDeleted("Ada", saved, !saved.deleted)
            noted()
            assertFalse(first().deleted)
            assertEquals(3_470, record().review?.inUse?.grams)
        }

    @Test
    fun `the message goes away when a weight is corrected to what it already is, noted or not`() =
        runTest {
            for (isNoted in listOf(true, false)) {
                dogs.records.value = listOf(fedPuppy("Ada", today))
                val viewModel = open()
                val draft = WeightDraft("3.6", first().day(session.timeZone))
                if (!isNoted) hold()
                viewModel.correct(draft)
                runCurrent()
                assertEquals(
                    3_600,
                    viewModel.notice.value
                        ?.usedAfter
                        ?.grams,
                    "$isNoted",
                )
                viewModel.correct(draft)
                assertNull(viewModel.notice.value, "$isNoted")
                noted()
                assertEquals(3_600, first().grams)
            }
        }

    @Test
    fun `a double tap leaves the message`() =
        runTest {
            val viewModel = open()
            val weight = first()
            hold()

            fun assertLeft(tap: () -> Unit) {
                tap()
                val notice = assertNotNull(viewModel.notice.value)
                tap()
                assertEquals(notice, viewModel.notice.value)
                viewModel.closeNotice()
            }
            assertLeft { viewModel.decide("Ada", weight, use = false) }
            viewModel.startCorrecting("Ada", weight.id)
            assertLeft {
                viewModel.save(WeightDraft("3.6", weight.day(session.timeZone)))
            }
            assertLeft { viewModel.setDeleted("Ada", weight, deleted = true) }
            noted()
        }

    @Test
    fun `a new weight can be undone at once`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.log("Ada", dogs.newId(), WeightDraft("3.6", today))
            val saved = assertNotNull(viewModel.notice.value?.saved)
            viewModel.setDeleted("Ada", saved, !saved.deleted)
            noted()
            assertFalse(viewModel.refused.value)
            assertTrue(record().weights.last().deleted)
            assertEquals(3_470, record().review?.inUse?.grams)
        }

    @Test
    fun `the same new weight is logged once, also when it was deleted in between`() =
        runTest {
            val viewModel = open()
            hold()
            repeat(2) { viewModel.log("Ada", "new", WeightDraft("3.6", today)) }
            noted()
            viewModel.log("Ada", "new", WeightDraft("3.7", today))
            assertEquals(listOf(3_470, 3_600), record().weights.map { it.grams })
            viewModel.setDeleted("Ada", record().weights.last(), deleted = true)
            viewModel.log("Ada", "new", WeightDraft("3.6", today))
            noted()
            assertTrue(record().weights.single { it.id == "new" }.deleted)
            assertEquals(2, record().weights.size)
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a new weight that was not noted can be saved again from the same dialog`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.log("Ada", "new", WeightDraft("3.6", today))
            notNoted()
            assertTrue(viewModel.refused.value)
            viewModel.log("Ada", "new", WeightDraft("3.6", today))
            assertEquals(listOf(3_470, 3_600), record().weights.map { it.grams })
        }

    @Test
    fun `a weight can be corrected back at once`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            hold()
            viewModel.correct(WeightDraft("3.6", day))
            viewModel.startCorrecting("Ada", "first")
            assertEquals(
                3_600,
                viewModel.weightForm.value
                    ?.before
                    ?.grams,
            )
            viewModel.save(WeightDraft("3.47", day))
            noted()
            assertEquals(3_470, first().grams)
        }

    @Test
    fun `an answer about a figure that has just been corrected does not count for the new one`() =
        runTest {
            val viewModel = open()
            val shown = first()
            hold()
            viewModel.correct(WeightDraft("3.6", shown.day(session.timeZone)))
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
            viewModel.correct(WeightDraft("3.6", day))
            viewModel.startCorrecting("Ada", "first")
            assertTrue(assertNotNull(viewModel.weightForm.value).under.isNotEmpty())
            arrives { at -> firstWeight { copy(grams = 3_400, changedAt = at, changedBy = "bo") } }
            viewModel.saveAnyway(WeightDraft("3.6", day.minusDays(1)))
            assertEquals(3_400, first().grams)
            assertEquals(day.minusDays(1), first().measuredAt.atZone(session.timeZone).toLocalDate())
        }

    @Test
    fun `everything shown in a correction is stored when the one before it was lost`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            hold()
            viewModel.correct(WeightDraft("3.6", day))
            viewModel.startCorrecting("Ada", "first")
            assertEquals(
                3_600,
                viewModel.weightForm.value
                    ?.before
                    ?.grams,
            )
            notNoted()
            assertEquals(3_470, first().grams)
            viewModel.saveAnyway(WeightDraft("3.6", day.minusDays(1)))
            assertEquals(3_600, first().grams)
        }

    /** Firestore shows what somebody else stored with my first change on top, and so with my stamp. */
    private fun TestScope.arrivesUnderMine(change: DogRecord.() -> DogRecord) {
        dogs.edit("Ada") { it.change() }
        runCurrent()
    }

    @Test
    fun `a figure that arrives under my first correction is kept when my second was lost`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            dogs.server = CompletableDeferred()
            viewModel.correct(WeightDraft("3.47", day.minusDays(1)))
            clock.now = clock.now.plusSeconds(1)
            hold()
            viewModel.correct(WeightDraft("3.6", day.minusDays(1)))
            viewModel.startCorrecting("Ada", "first")
            assertEquals(
                3_600,
                viewModel.weightForm.value
                    ?.before
                    ?.grams,
            )
            notNoted()
            arrivesUnderMine { firstWeight { copy(grams = 3_550) } }
            viewModel.saveAnyway(WeightDraft("3.6", day.minusDays(2)))
            assertEquals(3_550, first().grams)
            assertEquals(day.minusDays(2), first().measuredAt.atZone(session.timeZone).toLocalDate())
        }

    @Test
    fun `a figure that was lost is stored when somebody else has only approved the weight`() =
        runTest {
            val viewModel = open()
            val day = first().measuredAt.atZone(session.timeZone).toLocalDate()
            dogs.server = CompletableDeferred()
            viewModel.correct(WeightDraft("3.47", day.minusDays(1)))
            clock.now = clock.now.plusSeconds(1)
            hold()
            viewModel.correct(WeightDraft("3.6", day.minusDays(1)))
            viewModel.startCorrecting("Ada", "first")
            assertEquals(
                3_600,
                viewModel.weightForm.value
                    ?.before
                    ?.grams,
            )
            notNoted()
            arrivesUnderMine { firstWeight { copy(decision = WeightDecision(true, grams), decidedAt = clock.now) } }
            viewModel.saveAnyway(WeightDraft("3.6", day.minusDays(2)))
            assertEquals(3_600, first().grams)
            assertEquals(day.minusDays(2), first().measuredAt.atZone(session.timeZone).toLocalDate())
        }

    @Test
    fun `a breed that arrives under my first change of the dog is kept when my second was lost`() =
        runTest {
            val viewModel = open()
            dogs.server = CompletableDeferred()
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(name = "First"), null)
            clock.now = clock.now.plusSeconds(1)
            hold()
            viewModel.edit()
            viewModel.save(viewModel.draft().copy(breed = "Mine"), null)
            viewModel.edit()
            val draft = viewModel.draft().copy(name = "Second")
            assertEquals("Mine", draft.breed)
            notNoted()
            arrivesUnderMine { copy(dog = dog.copy(breed = "Theirs")) }
            viewModel.save(draft, null)
            assertNull(viewModel.form.value)
            assertEquals("Second" to "Theirs", record().dog.name to record().dog.breed)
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

    private fun names() = dogs.records.value.map { it.dog.name }

    private fun DogViewModel.add(draft: DogDraft = new) {
        startAdding()
        save(draft, weight)
    }

    @Test
    fun `a new dog is told about from the tap until it is stored, and is not among the stored ones before that`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.add()
            runCurrent()
            assertEquals(listOf("New"), viewModel.ready().coming.map { it.name })
            assertEquals(listOf("Ada"), viewModel.ready().dogs.map { it.name })
            assertFalse(viewModel.ready().sent)
            noted()
            assertEquals(emptyList(), viewModel.ready().coming)
            assertEquals(listOf("Ada", "New"), viewModel.ready().dogs.map { it.name })
            assertEquals(
                "New",
                viewModel
                    .ready()
                    .shown
                    ?.dog
                    ?.name,
            )
        }

    @Test
    fun `a new dog that could not be noted is said not to be saved, and can be added again`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.add()
            notNoted()
            assertTrue(viewModel.refused.value)
            assertEquals(emptyList(), viewModel.ready().coming)
            viewModel.add()
            assertFalse(viewModel.refused.value)
            assertEquals(listOf("Ada", "New"), names())
        }

    @Test
    fun `a note that never finishes keeps nobody from the other dogs or from adding one more`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.add()
            runCurrent()
            assertEquals(
                "Ada",
                viewModel
                    .ready()
                    .shown
                    ?.dog
                    ?.name,
            )
            viewModel.edit()
            assertNotNull(viewModel.form.value).let { assertEquals("Ada", it.before?.dog?.name) }
            viewModel.closeForm()
            viewModel.add(new.copy(name = "Other"))
            runCurrent()
            assertNull(viewModel.form.value)
            assertEquals(listOf("New", "Other"), viewModel.ready().coming.map { it.name })
        }

    @Test
    fun `two dogs with the same name can be added right after each other`() =
        runTest {
            val viewModel = open()
            hold()
            repeat(2) { viewModel.add() }
            noted()
            assertEquals(listOf("Ada", "New", "New"), names())
        }

    @Test
    fun `a form that comes back after it was saved closes and shows the dog, as somebody has made it since`() =
        runTest {
            val viewModel = open()
            viewModel.startAdding()
            val before = saved.writtenAndRead()
            viewModel.save(new, weight)
            val id =
                dogs.records.value
                    .last()
                    .dog.id
            dogs.edit(id) { it.copy(dog = it.dog.copy(name = "Theirs", changedBy = "bo")) }
            saved = before
            val again = open()
            assertNull(again.form.value)
            assertEquals(
                "Theirs",
                again
                    .ready()
                    .shown
                    ?.dog
                    ?.name,
            )
            again.save(new, weight)
            assertEquals(listOf("Ada", "Theirs"), names())
        }

    @Test
    fun `a form that comes back also closes while its dog is on its way`() =
        runTest {
            val viewModel = open()
            viewModel.startAdding()
            val before = saved.writtenAndRead()
            hold()
            viewModel.save(new, weight)
            saved = before
            val again = open()
            assertNull(again.form.value)
            assertEquals(listOf("New"), again.ready().coming.map { it.name })
            noted()
            assertEquals(
                "New",
                again
                    .ready()
                    .shown
                    ?.dog
                    ?.name,
            )
            assertEquals(listOf("Ada", "New"), names())
        }

    @Test
    fun `a form that comes back without having been stored is saved once`() =
        runTest {
            val viewModel = open()
            viewModel.startAdding()
            val form = assertNotNull(viewModel.form.value)
            saved = saved.writtenAndRead()
            val again = open()
            assertEquals(form, again.form.value)
            repeat(2) { again.save(new, weight) }
            assertEquals(listOf("Ada", "New"), names())
            assertEquals(
                form.id,
                dogs.records.value
                    .last()
                    .dog.id,
            )
        }

    @Test
    fun `nothing is added before the dogs have been read, and the form stays open`() =
        runTest {
            open().startAdding()
            saved = saved.writtenAndRead()
            val unread = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved)
            unread.save(new, weight)
            assertNotNull(unread.form.value)
            assertEquals(listOf("Ada"), names())
        }
}
