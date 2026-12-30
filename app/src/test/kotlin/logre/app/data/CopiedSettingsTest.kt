package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class FullStore(
    private val store: DataStore<Preferences>,
) : DataStore<Preferences> by store {
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        throw IOException("No space left")
}

private val NOTICES = stringPreferencesKey("closedNotices")

class CopiedSettingsTest {
    private val folder = createTempDirectory().toFile()
    private val file = folder.resolve("settings.preferences_pb")
    private val copyFile = folder.resolve("copy.preferences_pb")
    private val home =
        preferencesOf(
            stringPreferencesKey("uid") to "ann",
            stringPreferencesKey("householdId") to "home",
            stringPreferencesKey("timeZone") to "Europe/Oslo",
            longPreferencesKey("joinedAt") to 7L,
            longPreferencesKey("minAppVersion home") to 3L,
        )
    private var process: Job? = null

    /** DataStore allows one store per file, so the one from before is closed, like when Android ends the app. */
    private suspend fun TestScope.start(
        copy: (DataStore<Preferences>) -> DataStore<Preferences> = { it },
        settings: (DataStore<Preferences>) -> DataStore<Preferences> = { it },
    ): CopiedSettings {
        process?.cancelAndJoin()
        val job = Job(backgroundScope.coroutineContext.job).also { process = it }
        val scope = CoroutineScope(backgroundScope.coroutineContext + job)

        fun open(
            file: File,
            handler: ReplaceFileCorruptionHandler<Preferences>,
        ) = PreferenceDataStoreFactory.create(handler, scope = scope) { file }
        return CopiedSettings(copy(open(copyFile, ReplaceFileCorruptionHandler { emptyPreferences() }))) {
            settings(open(file, it))
        }
    }

    private suspend fun DataStore<Preferences>.save(preferences: Preferences) = updateData { preferences }

    private suspend fun CopiedSettings.damage() = assertFailsWith<DamagedSettings> { data.first() }

    private val damages =
        mapOf<String, (File) -> Unit>(
            "unreadable" to { it.writeText("not a file of settings") },
            "cut to nothing" to { it.writeBytes(ByteArray(0)) },
            "gone" to { check(it.delete()) },
        )

    @Test
    fun `damaged settings are never read as empty, and come back from the copy only when asked`() =
        runTest {
            for ((name, damage) in damages) {
                start().save(home)
                damage(file)
                val before = file.takeIf { it.exists() }?.readBytes()

                val settings = start()
                assertTrue(settings.damage().hasCopy, name)
                assertFailsWith<DamagedSettings>(name) { settings.edit { it[NOTICES] = "one" } }
                assertContentEquals(before, file.takeIf { it.exists() }?.readBytes(), name)
                assertTrue(start().damage().hasCopy, name)

                val repaired = start()
                repaired.repair()
                assertEquals(home, repaired.data.first(), name)
                assertEquals(home, start().data.first(), name)
            }
        }

    @Test
    fun `without a copy the phone is as new, but only when asked`() =
        runTest {
            start().save(home)
            file.writeText("not a file of settings")
            copyFile.writeText("nor is this")
            assertFalse(start().damage().hasCopy)
            val settings = start()
            assertFalse(settings.damage().hasCopy)
            settings.repair()
            assertEquals(emptyPreferences(), settings.data.first())
            settings.save(home)
            assertEquals(home, start().data.first())
        }

    @Test
    fun `a new phone is not damaged`() =
        runTest {
            val settings = start()
            assertEquals(emptyPreferences(), settings.data.first())
            settings.edit { it[longPreferencesKey("joining")] = 1 }
            file.delete()
            assertEquals(emptyPreferences(), start().data.first())
        }

    @Test
    fun `settings from before there was a copy get one when they are read`() =
        runTest {
            start().save(home)
            assertTrue(copyFile.delete())
            val reading = start().data.launchIn(backgroundScope)
            while (!copyFile.exists()) delay(1)
            reading.cancelAndJoin()
            file.writeText("not a file of settings")
            assertTrue(start().damage().hasCopy)
        }

    @Test
    fun `the copy follows a change, and a damaged copy is made anew`() =
        runTest {
            start().save(home)
            copyFile.writeText("not a file of settings")
            start().edit { it[NOTICES] = "one" }
            file.writeText("not a file of settings")
            val settings = start()
            settings.repair()
            assertEquals("one", settings.data.first()[NOTICES])
        }

    @Test
    fun `a copy that cannot be written stops nothing`() =
        runTest {
            val settings = start(copy = ::FullStore)
            settings.save(home)
            assertEquals(home, settings.data.first())
        }

    @Test
    fun `a copy that cannot be read is not the same as none`() =
        runTest {
            val unreadable =
                object : DataStore<Preferences> {
                    override val data = flow<Preferences> { throw IOException("Can't read") }

                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                        throw IOException("Can't read")
                }
            for (damage in damages.values) {
                damage(file)
                val settings = start(copy = { unreadable })
                assertFalse(assertFailsWith<IOException> { settings.data.first() } is DamagedSettings)
                assertFailsWith<IOException> { settings.repair() }
            }
        }

    @Test
    fun `a phone that is too full to repair says so and can try again`() =
        runTest {
            start().save(home)
            file.delete()
            val error = assertFailsWith<IOException> { start(settings = ::FullStore).repair() }
            assertFalse(error is DamagedSettings)
            file.writeText("not a file of settings")
            val settings = start()
            // DataStore writes the new file beside the old one, and can't when a folder is in the way.
            val inTheWay = folder.resolve("${file.name}.tmp").apply { mkdir() }
            assertFalse(assertFailsWith<IOException> { settings.repair() } is DamagedSettings)
            inTheWay.deleteRecursively()
            settings.repair()
            assertEquals(home, settings.data.first())
        }

    @Test
    fun `damage found while the app runs is told about, and what is in memory is not lost`() =
        runTest {
            val settings = start()
            settings.save(home)
            file.writeText("not a file of settings")
            assertTrue(assertFailsWith<DamagedSettings> { settings.edit { it[NOTICES] = "one" } }.hasCopy)
            settings.repair()
            settings.edit { it[NOTICES] = "one" }
            assertEquals("one", start().data.first()[NOTICES])
            assertIs<Long>(start().data.first()[longPreferencesKey("joinedAt")])
        }
}
