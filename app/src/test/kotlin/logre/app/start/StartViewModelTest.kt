package logre.app.start

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.R
import logre.app.data.AccessLostException
import logre.app.data.DamagedSettings
import logre.app.data.Households
import logre.app.data.JoinException
import logre.app.data.NoConnectionException
import logre.app.data.SavedHousehold
import logre.app.data.Session
import logre.app.data.StorageException
import logre.domain.household.InviteCode
import logre.domain.household.JoinProblem
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeHouseholds(
    first: SavedHousehold = SavedHousehold.None,
) : Households {
    val stored = MutableStateFlow(first)
    var readFails: Exception? = null
    var server = CompletableDeferred(Unit)
    var fails: Exception? = null
    val asked = mutableListOf<String>()
    private var starts = 0L
    private val session = Session("ann", "home", ZoneOffset.UTC)

    override val saved = stored.map { household -> readFails?.let { throw it } ?: household }

    override suspend fun found(name: String) = start("found $name", SavedHousehold.Present(session, 0))

    override suspend fun join(
        code: InviteCode,
        name: String,
    ) = start("join $name", present())

    private suspend fun start(
        request: String,
        household: SavedHousehold.Present,
    ): Session {
        asked += request
        server.await()
        fails?.let { throw it }
        stored.value = household
        return household.session
    }

    override suspend fun repair() {
        asked += "repair"
        server.await()
        fails?.let { throw it }
        readFails = null
    }

    fun present() = SavedHousehold.Present(session, ++starts)
}

