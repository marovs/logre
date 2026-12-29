package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Notices about changed food that somebody has closed on this phone. The other phones still show them. */
interface ClosedNotices {
    fun observe(): Flow<Set<String>>

    suspend fun close(id: String)
}

class SavedClosedNotices(
    private val settings: DataStore<Preferences>,
) : ClosedNotices {
    override fun observe(): Flow<Set<String>> = settings.data.map { it.closed().toSet() }.distinctUntilChanged()

    /** Notices disappear by themselves after two days, so only the newest have to be remembered. */
    override suspend fun close(id: String) {
        settings.edit { it[CLOSED] = (it.closed() - id + id).takeLast(MOST).joinToString("\n") }
    }

    private fun Preferences.closed() = this[CLOSED].orEmpty().lines().filter { it.isNotEmpty() }

    private companion object {
        const val MOST = 100
        val CLOSED = stringPreferencesKey("closedNotices")
    }
}
