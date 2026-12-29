package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import logre.domain.contact.Moment
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class StoredContactsTest {
    private val file: File = createTempDirectory().resolve("test.preferences_pb").toFile()
    private val moment = Moment(Instant.parse("2026-12-28T14:02:03.004005Z"), Duration.ofMillis(123_456), start = 7)
    private val later = moment - Duration.ofMinutes(-1)

    private fun TestScope.store() = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }

    private suspend fun StoredContacts.first(
        householdId: String = "home",
        until: (Map<String, Moment>?) -> Boolean,
    ) = observe(householdId).first(until)

    @Test
    fun `each household and dog has its own time`() =
        runTest {
            val contacts = StoredContacts(store())
            val noStart = moment.copy(start = null)
            assertEquals(emptyMap(), contacts.first { true })
            contacts.save("home", mapOf("ada" to moment, "" to noStart))
            assertEquals(mapOf("ada" to moment, "" to noStart), contacts.first { it?.size == 2 })
            contacts.save("home", mapOf("bob" to later))
            assertEquals(mapOf("ada" to moment, "" to noStart, "bob" to later), contacts.first { it?.size == 3 })
            assertEquals(emptyMap(), contacts.first("cabin") { true })
        }

    @Test
    fun `an older time never replaces a newer one, except after a new start of the phone`() =
        runTest {
            val contacts = StoredContacts(store(), backgroundScope)
            val restarted = Moment(moment.at - Duration.ofDays(1), Duration.ofSeconds(1), start = 8)
            contacts.save("home", mapOf("ada" to later))
            assertEquals(later, contacts.first { it?.get("ada") != null }?.get("ada"))
            contacts.save("home", mapOf("ada" to moment, "bob" to moment))
            assertEquals(later, contacts.first { it?.get("bob") != null }?.get("ada"))
            contacts.save("home", mapOf("ada" to restarted))
            assertEquals(restarted, contacts.first { it?.get("ada") == restarted }?.get("ada"))
        }

    @Test
    fun `clearing takes every household`() =
        runTest {
            val contacts = StoredContacts(store())
            for (home in listOf("home", "cabin")) {
                contacts.save(home, mapOf("ada" to moment))
                assertEquals(1, contacts.first(home) { !it.isNullOrEmpty() }?.size)
            }
            contacts.clear()
            for (home in listOf("home", "cabin")) assertEquals(emptyMap(), contacts.first(home) { true })
        }

    @Test
    fun `what cannot be understood is left out`() =
        runTest {
            val store = store()
            store.edit { it[stringPreferencesKey("contact home")] = """{"ada":{"at":"yesterday"}}""" }
            val contacts = StoredContacts(store)
            assertEquals(emptyMap(), contacts.first { true })
            contacts.save("home", mapOf("ada" to moment))
            assertEquals(mapOf("ada" to moment), contacts.first { !it.isNullOrEmpty() })
        }

    @Test
    fun `a phone that cannot read or save neither stops nor guesses`() =
        runTest {
            val broken =
                object : DataStore<Preferences> {
                    override val data = flow<Preferences> { throw IOException("Can't read") }

                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                        throw IOException("No space left")
                }
            val contacts = StoredContacts(broken, backgroundScope)
            contacts.save("home", mapOf("ada" to moment))
            testScheduler.runCurrent()
            assertNull(contacts.first { true })
        }
}
