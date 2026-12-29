package logre.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** Runs one thing at a time. The run goes on when a caller stops waiting, and the next caller joins it. */
class SharedRun<T>(
    private val scope: CoroutineScope,
) {
    private var current: Deferred<T>? = null

    suspend fun join(block: suspend () -> T): T = running(block).await()

    @Synchronized
    private fun running(block: suspend () -> T): Deferred<T> =
        current?.takeIf { it.isActive } ?: scope.async { block() }.also { current = it }
}
