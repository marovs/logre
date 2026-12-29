package logre.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Runs one thing at a time. The run goes on when a caller stops waiting. A caller that asks for the same thing joins it,
 * and one that asks for something else waits for its turn.
 */
class SharedRun<K, T>(
    private val scope: CoroutineScope,
    private val block: suspend (K) -> T,
) {
    private class Run<K, T>(
        val request: K,
        val result: Deferred<T>,
    )

    private var current: Run<K, T>? = null

    suspend fun join(request: K): T {
        while (true) {
            val run = running(request)
            if (run.request == request) return run.result.await()
            run.result.join()
        }
    }

    @Synchronized
    private fun running(request: K): Run<K, T> =
        current?.takeIf { it.result.isActive }
            ?: Run(request, scope.async { block(request) }).also { current = it }
}