@OptIn(ExperimentalCoroutinesApi::class)
class StartViewModelTest {
    private val saved = SavedStateHandle()
    private val code = InviteCode.new()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a new phone starts nothing before somebody has chosen`() =
        runTest {
            val households = FakeHouseholds()
            val viewModel = StartViewModel(households, saved)
            assertEquals(StartState.Read(SavedHousehold.None), viewModel.state.value)
            assertNull(viewModel.step.value)
            assertEquals(emptyList(), households.asked)
        }

    @Test
    fun `a founding that was given up is offered at the next start, but never finished without a tap`() =
        runTest {
            val households = FakeHouseholds()
            households.server = CompletableDeferred()
            val before = StartViewModel(households, saved)
            before.open(StartStep.FOUND)
            before.found("Ann")
            households.stored.value = SavedHousehold.Unfinished("Ann")
            before.close()
            households.asked.clear()

            val viewModel = StartViewModel(households, SavedStateHandle())
            assertEquals(StartStep.FOUND, viewModel.step.value)
            assertFalse(viewModel.isWorking.value)
            assertEquals(emptyList(), households.asked)
            viewModel.close()
            viewModel.open(StartStep.JOIN)
            assertEquals(emptyList(), households.asked)
        }

    @Test
    fun `founding without a connection says that it needs one`() =
        runTest {
            val households = FakeHouseholds()
            households.fails = NoConnectionException()
            val viewModel = StartViewModel(households, saved)
            viewModel.found("Ann")
            assertEquals(R.string.cannot_start_problem, viewModel.problem.value)
        }

    @Test
    fun `an unfinished household is left alone when the person was about to join`() =
        runTest {
            StartViewModel(FakeHouseholds(), saved).open(StartStep.JOIN)
            val households = FakeHouseholds(SavedHousehold.Unfinished("Ann"))
            assertEquals(StartStep.JOIN, StartViewModel(households, saved).step.value)
            assertEquals(emptyList(), households.asked)
        }

    @Test
    fun `an unfinished household without a name waits for one`() =
        runTest {
            val households = FakeHouseholds(SavedHousehold.Unfinished(null))
            assertNull(StartViewModel(households, saved).step.value)
            assertEquals(emptyList(), households.asked)
        }

    @Test
    fun `every reason for not getting in has its own text`() =
        runTest {
            val households = FakeHouseholds()
            val viewModel = StartViewModel(households, saved)
            viewModel.open(StartStep.JOIN)
            val errors =
                listOf(NoConnectionException(), StorageException(IOException()), AccessLostException()) +
                    JoinProblem.entries.map { JoinException(it) }
            val texts =
                errors.map {
                    households.fails = it
                    viewModel.join(code, "Bo")
                    assertFalse(viewModel.isWorking.value)
                    viewModel.problem.value
                }
            assertEquals(errors.size, texts.filterNotNull().toSet().size)
            assertEquals(StartStep.JOIN, viewModel.step.value)
        }

    @Test
    fun `tapping twice joins once`() =
        runTest {
            val households = FakeHouseholds()
            households.server = CompletableDeferred()
            val viewModel = StartViewModel(households, saved)
            repeat(2) { viewModel.join(code, "Bo") }
            assertTrue(viewModel.isWorking.value)
            assertEquals(1, households.asked.size)
        }

    @Test
    fun `whoever gives up founding can join at once`() =
        runTest {
            val households = FakeHouseholds()
            households.server = CompletableDeferred()
            val viewModel = StartViewModel(households, saved)
            viewModel.open(StartStep.FOUND)
            viewModel.found("Ann")
            viewModel.close()
            assertFalse(viewModel.isWorking.value)
            viewModel.open(StartStep.JOIN)
            viewModel.join(code, "Ann")
            assertEquals(listOf("found Ann", "join Ann"), households.asked)
            assertTrue(viewModel.isWorking.value)
        }

    @Test
    fun `a join that got through after the person was told otherwise closes the form`() =
        runTest {
            val households = FakeHouseholds()
            val viewModel = StartViewModel(households, saved)
            viewModel.open(StartStep.JOIN)
            households.fails = NoConnectionException()
            viewModel.join(code, "Bo")
            assertEquals(R.string.join_no_connection, viewModel.problem.value)
            households.stored.value = households.present()
            assertEquals(StartStep.JOINED, viewModel.step.value)
            assertNull(viewModel.problem.value)
        }

    @Test
    fun `a phone that lost access comes back in through the same form`() =
        runTest {
            val households = FakeHouseholds()
            households.stored.value = households.present()
            val viewModel = StartViewModel(households, saved)
            viewModel.open(StartStep.JOIN)
            assertEquals(StartStep.JOIN, viewModel.step.value)
            viewModel.join(code, "Ann")
            assertEquals(StartStep.JOINED, viewModel.step.value)
        }

    @Test
    fun `whoever joins is told so once, also when Android ends the app meanwhile`() =
        runTest {
            val households = FakeHouseholds()
            StartViewModel(households, saved).join(code, "Bo")
            val viewModel = StartViewModel(households, saved)
            assertEquals(StartStep.JOINED, viewModel.step.value)
            viewModel.close()
            assertNull(viewModel.step.value)
            assertNull(StartViewModel(households, saved).step.value)
        }

    @Test
    fun `a join that got through while Android ended the app is told about at the next start`() =
        runTest {
            StartViewModel(FakeHouseholds(), saved).open(StartStep.JOIN)
            val joined = FakeHouseholds().present()
            assertEquals(StartStep.JOINED, StartViewModel(FakeHouseholds(joined), saved).step.value)
        }

    @Test
    fun `whoever types a new code after losing access keeps the form when Android ends the app`() =
        runTest {
            val lost = FakeHouseholds().present()
            StartViewModel(FakeHouseholds(lost), saved).open(StartStep.JOIN)
            assertEquals(StartStep.JOIN, StartViewModel(FakeHouseholds(lost), saved).step.value)
        }

    @Test
    fun `a phone that has been in use for a while is told nothing at the start`() =
        runTest {
            val household = FakeHouseholds().present()
            assertNull(StartViewModel(FakeHouseholds(household), saved).step.value)
        }

    @Test
    fun `whoever starts a household goes straight to it`() =
        runTest {
            val viewModel = StartViewModel(FakeHouseholds(), saved)
            viewModel.open(StartStep.FOUND)
            viewModel.found("Ann")
            assertNull(viewModel.step.value)
        }

    @Test
    fun `a full phone is told so and can try again`() =
        runTest {
            val households = FakeHouseholds()
            households.readFails = StorageException(IOException())
            val viewModel = StartViewModel(households, saved)
            assertEquals(StartState.NoStorage, viewModel.state.value)
            households.readFails = null
            viewModel.readAgain()
            assertEquals(StartState.Read(SavedHousehold.None), viewModel.state.value)
        }

    private fun damaged(hasCopy: Boolean) = StorageException(DamagedSettings(hasCopy))

    @Test
    fun `damaged settings are not a full phone, and nothing is repaired without a tap`() =
        runTest {
            val households = FakeHouseholds(SavedHousehold.Unfinished("Ann"))
            households.readFails = damaged(hasCopy = true)
            val viewModel = StartViewModel(households, saved)
            assertEquals(StartState.Damaged(hasCopy = true), viewModel.state.value)
            viewModel.readAgain()
            assertEquals(StartState.Damaged(hasCopy = true), viewModel.state.value)
            assertEquals(emptyList(), households.asked)
            viewModel.repair()
            assertEquals(listOf("repair"), households.asked)
            assertEquals(StartState.Read(SavedHousehold.Unfinished("Ann")), viewModel.state.value)
            assertEquals(StartStep.FOUND, viewModel.step.value)
        }

    @Test
    fun `a phone too full to repair is told so and can try again`() =
        runTest {
            val households = FakeHouseholds()
            households.readFails = damaged(hasCopy = false)
            households.fails = StorageException(IOException())
            val viewModel = StartViewModel(households, saved)
            viewModel.repair()
            assertEquals(StartState.Damaged(hasCopy = false), viewModel.state.value)
            assertEquals(R.string.no_storage_problem, viewModel.problem.value)
            households.fails = null
            viewModel.repair()
            assertNull(viewModel.problem.value)
            assertEquals(StartState.Read(SavedHousehold.None), viewModel.state.value)
        }

    @Test
    fun `damage found while joining is told about, and the form is there again afterwards`() =
        runTest {
            val households = FakeHouseholds()
            households.fails = damaged(hasCopy = false)
            val viewModel = StartViewModel(households, saved)
            viewModel.open(StartStep.JOIN)
            viewModel.join(code, "Bo")
            assertEquals(StartState.Damaged(hasCopy = false), viewModel.state.value)
            assertNull(viewModel.problem.value)
            households.fails = null
            viewModel.repair()
            assertEquals(StartState.Read(SavedHousehold.None), viewModel.state.value)
            assertEquals(StartStep.JOIN, viewModel.step.value)
        }
}
