package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.RemovedFrom
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLogs
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

/** The list in docs/data-model.md under *Making sure a log arrived*. It has to survive updates of the app. */
class SavedLogs(
    private val store: DataStore<Preferences>,
) {
    /** What couldn't be written to the list, oldest first. It is written with the next change that can be. */
    private val unwritten = MutableStateFlow(emptyList<UnsavedLog>())
    private val changing = Mutex()

    /** Null while the phone can't read it. That is never the same as an empty list. */
    fun observe(): Flow<UnsavedLogs?> =
        combine(written(), unwritten) { logs, more -> logs?.including(more) }.distinctUntilChanged()

    private fun UnsavedLogs.including(more: List<UnsavedLog>) = more.fold(this) { all, log -> all.neverSent(log) }

    private fun written(): Flow<UnsavedLogs?> =
        store.data
            .map<Preferences, UnsavedLogs?> { it.read() }
            .retryWhen { error, _ ->
                (error is IOException).also {
                    if (it) {
                        emit(null)
                        delay(READ_AGAIN)
                    }
                }
            }

    suspend fun now(): UnsavedLogs? = observe().first()

    suspend fun change(block: (UnsavedLogs) -> UnsavedLogs) =
        changing.withLock {
            val more = unwritten.value
            store.edit { it[LOGS] = block(it.read().including(more)).toJson().toString() }
            forgetUnwritten(more.map { it.id }.toSet())
        }

    /** One that couldn't be written can be removed also while the phone is full. One in the list can't, and stays. */
    suspend fun forget(id: String) =
        try {
            change { it.without(id) }
        } catch (_: IOException) {
            forgetUnwritten(setOf(id))
        }

    private fun forgetUnwritten(ids: Set<String>) = unwritten.update { logs -> logs.filterNot { it.id in ids } }

    /** For a log that couldn't be noted, and so was never sent. Until the list can be written, only the app knows it. */
    fun keepUnwritten(log: UnsavedLog) = unwritten.update { UnsavedLogs(it).neverSent(log).logs }

    private fun Preferences.read() = this[LOGS]?.let { readable { unsavedLogsFrom(JSONObject(it)) } } ?: UnsavedLogs()

    private companion object {
        val LOGS = stringPreferencesKey("logs")
        val READ_AGAIN = 5.seconds
    }
}

internal fun UnsavedLogs.toJson(): JSONObject =
    JSONObject()
        .put("logs", JSONArray(logs.map { it.toJson() }))
        .put(
            "removedFrom",
            JSONArray(removedFrom.map { JSONObject().put("uid", it.uid).put("householdId", it.householdId) }),
        )

internal fun unsavedLogsFrom(json: JSONObject): UnsavedLogs =
    UnsavedLogs(
        logs = json.getJSONArray("logs").items().mapNotNull { readable { logFrom(it as JSONObject) } },
        removedFrom =
            json
                .getJSONArray("removedFrom")
                .items()
                .map { it as JSONObject }
                .map { RemovedFrom(it.getString("uid"), it.getString("householdId")) }
                .toSet(),
    )

private fun UnsavedLog.toJson(): JSONObject =
    JSONObject()
        .put("id", id)
        .put("uid", uid)
        .put("householdId", householdId)
        .put("at", at.toString())
        .put("zone", householdZone.id)
        .put("state", state.name)
        .putOpt("dogName", dogName)
        .put("foodNames", JSONObject(foodNames))
        .put("writes", JSONArray(writes.map { it.toJson() }))

private fun logFrom(json: JSONObject) =
    UnsavedLog(
        id = json.getString("id"),
        uid = json.getString("uid"),
        householdId = json.getString("householdId"),
        at = Instant.parse(json.getString("at")),
        householdZone = ZoneId.of(json.getString("zone")),
        writes = json.getJSONArray("writes").items().map { writeFrom(it as JSONObject) },
        state = UnsavedLog.State.valueOf(json.getString("state")),
        dogName = if (json.has("dogName")) json.getString("dogName") else null,
        foodNames =
            json
                .optJSONObject("foodNames")
                ?.let { all ->
                    all.keys().asSequence().associateWith(all::getString)
                }.orEmpty(),
    )

private fun NotedWrite.toJson(): JSONObject =
    JSONObject()
        .put("path", path)
        .put("kind", kind.name)
        .put("fields", JSONArray(fields.map { (path, value) -> JSONArray(listOf(JSONArray(path), toJson(value))) }))
        .putOpt("before", before?.let(::toJson))
        .put("earlier", JSONArray(earlier.map(::toJson)))
        .putOpt("beside", beside?.let(::toJson))
        .put("replaced", JSONArray(replaced.map { JSONArray(it) }))

private fun writeFrom(json: JSONObject) =
    NotedWrite(
        path = json.getString("path"),
        kind = NotedWrite.Kind.valueOf(json.getString("kind")),
        fields =
            json.getJSONArray("fields").items().associate {
                val field = it as JSONArray
                field.getJSONArray(0).texts() to valueFrom(field.get(1))
            },
        before = json.opt("before")?.let { mapFrom(it) },
        earlier = json.getJSONArray("earlier").items().map { if (it == JSONObject.NULL) null else mapFrom(it) },
        beside = json.opt("beside")?.let { mapFrom(it).mapValues { (_, at) -> at as Instant } },
        replaced =
            json
                .getJSONArray("replaced")
                .items()
                .map { (it as JSONArray).texts() }
                .toSet(),
    )

private fun toJson(value: Any?): Any =
    when (value) {
        null -> JSONObject.NULL
        is Instant -> JSONObject().put("time", value.toString())
        is Map<*, *> -> {
            val fields = JSONObject()
            for ((key, inner) in value) fields.put(key as String, toJson(inner))
            JSONObject().put("map", fields)
        }
        is List<*> -> JSONArray(value.map(::toJson))
        else -> value
    }

private fun valueFrom(json: Any): Any? =
    when (json) {
        JSONObject.NULL -> null
        is JSONObject -> if (json.has("time")) Instant.parse(json.getString("time")) else mapFrom(json)
        is JSONArray -> json.items().map(::valueFrom)
        is Int -> json.toLong()
        else -> json
    }

private fun mapFrom(json: Any): Map<String, Any?> {
    val fields = (json as JSONObject).getJSONObject("map")
    return fields.keys().asSequence().associateWith { valueFrom(fields.get(it)) }
}

private fun JSONArray.items(): List<Any> = List(length()) { get(it) }

private fun JSONArray.texts(): List<String> = List(length()) { getString(it) }
