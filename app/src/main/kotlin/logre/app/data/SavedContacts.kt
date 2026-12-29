package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** When everything that Today shows was last read from the server, for each dog. Belongs to [LocalCopy]. */
interface SavedContacts {
    /** By dog. Null if the phone can't read it. */
    fun observe(householdId: String): Flow<Map<String, Moment>?>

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
    override fun observe(householdId: String): Flow<Map<String, Moment>?> =
        store.data
            .map<Preferences, Map<String, Moment>?> { it.contacts(householdId) }
            .catch { if (it is IOException) emit(null) else throw it }
            .distinctUntilChanged()

    override fun save(
        householdId: String,
        contacts: Map<String, Moment>,
    ) {
        if (contacts.isEmpty()) return
        scope.launch {
            try {
                store.edit { saved ->
                    val before = saved.contacts(householdId)
                    val newer = contacts.filter { (dog, contact) -> before[dog]?.let(contact::isAfter) != false }
                    saved[key(householdId)] = (before + newer).toJson().toString()
                }
            } catch (_: IOException) {
            }
        }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }

    private fun Preferences.contacts(householdId: String): Map<String, Moment> =
        this[key(householdId)]?.let { readable { contactsFrom(JSONObject(it)) } }.orEmpty()

    private fun key(householdId: String) = stringPreferencesKey("contact $householdId")
}

private fun Map<String, Moment>.toJson(): JSONObject {
    val dogs = JSONObject()
    for ((dog, contact) in this) {
        val moment = JSONObject().put("at", "${contact.at}").put("sinceStart", contact.sinceStart.toMillis())
        dogs.put(dog, moment.putOpt("start", contact.start))
    }
    return dogs
}

private fun contactsFrom(json: JSONObject): Map<String, Moment> =
    json.keys().asSequence().associateWith { dog ->
        val moment = json.getJSONObject(dog)
        Moment(
            at = Instant.parse(moment.getString("at")),
            sinceStart = Duration.ofMillis(moment.getLong("sinceStart")),
            start = if (moment.has("start")) moment.getInt("start") else null,
        )
    }
