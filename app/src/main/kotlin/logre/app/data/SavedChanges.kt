package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logre.domain.dog.DogRecord
import logre.domain.food.CameLate
import logre.domain.food.KnownChanges
import logre.domain.food.with
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Clock
import java.time.Instant

/** Which changes of each dog this phone has had, so that Today can tell about one that comes late. */
interface SavedChanges {
    /** Null when nothing is known, such as on a new phone. */
    fun observe(
        householdId: String,
        dogId: String,
    ): Flow<KnownChanges?>

    /** Returns at once. What a full phone can't save counts until the app is started again. */
    fun save(
        householdId: String,
        dogId: String,
        known: KnownChanges,
    )
}

/** Lies in the same file as [StoredContacts], so that both are cleared with Firestore's copy. */
class StoredChanges(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SavedChanges {
    private val sinceStart = MutableStateFlow(emptyMap<Preferences.Key<String>, KnownChanges>())

    override fun observe(
        householdId: String,
        dogId: String,
    ): Flow<KnownChanges?> {
        val key = key(householdId, dogId)
        val saved =
            store.data
                .map { it[key] }
                .distinctUntilChanged()
                .map { text -> text?.let { readable { knownFrom(JSONObject(it)) } } }
                .catch { if (it is IOException) emit(null) else throw it }
        return combine(saved, sinceStart) { stored, now -> now[key] ?: stored }.distinctUntilChanged()
    }

    override fun save(
        householdId: String,
        dogId: String,
        known: KnownChanges,
    ) {
        val key = key(householdId, dogId)
        sinceStart.update { it + (key to known) }
        scope.launch {
            try {
                store.edit {
                    it[key] =
                        sinceStart.value
                            .getValue(key)
                            .toJson()
                            .toString()
                }
            } catch (_: IOException) {
            }
        }
    }

    private fun key(
        householdId: String,
        dogId: String,
    ) = stringPreferencesKey("changes $householdId $dogId")
}

private fun KnownChanges.toJson(): JSONObject {
    val at = JSONObject()
    for ((id, came) in cameLate.at) at.put(id, "$came")
    val inUseBefore = JSONObject()
    for ((came, grams) in cameLate.inUseBefore) inUseBefore.put("$came", grams ?: JSONObject.NULL)
    return JSONObject()
        .put("ids", JSONArray(ids))
        .putOpt("inUse", inUse)
        .put("cameLate", at)
        .put("inUseBefore", inUseBefore)
}

private fun knownFrom(json: JSONObject): KnownChanges {
    val ids = json.getJSONArray("ids")
    val at = json.getJSONObject("cameLate")
    val inUseBefore = json.getJSONObject("inUseBefore")
    return KnownChanges(
        ids = (0 until ids.length()).map { ids.getString(it) }.toSet(),
        inUse = json.gramsOrNull("inUse"),
        cameLate =
            CameLate(
                at.keys().asSequence().associateWith { Instant.parse(at.getString(it)) },
                inUseBefore.keys().asSequence().associate { Instant.parse(it) to inUseBefore.gramsOrNull(it) },
            ),
    )
}

private fun JSONObject.gramsOrNull(key: String) = if (isNull(key)) null else getInt(key)

/** With what came late. Only a page that [tells] what has changed notes what is new, because two days count from then. */
internal fun Flow<Observed<DogRecord>>.withLate(
    saved: SavedChanges,
    session: Session,
    dogId: String,
    clock: Clock,
    tells: Boolean,
): Flow<Observed<DogRecord>> =
    combine(this, saved.observe(session.householdId, dogId)) { read, before ->
        val known = if (tells) before.with(read.value, session.uid, clock.instant(), read.current) else before
        if (known != null && known != before) saved.save(session.householdId, dogId, known)
        val late = known?.cameLate ?: CameLate()
        read.copy(value = read.value.copy(cameLate = late), expected = read.expected.copy(cameLate = late))
    }
