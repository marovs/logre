package logre.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import logre.domain.contact.PageState

/** With why the page can't be shown, when it can't. It never goes back to loading from what was shown [before]. */
internal fun <T : Any> Flow<T>.asStates(before: T?): Flow<PageState<T>> =
    map<T, PageState<T>> { PageState.Ready(it) }
        .onStart { if (before == null) emit(PageState.Loading) }
        .catch { emit(it.asState() ?: throw it) }

private fun Throwable.asState(): PageState<Nothing>? =
    when (this) {
        is NoConnectionException -> PageState.CannotStart
        is AccessLostException -> PageState.AccessLost
        is StorageException -> PageState.NoStorage
        else -> null
    }
