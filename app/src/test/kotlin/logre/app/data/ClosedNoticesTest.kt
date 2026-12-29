package logre.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class ClosedNoticesTest {
    @Test
    fun `closed notices are remembered, and the oldest are forgotten first`() =
        runTest {
            val file = createTempDirectory().resolve("test.preferences_pb").toFile()
            val notices = SavedClosedNotices(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
            assertEquals(emptySet(), notices.observe().first())
            for (number in 1..100) notices.close("$number")
            notices.close("1")
            notices.close("101")
            assertEquals((3..100).map { "$it" }.toSet() + "1" + "101", notices.observe().first())
        }
}
