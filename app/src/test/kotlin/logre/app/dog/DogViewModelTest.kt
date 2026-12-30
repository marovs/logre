package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.NotNotedException
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.fedPuppy
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.contact.Remembered
import logre.domain.dog.AdultWeight
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.Dog
import logre.domain.dog.DogDraft
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightOutcome
import logre.domain.food.PlanChange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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
class DogViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = DogDraft("Test", today.minusWeeks(12), Sex.FEMALE, "", "8", "")

    private val dogs = FakeDogs(clock)
    private val saved = SavedStateHandle()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(): DogViewModel =
        DogViewModel(FakeSessions(session), dogs, contacts().follow(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TestScope.contacts() = FakeContacts(clock) { testScheduler.currentTime }

    private fun DogViewModel.ready() = assertNotNull(state.value.ready)

    private fun DogViewModel.record() = assertNotNull(ready().shown)

    private fun DogViewModel.id() = record().dog.id

    private fun DogViewModel.used() = record().review?.inUse?.grams

    private fun DogViewModel.add(
        kilos: String = "3,4",
        draft: DogDraft = puppy,
    ) {
        startAdding()
        save(draft, WeightDraft(kilos, today))
    }

    private fun pass(days: Long) {
        clock.now = clock.now.plus(days, ChronoUnit.DAYS)
    }

    private fun date() = clock.now.atZone(session.timeZone).toLocalDate()

    @Test
    fun `a dog is added with its settings and first weight, without waiting for the server`() =
        runTest {
            dogs.server = CompletableDeferred()
            val viewModel = open()
            assertNull(viewModel.ready().shown)
            viewModel.add()
            runCurrent()
            assertNull(viewModel.form.value)
            val record = viewModel.record()
            assertEquals("Test", record.dog.name)
            assertEquals(AdultWeight(8_000, 8_000), record.adultWeight)
            assertEquals(LifeStage.Puppy, record.lifeStage)
            assertEquals(3_400, viewModel.used())
        }

    @Test
    fun `a form with mistakes stores nothing and stays open`() =
        runTest {
            val viewModel = open()
            viewModel.startAdding()
            viewModel.save(puppy.copy(low = ""), WeightDraft("3,4", today))
            viewModel.save(puppy, null)
            viewModel.save(puppy, WeightDraft("x", today))
            viewModel.save(puppy, WeightDraft("3,4", today.plusDays(1)))
            viewModel.save(puppy, WeightDraft("3,4", today.minusWeeks(13)))
            assertNotNull(viewModel.form.value)
            assertEquals(emptyList(), dogs.records.value)
        }

    @Test
    fun `logging shows the weight used before and after, and can be undone`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            pass(7)
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3,8", date()))
            runCurrent()
            assertEquals(3_800, viewModel.used())
            val notice = assertNotNull(viewModel.notice.value)
            assertEquals(3_400 to 3_800, notice.usedBefore?.grams to notice.usedAfter?.grams)
            val logged = assertNotNull(notice.saved)
            viewModel.setDeleted(viewModel.id(), logged, deleted = true)
            runCurrent()
            assertEquals(3_400, viewModel.used())
            val deleted = assertNotNull(viewModel.notice.value?.saved)
            viewModel.setDeleted(viewModel.id(), deleted, deleted = false)
            runCurrent()
            assertEquals(3_800, viewModel.used())
        }

    @Test
    fun `a weight that changed the food can be taken back after the app was started again, once`() =
        runTest {
            dogs.records.value = listOf(fedPuppy("Ada", today))
            val first = open()
            first.log("Ada", "new", WeightDraft("3,9", today))
            runCurrent()
            assertEquals(3_900, first.used())
            val viewModel = open()
            assertNull(viewModel.notice.value)
            val change =
                assertIs<PlanChange.ByWeight>(
                    viewModel
                        .ready()
                        .undoable.changes
                        .single(),
                )
            repeat(2) { viewModel.undo("Ada", change) }
            runCurrent()
            assertEquals(3_470, viewModel.used())
            assertEquals(1, dogs.changes.count { it.after.deleted })
            assertFalse(viewModel.refused.value)
            assertEquals(setOf("new"), viewModel.ready().undoable.deletedIds)
        }

    @Test
    fun `an undo of a weight that somebody else came before is not made, and that is told`() =
        runTest {
            dogs.records.value = listOf(fedPuppy("Ada", today))
            val viewModel = open()
            viewModel.log("Ada", "new", WeightDraft("3,6", today))
            runCurrent()
            val undo =
                assertIs<PlanChange.ByWeight>(
                    viewModel
                        .ready()
                        .undoable.changes
                        .single(),
                )
            clock.now = clock.now.plusSeconds(60)
            dogs.edit("Ada") { record ->
                val theirs = record.weights.last().copy(grams = 3_700, changedAt = clock.now, changedBy = "bo")
                record.copy(weights = record.weights.dropLast(1) + theirs)
            }
            runCurrent()
            assertEquals(emptyList(), viewModel.ready().undoable.changes)
            val theirs = dogs.records.value
            viewModel.undo("Ada", undo)
            runCurrent()
            assertEquals(theirs, dogs.records.value)
            assertTrue(viewModel.refused.value)
        }

    @Test
    fun `future dates, dates before birth and nonsense are not logged`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3,5", today.plusDays(1)))
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3,5", puppy.birthDate!!.minusDays(1)))
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3500", today))
            val first = viewModel.record().weights.single()
            viewModel.startCorrecting(viewModel.id(), first.id)
            viewModel.save(WeightDraft("3,5", today.plusDays(1)))
            assertNotNull(viewModel.weightForm.value)
            assertEquals(emptyList(), dogs.changes)
        }

    @Test
    fun `correcting the older weight keeps the newer one and asks, and no refuses it`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4")
            pass(14)
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("4,8", date()))
            runCurrent()
            assertEquals(4_800, viewModel.used())
            val older = viewModel.record().weights.first { it.grams == 3_400 }
            viewModel.startCorrecting(viewModel.id(), older.id)
            viewModel.save(WeightDraft("2,5", today))
            runCurrent()
            val change = dogs.changes.last()
            assertEquals(2_500, change.after.grams)
            assertEquals(4_800, change.confirm?.grams)
            assertEquals(4_800, viewModel.used())
            val kept = assertNotNull(viewModel.kept.value)
            assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, kept.outcome)

            viewModel.decide(viewModel.id(), kept.weight, use = false)
            runCurrent()
            assertEquals(2_500, viewModel.used())
            assertNull(viewModel.kept.value)
        }

    @Test
    fun `an answer about a weight corrected on another phone lapses`() =
        runTest {
            val viewModel = open()
            viewModel.add("4,3")
            pass(1)
            viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3,9", date()))
            runCurrent()
            val shown = viewModel.record().weights.first { it.grams == 3_900 }
            dogs.edit(viewModel.record().dog.id) { record ->
                record.copy(weights = record.weights.map { if (it.id == shown.id) it.copy(grams = 4_100) else it })
            }
            runCurrent()
            viewModel.decide(viewModel.id(), shown, use = true)
            runCurrent()
            val asked = assertNotNull(viewModel.record().weights.find { it.id == shown.id })
            assertEquals(4_100, asked.grams)
            assertNull(asked.use)
            assertEquals(4_300, viewModel.used())
        }

    @Test
    fun `a change that failed leaves no question behind, and is told here only if it was never noted`() =
        runTest {
            for ((error, isTold) in listOf(RefusedException() to false, NotNotedException() to true)) {
                val viewModel = open()
                viewModel.add()
                pass(7)
                dogs.server = CompletableDeferred()
                viewModel.log(viewModel.id(), dogs.newId(), WeightDraft("3,8", date()))
                runCurrent()
                assertNotNull(viewModel.notice.value)
                dogs.server.completeExceptionally(error)
                runCurrent()
                assertEquals(isTold, viewModel.refused.value)
                assertNull(viewModel.notice.value)
                dogs.server = CompletableDeferred(Unit)
            }
        }

    @Test
    fun `the adult weight is asked about after a month on an open screen, until someone answers`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            runCurrent()
            assertEquals(emptySet(), viewModel.ready().adultWeightQuestions)
            pass(31)
            advanceTimeBy(1.minutes)
            assertEquals(setOf(AdultWeightQuestion.A_MONTH_HAS_PASSED), viewModel.ready().adultWeightQuestions)
            viewModel.keepAdultWeight(viewModel.id())
            runCurrent()
            assertEquals(emptySet(), viewModel.ready().adultWeightQuestions)
            assertEquals(AdultWeight(7_000, 9_000), viewModel.record().adultWeight)
        }

    @Test
    fun `an edit is compared with what the person was shown`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = false)
            val before = assertNotNull(viewModel.form.value?.before)
            dogs.edit(before.dog.id) {
                it.copy(
                    settings =
                        it.settings + Setting("bo", AdultWeight(9_000, 9_000), clock.now.plusSeconds(1), clock.now),
                )
            }
            runCurrent()
            viewModel.save(puppy.copy(name = "New"), null)
            runCurrent()
            val edit = dogs.edits.single()
            assertEquals("New", edit.after.name)
            assertEquals(emptyList(), edit.settings)
        }

    @Test
    fun `the switcher shows the chosen dog, and a new dog is shown at once`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            viewModel.add(draft = puppy.copy(name = "Other"))
            runCurrent()
            assertEquals(listOf("Test", "Other"), viewModel.ready().dogs.map { it.name })
            assertEquals("Other", viewModel.record().dog.name)
            viewModel.select(
                viewModel
                    .ready()
                    .dogs
                    .first()
                    .id,
            )
            runCurrent()
            assertEquals("Test", viewModel.record().dog.name)
        }

    private fun range(low: Int) = Setting("range$low", AdultWeight(low, 9_000), clock.now, clock.now)

    private fun addOlderDog() {
        val first = dogs.records.value.first()
        dogs.records.value = listOf(first.copy(dog = first.dog.copy(id = "older", name = "Older"))) + dogs.records.value
    }

    @Test
    fun `the dog on the screen stays when an older one arrives, and after the app was ended`() =
        runTest {
            dogs.records.value = listOf(DogRecord(dog("bob"), emptyList(), listOf(range(7_000)), session.timeZone))
            val viewModel = open()
            assertEquals("bob", viewModel.id())
            addOlderDog()
            runCurrent()
            assertEquals("bob", viewModel.id())
            assertEquals("bob", open().id())
        }

    private fun dog(id: String) = Dog(id, id, today.minusWeeks(12), Sex.FEMALE, createdAt = clock.now)

    @Test
    fun `a change made for another dog than the one shown is not saved, and that is told`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            addOlderDog()
            runCurrent()
            viewModel.log("older", dogs.newId(), WeightDraft("3,8", today))
            viewModel.keepAdultWeight("older")
            viewModel.startEditing("older", reviewsAdultWeight = false)
            assertEquals(emptyList(), dogs.changes)
            assertTrue(viewModel.refused.value)
            assertNull(viewModel.form.value)
        }

    @Test
    fun `coming back after a while never shows the start again`() =
        runTest {
            val sessions =
                object : Sessions {
                    override suspend fun open() = session
                }
            val viewModel = DogViewModel(FakeSessions(session), dogs, contacts().follow(), clock, saved)
            val seen = mutableListOf<PageState<DogPage>>()
            val first = backgroundScope.launch { viewModel.state.collect { seen += it } }
            runCurrent()
            assertNotNull(seen.last().ready)
            first.cancel()
            advanceTimeBy(1.minutes)
            seen.clear()
            backgroundScope.launch { viewModel.state.collect { seen += it } }
            runCurrent()
            assertTrue(seen.isNotEmpty() && seen.all { it.ready != null })
        }

    @Test
    fun `an open form comes back with what was shown when it was opened`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = false)
            val form = assertNotNull(viewModel.form.value)
            pass(1)
            assertEquals(form.copy(today = today.plusDays(1)), open().form.value)
        }

    @Test
    fun `saving the same range from the question answers it`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            pass(31)
            advanceTimeBy(1.minutes)
            assertEquals(setOf(AdultWeightQuestion.A_MONTH_HAS_PASSED), viewModel.ready().adultWeightQuestions)
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = true)
            viewModel.save(puppy.copy(low = "7", high = "9"), null)
            runCurrent()
            assertEquals(emptySet(), viewModel.ready().adultWeightQuestions)
        }

    @Test
    fun `the same range is not put back over one that someone changed meanwhile`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = true)
            clock.now = clock.now.plusSeconds(1)
            dogs.edit(viewModel.id()) { it.copy(settings = it.settings + range(8_000)) }
            runCurrent()
            viewModel.save(puppy.copy(low = "7", high = "9"), null)
            runCurrent()
            assertEquals(AdultWeight(8_000, 9_000), viewModel.record().adultWeight)
        }

    @Test
    fun `confirming an untouched adult weight never replaces a newer one, however often it is saved`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = true)
            clock.now = clock.now.plusSeconds(1)
            dogs.edit(viewModel.id()) { it.copy(settings = it.settings + range(8_000)) }
            runCurrent()
            clock.now = clock.now.plusSeconds(1)
            repeat(2) {
                viewModel.save(puppy.copy(low = "7", high = "9"), null)
                runCurrent()
            }
            assertNull(viewModel.form.value)
            assertEquals(AdultWeight(8_000, 9_000), viewModel.record().adultWeight)
        }

    @Test
    fun `an adult weight that somebody else has changed is not replaced without a word`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = false)
            clock.now = clock.now.plusSeconds(1)
            dogs.edit(viewModel.id()) { it.copy(settings = it.settings + range(8_000)) }
            runCurrent()
            val typed = puppy.copy(low = "6", high = "9")
            viewModel.save(typed, null)
            runCurrent()
            assertEquals(AdultWeight(8_000, 9_000), viewModel.record().adultWeight)
            assertTrue(assertNotNull(viewModel.form.value).isWarned)
            clock.now = clock.now.plusSeconds(1)
            viewModel.save(typed, null)
            runCurrent()
            assertEquals(AdultWeight(6_000, 9_000), viewModel.record().adultWeight)
        }

    @Test
    fun `an edit tells which weight is used now, also when it was logged after the form was opened`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4", puppy.copy(low = "7", high = "9"))
            runCurrent()
            viewModel.startEditing(viewModel.id(), reviewsAdultWeight = false)
            clock.now = clock.now.plusSeconds(1)
            dogs.edit(viewModel.id()) { it.copy(weights = it.weights + Weight("new", 3_500, clock.now, clock.now)) }
            runCurrent()
            viewModel.save(puppy.copy(low = "7,5", high = "9"), null)
            runCurrent()
            val edit = dogs.edits.single()
            assertEquals("new" to "new", edit.usedBefore?.id to edit.usedAfter?.id)
        }

    /** This page doesn't read the meals, so its own time would be too new for Today. */
    @Test
    fun `the page tells its own last contact, or that of Today when it opens, and never stores one`() =
        runTest {
            dogs.records.value = listOf(fedPuppy("Ada", today))
            val phone = contacts()
            phone.stored.value = Remembered(mapOf("Ada" to phone.now()))
            val stored = phone.stored.value
            val opened = clock.now
            clock.now = opened.plusSeconds(600)
            advanceTimeBy(600_000)
            val viewModel = DogViewModel(FakeSessions(session), dogs, phone.follow(), clock, saved)
            backgroundScope.launch { viewModel.state.collect {} }

            fun contact() = assertNotNull(viewModel.state.value.ready).contact
            for (read in listOf(dogs.isCurrent, dogs.isListCurrent)) {
                read.value = true
                runCurrent()
                assertEquals(Contact.UpToDate, contact())
                val own = LastContact.At(clock.now)
                read.value = false
                runCurrent()
                assertEquals(Contact.Checking(own), contact())
                clock.now += ContactWatch.PATIENCE
                advanceTimeBy(ContactWatch.PATIENCE.toMillis())
                runCurrent()
                assertEquals(Contact.NotUpToDate(own), contact())
                read.value = true
            }
            assertEquals(stored, phone.stored.value)
            assertEquals(0, phone.saves)
            dogs.isCurrent.value = false
            val other = DogViewModel(FakeSessions(session), dogs, phone.follow(), clock, saved)
            backgroundScope.launch { other.state.collect {} }
            runCurrent()
            assertEquals(
                Contact.Checking(LastContact.At(opened)),
                assertNotNull(other.state.value.ready).contact,
            )
        }
}
