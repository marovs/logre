package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import logre.domain.contact.Moment
import logre.domain.food.CameLate
import logre.domain.food.KnownChanges
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class StoredChangesTest {
    private val came = Instant.parse("2026-12-28T14:02:03.004Z")
    private val known = KnownChanges(setOf("a@1", "b@2"), inUse = 3_470)
    private val late =
        KnownChanges(
            known.ids + "c@3" + "d@4",
            inUse = null,
            CameLate(
                mapOf("c@3" to came, "d@4" to came.plusNanos(1_000)),
                mapOf(came to 3_470, came.plusSeconds(90) to null),
            ),
        )

    private class Disk(
        private val settings: DataStore<Preferences>,
    ) : DataStore<Preferences> by settings {
        var isFull = false

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            if (isFull) throw IOException("No space left") else settings.updateData(transform)
    }

    private fun TestScope.disk(): Disk {
        val file = createTempDirectory().resolve("test.preferences_pb").toFile()
        return Disk(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
    }

    private fun TestScope.changes(disk: DataStore<Preferences>) = StoredChanges(disk, backgroundScope)

    private suspend fun TestScope.afterRestart(
        disk: Disk,
        householdId: String = "home",
        dogId: String = "ada",
    ) = changes(disk).observe(householdId, dogId).first()

    @Test
    fun `each dog in each household has its own, and all of it is there after a restart`() =
        runTest {
            val disk = disk()
            assertNull(afterRestart(disk))
            val changes = changes(disk)
            changes.save("home", "ada", known)
            changes.save("home", "bob", late)
            changes.save("cabin", "ada", KnownChanges(emptySet(), null))
            runCurrent()
            assertEquals(known, afterRestart(disk))
            assertEquals(late, afterRestart(disk, dogId = "bob"))
            assertEquals(KnownChanges(emptySet(), null), afterRestart(disk, "cabin"))
            assertNull(afterRestart(disk, "cabin", "bob"))
        }

    @Test
    fun `what a full phone cannot save counts while the app runs, and is saved with the next`() =
        runTest {
            val disk = disk()
            val changes = changes(disk)
            changes.save("home", "ada", known)
            runCurrent()
            disk.isFull = true
            changes.save("home", "ada", late)
            runCurrent()
            assertEquals(late, changes.observe("home", "ada").first())
            assertEquals(known, afterRestart(disk))
            disk.isFull = false
            val more = late.copy(ids = late.ids + "e@5")
            changes.save("home", "ada", more)
            runCurrent()
            assertEquals(more, afterRestart(disk))
        }

    @Test
    fun `what cannot be read is the same as nothing known, and leaves the other dogs alone`() =
        runTest {
            val disk = disk()
            val changes = changes(disk)
            changes.save("home", "ada", known)
            changes.save("home", "bob", known)
            runCurrent()
            for (damaged in listOf("{", "{}", """{"ids":["a"],"cameLate":{"a":"yesterday"},"inUseBefore":{}}""")) {
                disk.edit { it[stringPreferencesKey("changes home ada")] = damaged }
                assertNull(afterRestart(disk), damaged)
                assertEquals(known, afterRestart(disk, dogId = "bob"))
            }
            val unreadable =
                object : DataStore<Preferences> by disk {
                    override val data = flow<Preferences> { throw IOException("Can't read") }
                }
            assertNull(changes(unreadable).observe("home", "ada").first())
        }

    /** Otherwise all that comes back with a new copy of the household would be taken for old news. */
    @Test
    fun `it is cleared with the times of last contact, and neither spoils the other`() =
        runTest {
            val disk = disk()
            val contacts = StoredContacts(disk, backgroundScope)
            val moment = Moment(came, Duration.ofSeconds(5), start = 7)
            contacts.save("home", mapOf("ada" to moment))
            changes(disk).save("home", "ada", late)
            runCurrent()
            assertEquals(late, afterRestart(disk))
            assertEquals(mapOf("ada" to moment), contacts.observe("home").first().contacts)
            contacts.clear()
            assertNull(afterRestart(disk))
        }
}
