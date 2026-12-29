package logre.app.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SharedRunTest {
    private val answer = CompletableDeferred<String>()
    private var runs = 0

    /** Finds out what was asked for, and waits with the answer only when that is "slow". */
    private fun TestScope.shared() =
        SharedRun<String, String>(backgroundScope + SupervisorJob()) { request ->
            runs++
            if (request == "slow") answer.await() else request
        }

    private suspend fun SharedRun<String, String>.start() = join("slow")

    @Test
    fun `a caller that goes away leaves the run for the next one`() =
        runTest {
            val shared = shared()
            val left = launch { shared.start() }
            runCurrent()
            left.cancelAndJoin()

            val next = async { shared.start() }
            runCurrent()
            answer.complete("done")
            assertEquals("done", next.await())
            assertEquals(1, runs)
        }

    @Test
    fun `a caller that waited too long joins the same run when it tries again`() =
        runTest {
            val shared = shared()
            assertNull(withTimeoutOrNull(5.seconds) { shared.start() })

            val again = async { shared.start() }
            runCurrent()
            answer.complete("done")
            assertEquals("done", again.await())
            assertEquals(1, runs)
        }

    @Test
    fun `a failed run is reported to everyone who waits and can be started again`() =
        runTest {
            val shared = shared()
            val waiting = List(2) { async { runCatching { shared.start() }.exceptionOrNull() } }
            runCurrent()
            answer.completeExceptionally(IOException())
            waiting.forEach { assertTrue(it.await() is IOException) }
            assertEquals(1, runs)

            assertEquals("better", shared.join("better"))
        }

    @Test
    fun `a caller that asks for something else gets its own answer, once the run is over`() =
        runTest {
            val shared = shared()
            val first = async { shared.start() }
            runCurrent()
            val other = async { shared.join("other") }
            runCurrent()
            assertEquals(1, runs)
            answer.complete("done")
            assertEquals("done", first.await())
            assertEquals("other", other.await())
            assertEquals(2, runs)
        }

    @Test
    fun `a caller that gave up before its turn starts nothing`() =
        runTest {
            val shared = shared()
            val first = async { shared.start() }
            runCurrent()
            val other = launch { shared.join("other") }
            runCurrent()
            other.cancelAndJoin()
            answer.complete("done")
            first.await()
            runCurrent()
            assertEquals(1, runs)
        }

    @Test
    fun `a failed run doesn't stop the next in line`() =
        runTest {
            val shared = shared()
            val first = async { runCatching { shared.start() } }
            val other = async { shared.join("other") }
            runCurrent()
            answer.completeExceptionally(IOException())
            assertTrue(first.await().isFailure)
            assertEquals("other", other.await())
        }
}
