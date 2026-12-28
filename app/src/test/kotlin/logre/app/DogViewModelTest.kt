package logre.app

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.domain.AdultWeight
import logre.domain.AdultWeightQuestion
import logre.domain.Dog
import logre.domain.DogChange
import logre.domain.DogDraft
import logre.domain.DogRecord
import logre.domain.LifeStage
import logre.domain.Setting
import logre.domain.SettingValue
import logre.domain.Sex
import logre.domain.Weight
import logre.domain.WeightChange
import logre.domain.WeightDraft
import logre.domain.WeightOutcome
import logre.domain.decided
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class DogViewModelTest {
    private val session = Session("ann", "home", "placeholder", ZoneId.of("Europe/Oslo"))
    private var now = Instant.parse("2026-12-28T17:00:00Z")
    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = DogDraft("Test", today.minusWeeks(12), Sex.FEMALE, "", "8", "")

    private val clock =
        object : Clock() {
            override fun instant() = now

            override fun getZone() = ZoneOffset.UTC

            override fun withZone(zone: ZoneId) = this
        }

    /** Shows every change at once and only then waits for the server, like Firestore does. */
    private inner class FakeDogs : DogRepository {
        val records = MutableStateFlow(emptyList<DogRecord>())
        val changes = mutableListOf<WeightChange>()
        val edits = mutableListOf<DogChange>()
        var server = CompletableDeferred(Unit)
        private var ids = 0

        override fun observeDogs(session: Session) =
            records.map { all -> Observed(all.map { it.dog }, sent = true, current = true, incomplete = false) }

        override fun observeRecord(
            session: Session,
            dog: Dog,
        ) = records.map { all ->
            Observed(all.first { it.dog.id == dog.id }, sent = true, current = true, incomplete = false)
        }

        override fun newId() = "id${ids++}"

        override suspend fun add(
            session: Session,
            dog: Dog,
            settings: List<SettingValue>,
            weight: Weight,
        ) {
            records.value += DogRecord(dog, listOf(weight), settings.map { it.stored() }, session.timeZone)
            server.await()
        }

        private fun SettingValue.stored() = Setting(newId(), this, now, now)

        override suspend fun change(
            session: Session,
            change: DogChange,
        ) {
            edits += change
            edit(change.after.id) { record ->
                record.copy(dog = change.after, settings = record.settings + change.settings.map { it.stored() })
            }
            server.await()
        }

        override suspend fun change(
            session: Session,
            dogId: String,
            change: WeightChange,
        ) {
            changes += change
            edit(dogId) { record ->
                val weights = record.weights.filter { it.id != change.after.id } + change.after
                record.copy(weights = weights.map { if (it.id == change.confirm?.id) it.decided(true) else it })
            }
            server.await()
        }

        override suspend fun addSetting(
            session: Session,
            dogId: String,
            value: SettingValue,
        ) = edit(dogId) { it.copy(settings = it.settings + value.stored()) }

        fun edit(
            dogId: String,
            change: (DogRecord) -> DogRecord,
        ) {
            records.value = records.value.map { if (it.dog.id == dogId) change(it) else it }
        }
    }

    private val dogs = FakeDogs()
    private val saved = SavedStateHandle()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(): DogViewModel {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        return DogViewModel(sessions, dogs, clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }
    }

    private fun DogViewModel.ready() = assertIs<DogState.Ready>(state.value)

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
        now = now.plus(days, ChronoUnit.DAYS)
    }

    private fun date() = now.atZone(session.timeZone).toLocalDate()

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
            viewModel.log(viewModel.id(), WeightDraft("3,8", date()))
            runCurrent()
            assertEquals(3_800, viewModel.used())
            val notice = assertNotNull(viewModel.notice.value)
            assertEquals(3_400 to 3_800, notice.usedBefore?.grams to notice.usedAfter?.grams)
            val undo = assertNotNull(notice.undo)
            viewModel.setDeleted(viewModel.id(), undo, undo.deleted)
            runCurrent()
            assertEquals(3_400, viewModel.used())
            val restore = assertNotNull(viewModel.notice.value?.undo)
            viewModel.setDeleted(viewModel.id(), restore, restore.deleted)
            runCurrent()
            assertEquals(3_800, viewModel.used())
        }

    @Test
    fun `future dates, dates before birth and nonsense are not logged`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            viewModel.log(viewModel.id(), WeightDraft("3,5", today.plusDays(1)))
            viewModel.log(viewModel.id(), WeightDraft("3,5", puppy.birthDate!!.minusDays(1)))
            viewModel.log(viewModel.id(), WeightDraft("3500", today))
            val first = viewModel.record().weights.single()
            viewModel.correct(viewModel.id(), first, WeightDraft("3,5", today.plusDays(1)))
            assertEquals(emptyList(), dogs.changes)
        }

    @Test
    fun `correcting the older weight keeps the newer one and asks, and no refuses it`() =
        runTest {
            val viewModel = open()
            viewModel.add("3,4")
            pass(14)
            viewModel.log(viewModel.id(), WeightDraft("4,8", date()))
            runCurrent()
            assertEquals(4_800, viewModel.used())
            val older = viewModel.record().weights.first { it.grams == 3_400 }
            viewModel.correct(viewModel.id(), older, WeightDraft("2,5", today))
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
            viewModel.log(viewModel.id(), WeightDraft("3,9", date()))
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
    fun `a refused change is told and leaves no question behind`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            pass(7)
            dogs.server = CompletableDeferred()
            viewModel.log(viewModel.id(), WeightDraft("3,8", date()))
            runCurrent()
            assertNotNull(viewModel.notice.value)
            dogs.server.completeExceptionally(RefusedException())
            runCurrent()
            assertTrue(viewModel.refused.value)
            assertNull(viewModel.notice.value)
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
                it.copy(settings = it.settings + Setting("bo", AdultWeight(9_000, 9_000), now.plusSeconds(1), now))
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

    private fun range(low: Int) = Setting("range$low", AdultWeight(low, 9_000), now, now)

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

    private fun dog(id: String) = Dog(id, id, today.minusWeeks(12), Sex.FEMALE, createdAt = now)

    @Test
    fun `a change made for another dog than the one shown is not saved, and that is told`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            addOlderDog()
            runCurrent()
            viewModel.log("older", WeightDraft("3,8", today))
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
            val viewModel = DogViewModel(sessions, dogs, clock, saved)
            val seen = mutableListOf<DogState>()
            val first = backgroundScope.launch { viewModel.state.collect { seen += it } }
            runCurrent()
            assertIs<DogState.Ready>(seen.last())
            first.cancel()
            advanceTimeBy(1.minutes)
            seen.clear()
            backgroundScope.launch { viewModel.state.collect { seen += it } }
            runCurrent()
            assertTrue(seen.isNotEmpty() && seen.all { it is DogState.Ready })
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
            now = now.plusSeconds(1)
            dogs.edit(viewModel.id()) { it.copy(settings = it.settings + range(8_000)) }
            runCurrent()
            viewModel.save(puppy.copy(low = "7", high = "9"), null)
            runCurrent()
            assertEquals(AdultWeight(8_000, 9_000), viewModel.record().adultWeight)
        }
}
