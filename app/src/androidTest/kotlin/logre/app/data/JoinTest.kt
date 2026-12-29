package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Backend
import logre.app.FullDisk
import logre.app.Phone
import logre.app.Phones
import logre.app.Relay
import logre.app.deadPort
import logre.app.newSettings
import logre.app.start.StartStep
import logre.app.start.StartViewModel
import logre.domain.household.InviteCode
import logre.domain.household.JoinProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/** Ann has a household. Others try to get in. */
@RunWith(AndroidJUnit4::class)
class JoinTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private lateinit var ann: Phone
    private lateinit var home: Session

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    @Before
    fun setUp() =
        test {
            ann = phones.start()
            home = ann.sessions().found("Ann")
        }

    private fun Phone.sessions(settings: DataStore<Preferences> = newSettings()) =
        FirestoreSessions(auth, firestore, settings, clock)

    private suspend fun invite(by: Phone = ann) =
        FirestoreMemberRepository(by.firestore, clock).invite(home.copy(uid = by.uid)).code

    private suspend fun members(): List<Member> =
        FirestoreMemberRepository(ann.firestore, clock).observe(home).first { it.current && it.sent }.value

    private suspend fun isUnused(code: InviteCode): Boolean {
        val invite = ann.firestore.collection("invites").document(code.secret)
        return ann.firestore
            .runTransaction { it.get(invite) }
            .await()
            .getString("usedBy") == null
    }

    private suspend fun problemOf(block: suspend () -> Session): JoinProblem? =
        (runCatching { block() }.exceptionOrNull() as? JoinException)?.problem

    @Test
    fun someoneWithAnInviteGetsTheSameHouseholdAndKeepsItAfterARestart() =
        test {
            val bo = phones.start()
            val settings = newSettings()
            val joined = bo.sessions(settings).join(invite(), "Bo")
            assertEquals(home.copy(uid = bo.uid), joined)
            assertEquals(setOf("Ann", "Bo"), members().map { it.name }.toSet())

            assertEquals(joined, bo.sessions(settings).open())
            assertEquals(0, Admin.countHouseholdsFoundedBy(bo.uid))
        }

    @Test
    fun aCodeThatDoesNotWorkIsExplained() =
        test {
            val bo = phones.start()
            val eve = phones.start()
            val sessions = eve.sessions()
            assertEquals(JoinProblem.WRONG_CODE, problemOf { sessions.join(InviteCode.new(), "Eve") })

            val used = invite()
            bo.sessions().join(used, "Bo")
            assertEquals(JoinProblem.USED, problemOf { sessions.join(used, "Eve") })

            val expired = InviteCode.new()
            Admin.setInvite(expired, home.householdId, ann.uid, Instant.now().minusSeconds(60))
            assertEquals(JoinProblem.EXPIRED, problemOf { sessions.join(expired, "Eve") })

            val byRemoved = invite(by = bo)
            FirestoreMemberRepository(ann.firestore, clock).remove(home, bo.uid)
            assertEquals(JoinProblem.NOT_VALID, problemOf { sessions.join(byRemoved, "Eve") })

            assertEquals(2, members().size)
            assertEquals(eve.uid, sessions.join(invite(), "Eve").uid)
        }

    @Test
    fun anInviteFromBeforeItsMakerWasRemovedStaysClosedWhenTheyComeBack() =
        test {
            val bo = phones.start()
            val eve = phones.start()
            bo.sessions().join(invite(), "Bo")
            val old = invite(by = bo)
            FirestoreMemberRepository(ann.firestore, clock).remove(home, bo.uid)
            bo.sessions().join(invite(), "Bo")
            assertEquals(JoinProblem.NOT_VALID, problemOf { eve.sessions().join(old, "Eve") })
            assertEquals(home.householdId, eve.sessions().join(invite(by = bo), "Eve").householdId)
        }

    @Test
    fun ofTwoPhonesRacingForOneInviteExactlyOneGetsIn() =
        test {
            val code = invite()
            val racers = List(2) { phones.start() }
            val results =
                racers
                    .map {
                        async(
                            Dispatchers.IO,
                        ) { runCatching { it.sessions().join(code, "New") } }
                    }.awaitAll()
            assertEquals(1, results.count { it.isSuccess })
            val loser = results.single { it.isFailure }.exceptionOrNull()
            assertEquals(JoinProblem.USED, (loser as JoinException).problem)
            assertEquals(2, members().size)
        }

    @Test
    fun aJoinWhoseAnswerIsLostGoesThroughOnce() =
        test {
            val code = invite()
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            Relay(port, Backend.FIRESTORE_PORT, losesAnswerToJoin = true).use { relay ->
                val sessions = bo.sessions()
                var attempt = runCatching { sessions.join(code, "Bo") }
                if (attempt.isFailure) attempt = runCatching { sessions.join(code, "Bo") }
                assertEquals(home.householdId, attempt.getOrThrow().householdId)
                assertTrue(relay.answersLost.get() > 0)
            }
            assertEquals(2, members().size)
        }

    @Test
    fun aPhoneThatNeverSavedThatItGotInFindsOutWithTheSameCodeOrANewOne() =
        test {
            val bo = phones.start()
            val code = invite()
            val joined = bo.sessions().join(code, "Bo")
            assertEquals(joined, bo.sessions().join(code, "Bo"))
            val another = invite()
            assertEquals(joined, bo.sessions().join(another, "Bo"))
            assertTrue(isUnused(another))
            assertEquals(2, members().size)
        }

    @Test
    fun aPhoneInAnotherHouseholdIsRefusedAndTheInviteCanStillBeUsed() =
        test {
            val bo = phones.start()
            val sessions = bo.sessions()
            val own = sessions.found("Bo")
            val code = invite()
            assertEquals(JoinProblem.HAS_HOUSEHOLD, problemOf { sessions.join(code, "Bo") })
            assertEquals(own, sessions.open())
            assertTrue(isUnused(code))
            assertEquals(1, members().size)
        }

    @Test
    fun aMemberWhoTriesAnInviteToTheirOwnHouseholdDoesNotSpendIt() =
        test {
            val settings = newSettings()
            val bo = phones.start()
            val joined = bo.sessions(settings).join(invite(), "Bo")
            val code = invite()
            assertEquals(joined, bo.sessions(settings).join(code, "Bo"))
            assertTrue(isUnused(code))
        }

    /** The founding outlives its screen, and must not take the phone out of the household it joins. */
    @Test
    fun aFoundingThatWasGivenUpDoesNotReplaceTheHouseholdThatWasJoined() =
        test {
            val code = invite()
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val settings = newSettings()
            val sessions = bo.sessions(settings)
            Relay(port, Backend.FIRESTORE_PORT, held = true).use { relay ->
                val founding = launch(Dispatchers.IO) { sessions.found("Bo") }
                assertTrue(relay.reached.await(10, TimeUnit.SECONDS))
                founding.cancelAndJoin()
                val joining = async(Dispatchers.IO) { sessions.join(code, "Bo") }
                relay.release()
                assertEquals(home.householdId, joining.await().householdId)
            }
            assertEquals(home.householdId, sessions.open().householdId)
            assertEquals(home.householdId, bo.sessions(settings).open().householdId)
            assertFalse(isUnused(code))
        }

    /** The app is stopped after the server has stored the household, and is opened again with nothing on the screen. */
    @Test
    fun aFoundingThatReachedTheServerAfterItWasGivenUpIsNotTakenIntoUse() =
        test {
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val settings = newSettings()
            Relay(port, Backend.FIRESTORE_PORT, held = true).use { relay ->
                val founding = launch(Dispatchers.IO) { bo.sessions(settings).found("Bo") }
                assertTrue(relay.reached.await(10, TimeUnit.SECONDS))
                founding.cancelAndJoin()
                relay.release()
                while (Admin.countHouseholdsFoundedBy(bo.uid) == 0) delay(100)

                val sessions = bo.sessions(settings)
                val viewModel = withContext(Dispatchers.Main) { StartViewModel(sessions, SavedStateHandle()) }
                assertEquals(StartStep.FOUND, viewModel.step.first { it != null })
                delay(1.seconds)
                assertFalse(viewModel.isWorking.value)
                assertEquals(SavedHousehold.Unfinished("Bo"), sessions.saved.first())
                assertEquals(home.householdId, sessions.join(invite(), "Bo").householdId)
            }
        }

    @Test
    fun aJoinDuringAFoundingNeverReturnsTheFoundedHousehold() =
        test {
            val code = invite()
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val sessions = bo.sessions()
            Relay(port, Backend.FIRESTORE_PORT, held = true).use { relay ->
                val founding = async(Dispatchers.IO) { runCatching { sessions.found("Bo") } }
                assertTrue(relay.reached.await(10, TimeUnit.SECONDS))
                val joining = async(Dispatchers.IO) { runCatching { sessions.join(code, "Bo") } }
                relay.release()
                val founded = founding.await().getOrNull()
                val joined = joining.await().getOrNull()
                assertEquals("Exactly one of them wins", 1, listOfNotNull(founded, joined).size)
                assertEquals(founded ?: joined, sessions.open())
                if (joined != null) assertEquals(home.householdId, joined.householdId)
                assertEquals(joined == null, isUnused(code))
            }
        }

    @Test
    fun foundingAfterJoiningIsRefused() =
        test {
            val sessions = phones.start().sessions()
            val joined = sessions.join(invite(), "Bo")
            assertEquals(JoinProblem.HAS_HOUSEHOLD, problemOf { sessions.found("Bo") })
            assertEquals(joined, sessions.open())
        }

    @Test
    fun anUnfinishedHouseholdIsNotFinishedByItselfAfterTryingToJoin() =
        test {
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val sessions = bo.sessions()
            val founding = launch(Dispatchers.IO) { sessions.found("Bo") }
            assertEquals(SavedHousehold.Unfinished("Bo"), sessions.saved.first { it != SavedHousehold.None })
            founding.cancelAndJoin()
            Relay(port, Backend.FIRESTORE_PORT).use {
                var problem = problemOf { sessions.join(InviteCode.new(), "Bo") }
                if (problem == null) problem = problemOf { sessions.join(InviteCode.new(), "Bo") }
                assertEquals(JoinProblem.WRONG_CODE, problem)
            }
            assertEquals(SavedHousehold.None, sessions.saved.first())
        }

    @Test
    fun aPhoneThatLostItsIdentityComesBackInAsSomeoneNew() =
        test {
            val bo = phones.start()
            val sessions = bo.sessions()
            val before = sessions.join(invite(), "Bo")
            bo.auth.signOut()
            assertTrue(runCatching { sessions.open() }.exceptionOrNull() is AccessLostException)

            val after = sessions.join(invite(), "Bo")
            assertEquals(before.householdId, after.householdId)
            assertNotEquals(before.uid, after.uid)
            assertEquals(after, sessions.open())
        }

    @Test
    fun aRemovedPhoneComesBackInAndCanAlsoJoinAnotherHousehold() =
        test {
            val bo = phones.start()
            val sessions = bo.sessions()
            val before = sessions.join(invite(), "Bo")
            val firstTime = sessions.saved.first() as SavedHousehold.Present
            FirestoreMemberRepository(ann.firestore, clock).remove(home, bo.uid)
            assertEquals(before, sessions.join(invite(), "Bobby"))
            assertNotEquals(firstTime, sessions.saved.first())
            assertEquals(listOf("Ann", "Bobby"), members().filter { it.isActive }.map { it.name }.sorted())

            FirestoreMemberRepository(ann.firestore, clock).remove(home, bo.uid)
            val eve = phones.start()
            val other = eve.sessions().found("Eve")
            val code = FirestoreMemberRepository(eve.firestore, clock).invite(other).code
            assertEquals(other.householdId, sessions.join(code, "Bo").householdId)
        }

    @Test
    fun aFullPhoneDoesNotSpendTheInvite() =
        test {
            val code = invite()
            val sessions = phones.start().sessions(FullDisk(newSettings()))
            assertTrue(runCatching { sessions.join(code, "Bo") }.exceptionOrNull() is StorageException)
            assertTrue(isUnused(code))
        }

    @Test
    fun withoutAConnectionJoiningFailsAndNothingWaitsInAQueue() =
        test {
            val code = invite()
            val port = deadPort()
            val bo = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val failure = runCatching { bo.sessions().join(code, "Bo") }.exceptionOrNull()
            assertTrue(failure is NoConnectionException)
            assertNull(failure?.cause)
            assertTrue(isUnused(code))
        }

    @Test
    fun theCodeNeverReachesTheLog() =
        test {
            val bo = phones.start()
            val eve = phones.start()
            val code = invite()
            val expired = InviteCode.new()
            Admin.setInvite(expired, home.householdId, ann.uid, Instant.now().minusSeconds(60))
            bo.sessions().join(code, "Bo")
            members()
            for (refused in listOf(code, expired)) problemOf { eve.sessions().join(refused, "Eve") }

            val log = ProcessBuilder("logcat", "-d", "--pid", "${android.os.Process.myPid()}").start()
            val lines = log.inputStream.use { it.reader().readText() }
            assertTrue("The log is empty", lines.length > 100)
            for (secret in listOf(code, expired)) assertFalse(secret.secret in lines || secret.grouped in lines)
        }
}
