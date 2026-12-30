package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import logre.domain.contact.PageState
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PageStatesTest {
    private fun failsAfter(
        page: String,
        failure: Exception,
    ): Flow<String> =
        flow {
            emit(page)
            throw failure
        }

    @Test
    fun `only a page that hasn't been shown says that it loads`() =
        runTest {
            val pages = flowOf("new")
            assertEquals(listOf(PageState.Loading, PageState.Ready("new")), pages.asStates(before = null).toList())
            assertEquals(listOf<PageState<String>>(PageState.Ready("new")), pages.asStates(before = "old").toList())
        }

    @Test
    fun `each failure has its own page, also after something was shown`() =
        runTest {
            val states =
                mapOf(
                    NoConnectionException() to PageState.CannotStart,
                    AccessLostException() to PageState.AccessLost,
                    StorageException(IOException()) to PageState.NoStorage,
                )
            for ((failure, state) in states) {
                assertEquals(
                    listOf(PageState.Ready("page"), state),
                    failsAfter("page", failure).asStates(before = "old").toList(),
                )
            }
        }

    @Test
    fun `a failure that nobody has thought of is never hidden`() =
        runTest {
            val states = failsAfter("page", IllegalStateException("unknown")).asStates(before = null)
            assertEquals("unknown", assertFailsWith<IllegalStateException> { states.toList() }.message)
        }
}
