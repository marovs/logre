package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Backend
import logre.app.FullDisk
import logre.app.Phone
import logre.app.Phones
import logre.app.Relay
import logre.app.deadPort
import logre.app.newSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** A founding asks for the time once. */
private class CountingClock : Clock() {
    val count = AtomicInteger()

    override fun instant(): Instant {
        count.incrementAndGet()
        return Instant.now()
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId) = this
}

@RunWith(AndroidJUnit4::class)
class FirstStartTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    @Test
    fun aFirstStartWhereTheServerComesBackLaterFoundsOneHousehold() =
        test {
            val port = deadPort()
            val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val settings = newSettings()

            suspend fun start() =
                runCatching { FirestoreSessions(phone.auth, phone.firestore, settings, clock).found("Ann") }

            assertTrue(start().exceptionOrNull() is NoConnectionException)
            val saved = settings.data.first()
            assertEquals(4, saved.asMap().size)

            Relay(port, Backend.FIRESTORE_PORT).use {
                var attempt = start()
                repeat(2) { if (attempt.isFailure) attempt = start() }
                val session = attempt.getOrThrow()
                phone.firestore.waitForPendingWrites().await()
                assertTrue(session.householdId in saved.asMap().values)
            }
            assertEquals(1, Admin.countHouseholdsFoundedBy(phone.uid))
        }

    @Test
    fun startingAgainAfterBeingInterruptedKeepsTheSameHousehold() =
        test {
            val phone = phones.start()
            val settings = newSettings()
            val first = FirestoreSessions(phone.auth, phone.firestore, settings, clock).found("Ann")
            settings.edit { it.remove(booleanPreferencesKey("founded")) }

            val sessions = FirestoreSessions(phone.auth, phone.firestore, settings, clock)
            val again = List(3) { async { sessions.found("Ann") } }.awaitAll()
            assertEquals(List(3) { first }, again)
            assertEquals(1, Admin.countHouseholdsFoundedBy(phone.uid))
        }

    @Test
    fun finishingUnderAnotherNameUsesTheNewName() =
        test {
            val phone = phones.start()
            val settings = newSettings()
            val first = FirestoreSessions(phone.auth, phone.firestore, settings, clock).found("Ann")
            settings.edit { it.remove(booleanPreferencesKey("founded")) }

            assertEquals(first, FirestoreSessions(phone.auth, phone.firestore, settings, clock).found("Anna"))
            val members = FirestoreMemberRepository(phone.firestore, clock).observe(first).first { it.current }
            assertEquals("Anna", members.value.single().name)
        }

    @Test
    fun leavingTheScreenWhileTheServerIsSlowDoesNotFoundAgain() =
        test {
            val port = deadPort()
            val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val foundings = CountingClock()
            val sessions = FirestoreSessions(phone.auth, phone.firestore, newSettings(), foundings)

            Relay(port, Backend.FIRESTORE_PORT, held = true).use { relay ->
                val left = launch(Dispatchers.IO) { sessions.found("Ann") }
                assertTrue(relay.reached.await(10, TimeUnit.SECONDS))
                left.cancelAndJoin()
                val next = async { sessions.found("Ann") }
                delay(1.seconds)
                relay.release()
                assertEquals(next.await(), sessions.open())
            }
            assertEquals(1, foundings.count.get())
            assertEquals(1, Admin.countHouseholdsFoundedBy(phone.uid))
        }

    @Test
    fun aFoundingLeftBehindByAStoppedAppIsNotLostAccess() =
        test {
            val (session, saved) = foundWhileTheMemberBecomes("active")
            assertEquals(saved, session.getOrThrow().householdId)
        }

    @Test
    fun aMemberWhoWasRemovedMeanwhileHasLostAccess() =
        test {
            val (session, _) = foundWhileTheMemberBecomes("removed")
            assertTrue(session.exceptionOrNull() is AccessLostException)
        }

    /** The server refuses the founding, because the household was stored after the app looked for it. */
    private suspend fun foundWhileTheMemberBecomes(status: String): Pair<Result<Session>, String> {
        val port = deadPort()
        val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
        val settings = newSettings()
        val householdId = UUID.randomUUID().toString()
        settings.saveIds(phone, householdId)
        val sessions = FirestoreSessions(phone.auth, phone.firestore, settings, clock)
        val stored = CountDownLatch(1)

        val beforeFounding = {
            Admin.setHousehold(householdId, phone.uid)
            Admin.setMember(householdId, phone.uid, status)
            stored.countDown()
        }
        val session =
            Relay(port, Backend.FIRESTORE_PORT, beforeFounding = beforeFounding).use {
                runCatching { sessions.found("Ann") }
            }
        assertEquals(0, stored.count)
        return session to householdId
    }

    @Test
    fun aHouseholdThatBelongsToSomebodyElseIsLostAccess() =
        test {
            val ann = phones.start()
            val theirs = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Ann")
            val ben = phones.start()
            val settings = newSettings()
            settings.saveIds(ben, theirs.householdId)

            val sessions = FirestoreSessions(ben.auth, ben.firestore, settings, clock)
            val error = runCatching { sessions.found("Ben") }.exceptionOrNull()
            assertTrue(error is AccessLostException)
            assertNull(settings.data.first()[booleanPreferencesKey("founded")])
        }

    private suspend fun DataStore<Preferences>.saveIds(
        phone: Phone,
        householdId: String,
    ) = edit {
        it[stringPreferencesKey("uid")] = phone.uid
        it[stringPreferencesKey("householdId")] = householdId
        it[stringPreferencesKey("timeZone")] = "Europe/Oslo"
    }

    @Test
    fun aPhoneThatLostItsIdentityDoesNotStartOver() =
        test {
            val phone = phones.start()
            val settings = newSettings()
            val sessions = FirestoreSessions(phone.auth, phone.firestore, settings, clock)
            sessions.found("Ann")
            val saved = settings.data.first()
            phone.auth.signOut()

            val error = runCatching { sessions.open() }.exceptionOrNull()
            assertTrue(error is AccessLostException)
            assertNull(phone.auth.currentUser)
            assertEquals(saved, settings.data.first())
        }

    @Test
    fun anIdentityLostBeforeTheFirstStartWasFinishedStartsOver() =
        test {
            val phone = phones.start()
            val settings = newSettings()
            settings.saveIds(phone, UUID.randomUUID().toString())
            val before = phone.uid
            phone.auth.signOut()

            val sessions = FirestoreSessions(phone.auth, phone.firestore, settings, clock)
            val session = sessions.found("Ann")
            assertNotEquals(before, session.uid)
            assertEquals(session, sessions.open())
            assertEquals(1, Admin.countHouseholdsFoundedBy(session.uid))
        }

    @Test
    fun aFullPhoneIsNotLostAccess() =
        test {
            val phone = phones.start()
            val sessions = FirestoreSessions(phone.auth, phone.firestore, FullDisk(newSettings()), clock)
            assertTrue(runCatching { sessions.found("Ann") }.exceptionOrNull() is StorageException)
            assertEquals(0, Admin.countHouseholdsFoundedBy(phone.uid))
        }

    @Test
    fun aFailureInTheRelayFailsOnlyItsOwnTest() =
        test {
            val port = deadPort()
            val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val relay = Relay(port, Backend.FIRESTORE_PORT, beforeFounding = { throw AssertionError("expected") })
            FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Ann")
            val error = runCatching { relay.close() }.exceptionOrNull()
            assertEquals("expected", error?.message)
        }
}
