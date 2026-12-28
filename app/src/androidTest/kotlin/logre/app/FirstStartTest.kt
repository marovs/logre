package logre.app

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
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
import kotlin.time.Duration.Companion.seconds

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
