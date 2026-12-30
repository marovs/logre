package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ObservedTest {
    private val read = Observed(listOf("a"), sent = true, current = true, incomplete = false)

    private fun failing(error: Exception): Flow<Observed<List<String>>> =
        flow {
            emit(read)
            throw error
        }

    @Test
    fun `nothing is said until something is read, and the page isn't held back`() =
        runTest {
            val first = emptyFlow<Observed<List<String>>>().unreadAtFirst().toList().single()
            assertEquals(Observed(null, sent = true, current = false, incomplete = false), first)
        }

    @Test
    fun `whatever the server says about one read, it can't be read, and nothing is said about the household`() =
        runTest {
            for (error in listOf(AccessLostException(), NoConnectionException())) {
                val unreadable = Observed(null, sent = true, current = true, incomplete = true)
                assertEquals(listOf(read, unreadable), failing(error).unreadIfItFails().toList())
            }
        }

    @Test
    fun `a mistake in the app is never taken for the server`() =
        runTest {
            assertFailsWith<IllegalStateException> { failing(IllegalStateException()).unreadIfItFails().toList() }
        }
}
