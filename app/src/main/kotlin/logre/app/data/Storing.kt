package logre.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Never waits for the server, which may be out of reach. The bar for what wasn't saved tells about a write that the
 * server refused. It only has meals, events and body checks that the phone couldn't note, so [onNotNoted] must tell
 * about anything else.
 */
internal fun CoroutineScope.store(
    onNotNoted: () -> Unit,
    onRefused: () -> Unit = {},
    write: suspend () -> Unit,
) {
    launch {
        try {
            write()
        } catch (_: NotNotedException) {
            onNotNoted()
        } catch (_: RefusedException) {
            onRefused()
        }
    }
}
