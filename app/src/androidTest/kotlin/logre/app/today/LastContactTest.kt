package logre.app.today

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.data.AppClock
import logre.app.data.ClosedNotices
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.data.LocalCopy
import logre.app.data.PhoneTime
import logre.app.data.SavedContacts
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.newFile
import logre.app.newSettings
import logre.app.waitUntilConfirmed
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.Moment
import logre.domain.contact.Remembered
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** Whether Today is up to date, as the real Firestore tells it. */
@RunWith(AndroidJUnit4::class)
class LastContactTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private lateinit var phone: Phone
    private lateinit var session: Session

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    private class Opened(
        val viewModel: TodayViewModel,
        private val screen: Job,
    ) {
        suspend fun until(done: (Contact) -> Boolean): TodayState.Ready =
            viewModel.state.filterIsInstance<TodayState.Ready>().first { it.shown != null && done(it.contact) }

        suspend fun close() {
            screen.cancelAndJoin()
            checkNotNull(viewModel.viewModelScope.coroutineContext[Job]).cancelAndJoin()
        }
    }

    private fun CoroutineScope.open(phone: Phone): Opened {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        val noNotices =
            object : ClosedNotices {
                override fun observe(): Flow<Set<String>> = flowOf(emptySet())

                override suspend fun close(id: String) = Unit
            }
        val viewModel =
            TodayViewModel(
                sessions = sessions,
                dogs = phone.dogs(),
                meals = phone.meals(),
                events = phone.events(),
                members = FirestoreMemberRepository(phone.firestore, clock),
                closedNotices = noNotices,
                contacts = phone.follower(),
                clock = clock,
                saved = SavedStateHandle(),
            )
        return Opened(phones.closeAfterTest(viewModel), launch(Dispatchers.Default) { viewModel.state.collect {} })
    }

    @Before
    fun setUp() =
        test {
            phone = phones.start()
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            phone.store(session, Samples.puppy(clock.today(session), session.timeZone))
            phone.writes.waitUntilConfirmed(session)
        }

    private suspend fun Phone.stored(): Map<String, Moment> =
        contacts.observe(session.householdId).first { it.contacts.isNotEmpty() }.contacts

    @Test
    fun aStartWithoutAConnectionTellsWhenItWasLastUpToDateUntilItHasAnAnswer() =
        test {
            val before = clock.instant()
            val online = open(phone)
            online.until { it == Contact.UpToDate }
            val answered = clock.instant()
            val stored = phone.stored().getValue("Test").at
            assertTrue("$stored", stored in before..answered)
            online.close()

            val again = phones.restart(phone)
            again.firestore.disableNetwork().await()
            val offline = open(again)
            val checking = offline.until { it is Contact.Checking && it.last is LastContact.At }
            assertEquals(Contact.Checking(LastContact.At(stored)), checking.contact)
            assertFalse(checking.current)
            val marked = offline.until { it !is Contact.Checking }
            assertEquals(Contact.NotUpToDate(LastContact.At(stored)), marked.contact)

            again.firestore.enableNetwork().await()
            assertTrue(offline.until { it == Contact.UpToDate }.current)
            offline.close()
        }

    @Test
    fun aConnectionThatIsLostWhileTodayIsOpenIsNoticed() =
        test {
            val opened = open(phone)
            opened.until { it == Contact.UpToDate }
            val answered = clock.instant()
            phone.firestore.disableNetwork().await()
            val last = (opened.until { it is Contact.NotUpToDate }.contact as Contact.NotUpToDate).last
            assertTrue("$last", (last as LastContact.At).time <= answered)
            opened.close()
        }

    @Test
    fun theTimeIsClearedWithTheLocalCopyAlsoWhenTheAppIsEndedInTheMiddle() =
        test {
            val opened = open(phone)
            opened.until { it == Contact.UpToDate }
            assertEquals(setOf("Test"), phone.stored().keys)
            opened.close()
            Admin.setMember(session.householdId, session.uid, "removed")
            assertTrue(phone.writes.isRemoved(session))
            assertEquals(setOf("Test"), phone.stored().keys)

            phone.localCopy.clearIfAsked(phone.firestore, phone.saved)
            assertTrue("Firestore is in use", phone.localCopy.isToBeCleared)
            assertEquals(Remembered(), phone.contacts.observe(session.householdId).first())

            val again = phones.restart(phone)
            again.localCopy.clearIfAsked(again.firestore, again.saved)
            assertFalse(again.localCopy.isToBeCleared)
            again.firestore.disableNetwork().await()
            assertEquals(
                emptyList<Any>(),
                again
                    .dogs()
                    .observeDogs(session)
                    .first()
                    .value,
            )
        }

    @Test
    fun aCopyIsKeptWhenItsTimeCannotBeCleared() =
        test {
            val full =
                object : SavedContacts by phone.contacts {
                    override suspend fun clear() = throw IOException("No space left")
                }
            Admin.setMember(session.householdId, session.uid, "removed")
            assertTrue(phone.writes.isRemoved(session))
            val again = phones.restart(phone)
            val copy = LocalCopy(newFile("marker"), full)
            assertTrue(copy.clearOnNextStart())
            copy.clearIfAsked(again.firestore, again.saved)
            assertTrue(copy.isToBeCleared)
            again.firestore.disableNetwork().await()
            assertEquals(
                1,
                again
                    .dogs()
                    .observeDogs(session)
                    .first()
                    .value.size,
            )
        }

    @Test
    fun thePhoneTellsHowLongItHasBeenOnAndWhichStartItWas() {
        val time = PhoneTime(clock, InstrumentationRegistry.getInstrumentation().targetContext.contentResolver)
        val first = time.now()
        val next = time.now()
        assertNotNull(first.start)
        assertEquals(first.start, next.start)
        assertTrue(next.sinceStart > first.sinceStart)
        assertTrue(first.isOlderThan(next))
        val seen: Instant? = first.seenFrom(next)
        assertEquals(first.at, seen)
    }
}
