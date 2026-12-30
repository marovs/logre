package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import java.io.IOException

/** Notices about changed food that somebody has closed on this phone. The other phones still show them. */
interface ClosedNotices {
    fun observe(): Flow<Set<String>>

    suspend fun close(id: String)
}

class SavedClosedNotices(
    private val settings: DataStore<Preferences>,
) : ClosedNotices {
    /** Also what a full phone couldn't save. It is saved with the next one that can be. */
    private val sinceStart = MutableStateFlow(emptyList<String>())

    override fun observe(): Flow<Set<String>> =
        combine(settings.data, sinceStart) { saved, now -> (saved.closed() + now).toSet() }.distinctUntilChanged()

    /** Notices disappear by themselves after two days, so only the newest have to be remembered. */
    override suspend fun close(id: String) {
        sinceStart.update { it - id + id }
        try {
            settings.edit {
                val now = sinceStart.value
                it[CLOSED] = (it.closed() - now.toSet() + now).takeLast(MOST).joinToString("\n")
            }
        } catch (_: IOException) {
            return
        }
    }

    private fun Preferences.closed() = this[CLOSED].orEmpty().lines().filter { it.isNotEmpty() }

    private companion object {
        const val MOST = 100
        val CLOSED = stringPreferencesKey("closedNotices")
    }
}
