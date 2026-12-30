package logre.app.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import java.io.IOException

/** The settings can't be read, or have forgotten the household. Reading them again never helps. */
class DamagedSettings(
    /** Whether the copy knows the household. */
    val hasCopy: Boolean,
    cause: Throwable? = null,
) : IOException(cause)

/** The settings, with a copy in another file. Damaged settings are left as they are until somebody asks for [repair]. */
class CopiedSettings(
    private val copy: DataStore<Preferences>,
    open: (ReplaceFileCorruptionHandler<Preferences>) -> DataStore<Preferences>,
) : DataStore<Preferences> {
    @Volatile
    private var replacement: Preferences? = null
    private val settings = open(ReplaceFileCorruptionHandler { replacement ?: throw it })

    override val data: Flow<Preferences> =
        settings.data
            .map { it.unlessForgotten() }
            .catch { throw if (it is CorruptionException) damage(it) else it }
            .transform {
                emit(it)
                updateCopy()
            }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        val updated =
            try {
                settings.updateData { transform(it.unlessForgotten()) }
            } catch (e: CorruptionException) {
                throw damage(e)
            }
        updateCopy()
        return updated
    }

    /** Puts the copy in place of what is damaged. If it knows no household either, the phone is as new. */
    suspend fun repair() {
        val known = copy.data.first()
        replacement = known
        try {
            settings.updateData { if (it.hasHousehold()) it else known }
        } catch (e: CorruptionException) {
            throw IOException("The settings can't be replaced", e)
        } finally {
            replacement = null
        }
    }

    /** A file that is cut short or gone is read as empty, without any error. */
    private suspend fun Preferences.unlessForgotten(): Preferences {
        if (!hasHousehold() && isInCopy()) throw DamagedSettings(hasCopy = true)
        return this
    }

    private suspend fun damage(cause: CorruptionException) = DamagedSettings(isInCopy(), cause)

    private suspend fun isInCopy() = copy.data.first().hasHousehold()

    /** What can't be copied now is copied the next time the settings are read or changed. */
    private suspend fun updateCopy() {
        try {
            copy.updateData { before ->
                val now = settings.data.first()
                if (now.hasHousehold() || !before.hasHousehold()) now else before
            }
        } catch (_: IOException) {
            return
        }
    }
}
