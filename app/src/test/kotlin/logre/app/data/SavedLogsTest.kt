package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLog.State
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The list on a phone that is full, also for a while. */
@RunWith(AndroidJUnit4::class)
class SavedLogsTest {
    private val at = Instant.parse("2026-12-28T17:02:00Z")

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

    private fun meal(slot: String): UnsavedLog {
        val write =
            NotedWrite(
                "households/home/dogs/dog/meals/2026-12-28_$slot",
                NotedWrite.Kind.PART,
                mapOf(listOf("entries", "ann") to mapOf("by" to "ann"), listOf("updatedAt") to at),
            )
        return UnsavedLog(slot, "ann", "home", at, ZoneOffset.UTC, listOf(write))
    }

    private suspend fun SavedLogs.states() = now()?.logs?.associate { it.id to it.state }

    @Test
    fun `logs that could not be written are told about, and written with the next one`() =
        runTest {
            val disk = disk()
            val saved = SavedLogs(disk)
            disk.isFull = true
            saved.keepUnwritten(meal("a"))
            saved.keepUnwritten(meal("b"))
            assertEquals(mapOf("a" to State.LOST, "b" to State.LOST), saved.states())
            assertEquals(emptyMap(), SavedLogs(disk).states())
            disk.isFull = false
            saved.change { it.noted(meal("c")) }
            val all = mapOf("a" to State.LOST, "b" to State.LOST, "c" to State.SENT)
            assertEquals(all, saved.states())
            assertEquals(all, SavedLogs(disk).states())
        }

    @Test
    fun `a log that could not be written stays until it is removed or sent, and does not come back`() =
        runTest {
            val disk = disk()
            val saved = SavedLogs(disk)
            saved.keepUnwritten(meal("a"))
            saved.keepUnwritten(meal("b"))
            disk.isFull = true
            assertFailsWith<IOException> { saved.change { it.without("a") } }
            assertEquals(setOf("a", "b"), saved.states()?.keys)
            disk.isFull = false
            saved.change { it.without("a") }
            assertEquals(mapOf("b" to State.LOST), saved.states())
            saved.change { it.again("b", at) }
            assertEquals(mapOf("b" to State.AGAIN), saved.states())
            saved.change { it.without("b") }
            assertEquals(emptyMap(), saved.states())
        }
}
