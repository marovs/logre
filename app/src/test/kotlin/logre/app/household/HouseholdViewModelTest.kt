package logre.app.household

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.FakeContacts
import logre.app.FakeMembers
import logre.app.FakeSessions
import logre.app.R
import logre.app.TestClock
import logre.app.data.AccessLostException
import logre.app.data.Member
import logre.app.data.NoConnectionException
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.StorageException
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch
import logre.domain.contact.LastContact
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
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
class HouseholdViewModelTest {
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val sessions = FakeSessions(Session("ann", "home", ZoneOffset.UTC))
    private val bo = Member("bo", "Bo", true, joinedAt = clock.now)
    private val members = FakeMembers(listOf(bo, Member("ann", "Ann", true), Member("rae", "Rae", false)))
    private val contacts = FakeContacts(clock)
    private val saved = SavedStateHandle()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        HouseholdViewModel(sessions, members, contacts.follow(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun HouseholdViewModel.ready() = assertIs<HouseholdState.Ready>(state.value)

    @Test
    fun `the list tells who you are, who the others are and who was removed`() =
        runTest {
            val ready = open().ready()
            assertEquals("Ann", ready.me?.name)
            assertEquals(listOf("Bo"), ready.others.map { it.name })
            assertEquals(listOf("Rae"), ready.removed.map { it.name })
        }

    /** The time of the last contact is only kept for each dog. *Never* would be a guess. */
    @Test
    fun `without an answer, the list says that it may be old, but not that there never was contact`() =
        runTest {
            members.isCurrent.value = false
            val viewModel = open()
            assertEquals(Contact.Checking(LastContact.Unknown), viewModel.ready().contact)
            contacts.slept += ContactWatch.PATIENCE
            clock.now += ContactWatch.PATIENCE
            advanceTimeBy(1_500)
            assertEquals(Contact.NotUpToDate(LastContact.Unknown), viewModel.ready().contact)
            members.isCurrent.value = true
            runCurrent()
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
        }

    @Test
    fun `the list says when somebody in it can't be read`() =
        runTest {
            assertFalse(open().ready().incomplete)
            members.isIncomplete = true
            assertTrue(open().ready().incomplete)
        }

    @Test
    fun `a full phone, lost access and a missing connection are told apart`() =
        runTest {
            sessions.fails = StorageException(IOException())
            assertEquals(HouseholdState.NoStorage, open().state.value)
            sessions.fails = AccessLostException()
            assertEquals(HouseholdState.AccessLost, open().state.value)
            sessions.fails = NoConnectionException()
            assertEquals(HouseholdState.CannotStart, open().state.value)
        }

    @Test
    fun `a new name shows once the server has it, and a failure is explained`() =
        runTest {
            members.server = CompletableDeferred()
            val viewModel = open()
            viewModel.rename("Anna")
            runCurrent()
            assertEquals("Ann", viewModel.ready().me?.name)
            assertTrue(viewModel.isWorking.value)
            members.server.complete(Unit)
            runCurrent()
            assertEquals("Anna", viewModel.ready().me?.name)
            members.fails = NoConnectionException()
            viewModel.rename("Annie")
            runCurrent()
            assertEquals("Anna", viewModel.ready().me?.name)
            assertEquals(R.string.household_no_connection, viewModel.problem.value)
        }

    @Test
    fun `an invite is shown until somebody uses it`() =
        runTest {
            val viewModel = open()
            viewModel.makeInvite()
            runCurrent()
            val invite = assertNotNull(viewModel.ready().invite)
            members.stored.value += Member("max", "Max", true, invite = invite.code)
            runCurrent()
            assertNull(viewModel.ready().invite)
            assertEquals("Max", viewModel.ready().joined?.name)
        }

    @Test
    fun `an invite disappears when it expires`() =
        runTest {
            val viewModel = open()
            viewModel.makeInvite()
            runCurrent()
            clock.now = assertNotNull(viewModel.ready().invite).expiresAt
            advanceTimeBy(1.minutes)
            assertNull(viewModel.ready().invite)
        }

    @Test
    fun `an invite can be hidden, and is not saved with the screen`() =
        runTest {
            val viewModel = open()
            viewModel.makeInvite()
            runCurrent()
            val code = assertNotNull(viewModel.ready().invite).code
            assertTrue(saved.keys().none { code.secret in saved.get<Any>(it).toString() })
            assertNull(open().ready().invite)
            viewModel.closeInvite()
            runCurrent()
            assertNull(viewModel.ready().invite)
        }

    @Test
    fun `nobody is removed before the question is answered`() =
        runTest {
            val viewModel = open()
            viewModel.ask(bo, replacesPhone = false)
            viewModel.answer(isSure = false)
            runCurrent()
            assertNull(viewModel.removal.value)
            assertEquals(1, viewModel.ready().others.size)
            viewModel.ask(bo, replacesPhone = false)
            viewModel.answer(isSure = true)
            runCurrent()
            assertEquals(emptyList(), viewModel.ready().others)
            assertNull(viewModel.ready().invite)
        }

    @Test
    fun `replacing a phone removes the old one and shows an invite`() =
        runTest {
            val viewModel = open()
            viewModel.ask(bo, replacesPhone = true)
            viewModel.answer(isSure = true)
            runCurrent()
            assertEquals(emptyList(), viewModel.ready().others)
            assertNotNull(viewModel.ready().invite)
        }

    @Test
    fun `the question is still about the same person after Android has ended the app`() =
        runTest {
            open().ask(bo, replacesPhone = true)
            assertEquals(Removal("bo", "Bo", replacesPhone = true), open().removal.value)
        }

    @Test
    fun `a failure is explained, and changes nothing`() =
        runTest {
            val viewModel = open()
            members.fails = NoConnectionException()
            viewModel.makeInvite()
            runCurrent()
            assertEquals(R.string.household_no_connection, viewModel.problem.value)
            viewModel.ask(bo, replacesPhone = true)
            viewModel.answer(isSure = true)
            runCurrent()
            assertEquals(R.string.replace_no_connection, viewModel.problem.value)
            members.fails = RefusedException()
            viewModel.ask(bo, replacesPhone = true)
            viewModel.answer(isSure = true)
            runCurrent()
            assertEquals(R.string.household_refused, viewModel.problem.value)
            assertNull(viewModel.ready().invite)
            assertEquals(1, viewModel.ready().others.size)
            assertFalse(viewModel.isWorking.value)
            members.fails = null
            viewModel.makeInvite()
            runCurrent()
            assertNull(viewModel.problem.value)
        }

    @Test
    fun `tapping twice makes one invite`() =
        runTest {
            members.server = CompletableDeferred()
            val viewModel = open()
            viewModel.makeInvite()
            assertTrue(viewModel.isWorking.value)
            viewModel.makeInvite()
            members.server.complete(Unit)
            runCurrent()
            assertNotNull(viewModel.ready().invite)
            assertEquals(1, members.invites)
        }
}
