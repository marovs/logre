package logre.app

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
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

    private val clock = Clock.systemUTC()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    @Test
    fun aFirstStartWhereTheServerComesBackLaterFoundsOneHousehold() =
        test {
            val port = ServerSocket(0).use { it.localPort }
            val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val settings = newSettings()

            suspend fun start() = runCatching { FirestoreSessions(phone.auth, phone.firestore, settings, clock).open() }

            assertTrue(start().exceptionOrNull() is NoConnectionException)
            val saved = settings.data.first()
            assertEquals(3, saved.asMap().size)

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
            val first = FirestoreSessions(phone.auth, phone.firestore, settings, clock).open()
            settings.edit { it.remove(booleanPreferencesKey("founded")) }

            val sessions = FirestoreSessions(phone.auth, phone.firestore, settings, clock)
            val again = List(3) { async { sessions.open() } }.awaitAll()
            assertEquals(List(3) { first }, again)
            assertEquals(1, Admin.countHouseholdsFoundedBy(phone.uid))
        }

    @Test
    fun leavingTheScreenWhileTheServerIsSlowDoesNotFoundAgain() =
        test {
            val port = ServerSocket(0).use { it.localPort }
            val phone = phones.create(firestorePort = port).also { it.auth.signInAnonymously().await() }
            val foundings = CountingClock()
            val sessions = FirestoreSessions(phone.auth, phone.firestore, newSettings(), foundings)

            Relay(port, Backend.FIRESTORE_PORT, held = true).use { relay ->
                val left = launch(Dispatchers.IO) { sessions.open() }
                assertTrue(relay.reached.await(10, TimeUnit.SECONDS))
                left.cancelAndJoin()
                val next = async { sessions.open() }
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
        val port = ServerSocket(0).use { it.localPort }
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
                runCatching { sessions.open() }
            }
        assertEquals(0, stored.count)
        return session to householdId
    }

    @Test
    fun aHouseholdThatBelongsToSomebodyElseIsLostAccess() =
        test {
            val ann = phones.start()
            val theirs = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).open()
            val ben = phones.start()
            val settings = newSettings()
            settings.saveIds(ben, theirs.householdId)

            val sessions = FirestoreSessions(ben.auth, ben.firestore, settings, clock)
            val error = runCatching { sessions.open() }.exceptionOrNull()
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
            sessions.open()
            val saved = settings.data.first()
            phone.auth.signOut()

            val error = runCatching { sessions.open() }.exceptionOrNull()
            assertTrue(error is AccessLostException)
            assertNull(phone.auth.currentUser)
            assertEquals(saved, settings.data.first())
        }
}
