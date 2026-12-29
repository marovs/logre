package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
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
import logre.domain.contact.Remembered
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class StoredContactsTest {
    private val file: File = createTempDirectory().resolve("test.preferences_pb").toFile()
    private val moment = Moment(Instant.parse("2026-12-28T14:02:03.004005Z"), Duration.ofMillis(123_456), start = 7)
    private val later = moment - Duration.ofMinutes(-1)

    private fun TestScope.store() = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }

    private suspend fun StoredContacts.first(
        householdId: String = "home",
        until: (Map<String, Moment>) -> Boolean,
    ) = observe(householdId).first { until(it.contacts) }.contacts

    @Test
    fun `each household and dog has its own time`() =
        runTest {
            val contacts = StoredContacts(store())
            val noStart = moment.copy(start = null)
            assertEquals(emptyMap(), contacts.first { true })
            contacts.save("home", mapOf("ada" to moment, "" to noStart))
            assertEquals(mapOf("ada" to moment, "" to noStart), contacts.first { it.size == 2 })
            contacts.save("home", mapOf("bob" to later))
            assertEquals(mapOf("ada" to moment, "" to noStart, "bob" to later), contacts.first { it.size == 3 })
            assertEquals(emptyMap(), contacts.first("cabin") { true })
        }

    @Test
    fun `an older time never replaces a newer one, except after a new start of the phone`() =
        runTest {
            val contacts = StoredContacts(store(), backgroundScope)
            val restarted = Moment(moment.at - Duration.ofDays(1), Duration.ofSeconds(1), start = 8)
            contacts.save("home", mapOf("ada" to later))
            assertEquals(later, contacts.first { it.get("ada") != null }.get("ada"))
            contacts.save("home", mapOf("ada" to moment, "bob" to moment))
            assertEquals(later, contacts.first { it.get("bob") != null }.get("ada"))
            contacts.save("home", mapOf("ada" to restarted))
            assertEquals(restarted, contacts.first { it.get("ada") == restarted }.get("ada"))
        }

    @Test
    fun `clearing takes every household`() =
        runTest {
            val contacts = StoredContacts(store())
            for (home in listOf("home", "cabin")) {
                contacts.save(home, mapOf("ada" to moment))
                assertEquals(1, contacts.first(home) { it.isNotEmpty() }.size)
            }
            contacts.clear()
            for (home in listOf("home", "cabin")) assertEquals(emptyMap(), contacts.first(home) { true })
        }

    @Test
    fun `what cannot be read is remembered as lost, and leaves the other dogs alone`() =
        runTest {
            val store = store()
            val contacts = StoredContacts(store)
            contacts.save("home", mapOf("ada" to moment))
            assertEquals(
                Remembered(mapOf("ada" to moment)),
                contacts.observe("home").first { it.contacts.isNotEmpty() },
            )
            val key = stringPreferencesKey("contact home")
            store.edit { it[key] = checkNotNull(it[key]).dropLast(1) + ""","bob":{"at":"yesterday"}}""" }
            val left = Remembered(mapOf("ada" to moment), isIncomplete = true)
            assertEquals(left, contacts.observe("home").first { it.isIncomplete })
            contacts.save("home", mapOf("cleo" to moment))
            val more = left.copy(contacts = left.contacts + ("cleo" to moment))
            assertEquals(more, contacts.observe("home").first { it.contacts.size == 2 })
            store.edit { it[key] = "{" }
            assertEquals(Remembered(isIncomplete = true), contacts.observe("home").first { it.contacts.isEmpty() })
            contacts.clear()
            assertEquals(Remembered(), contacts.observe("home").first { !it.isIncomplete })
        }

    @Test
    fun `a file that cannot be read is not the same as none`() =
        runTest {
            file.writeText("not a file of settings")
            val store =
                PreferenceDataStoreFactory.create(
                    ReplaceFileCorruptionHandler { StoredContacts.lost() },
                    scope = backgroundScope,
                ) { file }
            assertEquals(Remembered(isIncomplete = true), StoredContacts(store).observe("home").first())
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
            assertEquals(Remembered(isIncomplete = true), contacts.observe("home").first())
        }
}
