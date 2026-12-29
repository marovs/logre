package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import logre.domain.contact.Moment
import logre.domain.contact.Remembered
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** When everything that Today shows was last read from the server, for each dog. Belongs to [LocalCopy]. */
interface SavedContacts {
    fun observe(householdId: String): Flow<Remembered>

    /** Returns at once. What can't be saved is left out, and then the time that is shown is older. */
    fun save(
        householdId: String,
        contacts: Map<String, Moment>,
    )

    /** Of every household, like Firestore's copy. */
    suspend fun clear()
}

class StoredContacts(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SavedContacts {
    override fun observe(householdId: String): Flow<Remembered> =
        store.data
            .map { it.remembered(householdId) }
            .catch { if (it is IOException) emit(Remembered(isIncomplete = true)) else throw it }
            .distinctUntilChanged()

    override fun save(
        householdId: String,
        contacts: Map<String, Moment>,
    ) {
        if (contacts.isEmpty()) return
        scope.launch {
            try {
                store.edit { saved ->
                    val before = saved.remembered(householdId)
                    val newer =
                        contacts.filterNot { (dog, contact) -> before.contacts[dog]?.let(contact::isOlderThan) == true }
                    saved[key(householdId)] = (before.contacts + newer).toJson().toString()
                    if (before.isIncomplete) saved[LOST] = true
                }
            } catch (_: IOException) {
            }
        }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }

    private fun Preferences.remembered(householdId: String): Remembered {
        val stored = this[key(householdId)]?.let { readable { JSONObject(it) } ?: return UNREADABLE }
        val dogs = stored?.run { keys().asSequence().associateWith { readable { momentFrom(getJSONObject(it)) } } }
        val contacts = dogs.orEmpty().mapNotNull { (dog, contact) -> contact?.let { dog to it } }.toMap()
        return Remembered(contacts, isIncomplete = this[LOST] == true || contacts.size < dogs.orEmpty().size)
    }

    private fun key(householdId: String) = stringPreferencesKey("contact $householdId")

    companion object {
        private val UNREADABLE = Remembered(isIncomplete = true)

        /** Something that was stored has been lost, so that a missing time doesn't mean that there never was one. */
        private val LOST = booleanPreferencesKey("lost")

        /** Instead of a file that can't be read. */
        fun lost(): Preferences = preferencesOf(LOST to true)
    }
}

private fun Map<String, Moment>.toJson(): JSONObject {
    val dogs = JSONObject()
    for ((dog, contact) in this) {
        val moment = JSONObject().put("at", "${contact.at}").put("sinceStart", contact.sinceStart.toMillis())
        dogs.put(dog, moment.putOpt("start", contact.start))
    }
    return dogs
}

private fun momentFrom(json: JSONObject) =
    Moment(
        at = Instant.parse(json.getString("at")),
        sinceStart = Duration.ofMillis(json.getLong("sinceStart")),
        start = if (json.has("start")) json.getInt("start") else null,
    )
