package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.FakeBodyChecks
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.AccessLostException
import logre.app.data.DogRepository
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.Observed
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.BodyCheckDraft
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.food.DayPlan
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
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class BodyViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock).also { it.records.value = listOf(fedPuppy("Ada", today)) }
    private val checks = FakeBodyChecks(clock)
    private val sessions = FakeSessions(session)
    private var saved = SavedStateHandle()
    private val draft = BodyCheckDraft(6, today, " Test ")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(dogs: DogRepository = this@BodyViewModelTest.dogs): BodyViewModel =
        BodyViewModel(
            sessions,
            dogs,
            checks,
            FakeContacts(clock) { testScheduler.currentTime }.follow(),
            clock,
            saved,
        ).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun BodyViewModel.ready() = assertNotNull(state.value.ready)

    private fun BodyViewModel.latest() = ready().checks?.latest

    private fun BodyViewModel.add(draft: BodyCheckDraft = this@BodyViewModelTest.draft) {
        open("Ada")
        save(draft)
    }

    private fun stored() =
        checks.stored.value
            .orEmpty()["Ada"]
            .orEmpty()

    @Test
    fun `a body check is stored without waiting for the server`() =
        runTest {
            checks.server = CompletableDeferred()
            val viewModel = open()
            assertNull(viewModel.latest())
            viewModel.add()
            runCurrent()
            assertNull(viewModel.form.value)
            val check = assertNotNull(viewModel.latest())
            assertEquals(listOf(6, "Test", clock.now), listOf(check.score, check.note, check.checkedAt))
            viewModel.add(BodyCheckDraft(5, today.minusDays(3)))
            runCurrent()
            assertEquals(6, viewModel.latest()?.score)
            assertEquals(
                today
                    .minusDays(3)
                    .atTime(12, 0)
                    .atZone(session.timeZone)
                    .toInstant(),
                stored().last().checkedAt,
            )
            assertNull(stored().last().note)
        }

    @Test
    fun `no score changes the dog, its food or its amounts`() =
        runTest {
            val before = dogs.records.value
            val plan = assertIs<DayPlan.Calculated>(before.single().plan(today))
            val viewModel = open()
            for (score in 1..9) {
                viewModel.add(BodyCheckDraft(score, today))
                runCurrent()
                assertEquals(score, stored().last().score)
                assertEquals(before, dogs.records.value)
                assertEquals(plan, viewModel.ready().record?.plan(today))
            }
        }

    @Test
    fun `a form with mistakes stores nothing and stays open`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada")
            val born =
                dogs.records.value
                    .single()
                    .dog.birthDate
            val wrong =
                listOf(
                    draft.copy(score = null),
                    draft.copy(score = 10),
                    draft.copy(date = today.plusDays(1)),
                    draft.copy(date = born.minusDays(1)),
                    draft.copy(note = "x".repeat(501)),
                )
            for (one in wrong) viewModel.save(one)
            assertNotNull(viewModel.form.value)
            assertEquals(0, checks.writes)
        }

    @Test
    fun `two quick taps on save store one`() =
        runTest {
            checks.note = CompletableDeferred()
            val viewModel = open()
            viewModel.add()
            viewModel.save(draft)
            checks.note.complete(Unit)
            runCurrent()
            assertEquals(1, stored().size)
            assertEquals(1, checks.writes)
        }

    @Test
    fun `a form that comes back after it was saved closes, also while the first one is on its way`() =
        runTest {
            for (note in listOf(CompletableDeferred(Unit), CompletableDeferred())) {
                checks.note = note
                val viewModel = open()
                viewModel.open("Ada")
                val before = saved.get<Any>("form")
                viewModel.save(draft)
                runCurrent()
                saved = SavedStateHandle(mapOf("dog" to "Ada", "form" to before))
                val again = open()
                assertNull(again.form.value)
                again.save(draft)
                saved = SavedStateHandle()
            }
            assertEquals(2, checks.writes)
        }

    @Test
    fun `nothing is saved before it is known what is stored`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada")
            checks.stored.value = null
            runCurrent()
            assertNull(viewModel.ready().recordFor(assertNotNull(viewModel.form.value)))
            viewModel.save(draft)
            assertNotNull(viewModel.form.value)
            assertEquals(0, checks.writes)
        }

    @Test
    fun `one can be deleted and restored, and a second tap changes nothing`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            runCurrent()
            val check = assertNotNull(viewModel.latest())
            checks.note = CompletableDeferred()
            repeat(2) { viewModel.setDeleted("Ada", check, deleted = true) }
            checks.note.complete(Unit)
            runCurrent()
            assertEquals(2, checks.writes)
            assertNull(viewModel.latest())
            val deleted =
                assertNotNull(viewModel.ready().checks)
                    .listed
                    .single()
            repeat(2) { viewModel.setDeleted("Ada", deleted, deleted = false) }
            runCurrent()
            assertEquals(3, checks.writes)
            assertEquals(6, viewModel.latest()?.score)
        }

    @Test
    fun `a deleted one leaves its place after two days`() =
        runTest {
            val viewModel = open()
            viewModel.add()
            runCurrent()
            viewModel.setDeleted("Ada", assertNotNull(viewModel.latest()), deleted = true)
            clock.now += Duration.ofDays(2)
            val later = assertNotNull(open().ready().checks)
            assertEquals(0 to 1, later.listed.size to later.deletedEarlier.size)
        }

    @Test
    fun `a change for another dog than the one that is shown is dropped`() =
        runTest {
            dogs.records.value += fedPuppy("Bea", today)
            val viewModel = open()
            viewModel.add()
            runCurrent()
            val check = assertNotNull(viewModel.latest())
            viewModel.open("Ada")
            viewModel.select("Bea")
            runCurrent()
            assertNull(viewModel.form.value)
            assertNull(viewModel.latest())
            viewModel.open("Ada")
            assertNull(viewModel.form.value)
            viewModel.setDeleted("Ada", check, deleted = true)
            assertEquals(1, checks.writes)
        }

    @Test
    fun `a write that fails doesn't stop the app, and the bar for what wasn't saved tells about it`() =
        runTest {
            val viewModel = open()
            for (failure in listOf(NotNotedException(), RefusedException())) {
                checks.note = CompletableDeferred<Unit>().also { it.completeExceptionally(failure) }
                viewModel.add()
                runCurrent()
                assertNull(viewModel.latest())
            }
        }

    @Test
    fun `body checks that can't be read leave the dog as it was`() =
        runTest {
            checks.stored.value = null
            checks.isIncomplete.value = true
            val ready = open().ready()
            assertNotNull(ready.record)
            assertNull(ready.checks)
            assertEquals(true, ready.incomplete)
        }

    @Test
    fun `a page is never up to date while its dog is being read`() =
        runTest {
            val ada = dogs.records.value
            dogs.records.value = emptyList()
            val viewModel =
                open(
                    object : DogRepository by dogs {
                        override fun observeRecord(
                            session: Session,
                            dog: Dog,
                            tells: Boolean,
                        ) = emptyFlow<Observed<DogRecord>>()
                    },
                )
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
            dogs.records.value = ada
            runCurrent()
            assertNull(viewModel.ready().record)
            assertIs<Contact.Checking>(viewModel.ready().contact)
        }

    @Test
    fun `whatever the server says about the body checks alone, the dog is still shown, and they come back`() =
        runTest {
            for (failure in listOf(NoConnectionException(), AccessLostException())) {
                checks.observeFails = failure
                val viewModel = open()
                val ready = viewModel.ready()
                assertEquals("Ada", ready.record?.dog?.id)
                assertNull(ready.checks)
                assertEquals(true, ready.incomplete)
                checks.observeFails = null
                viewModel.tryAgain()
                runCurrent()
                assertNotNull(viewModel.ready().checks)
                assertEquals(false, viewModel.ready().incomplete)
            }
        }

    @Test
    fun `a form stays open, and saves nothing, while the body checks can't be read`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada")
            checks.observeFails = NoConnectionException()
            viewModel.tryAgain()
            runCurrent()
            assertNull(viewModel.ready().recordFor(assertNotNull(viewModel.form.value)))
            viewModel.save(draft)
            assertNotNull(viewModel.form.value)
            assertEquals(0, checks.writes)
        }

    @Test
    fun `the page says so when the dog itself can't be read`() =
        runTest {
            dogs.observeFails = NoConnectionException()
            assertEquals(PageState.CannotStart, open().state.value)
            dogs.observeFails = AccessLostException()
            assertEquals(PageState.AccessLost, open().state.value)
        }

    @Test
    fun `a phone that was removed says so`() =
        runTest {
            sessions.fails = AccessLostException()
            assertEquals(PageState.AccessLost, open().state.value)
        }
}
