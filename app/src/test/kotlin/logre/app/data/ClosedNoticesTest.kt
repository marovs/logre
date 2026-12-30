package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class ClosedNoticesTest {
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

    private suspend fun Disk.afterRestart() = SavedClosedNotices(this).observe().first()

    @Test
    fun `closed notices are remembered, and the oldest are forgotten first`() =
        runTest {
            val disk = disk()
            assertEquals(emptySet(), disk.afterRestart())
            val notices = SavedClosedNotices(disk)
            for (number in 1..100) notices.close("$number")
            notices.close("1")
            notices.close("101")
            assertEquals((3..100).map { "$it" }.toSet() + "1" + "101", disk.afterRestart())
        }

    @Test
    fun `a notice closed on a full phone stays closed while the app runs, and is saved with the next one`() =
        runTest {
            val disk = disk()
            val notices = SavedClosedNotices(disk)
            notices.close("saved")
            disk.isFull = true
            notices.close("a")
            assertEquals(setOf("saved", "a"), notices.observe().first())
            assertEquals(setOf("saved"), disk.afterRestart())
            disk.isFull = false
            notices.close("b")
            assertEquals(setOf("saved", "a", "b"), notices.observe().first())
            assertEquals(setOf("saved", "a", "b"), disk.afterRestart())
        }
}
