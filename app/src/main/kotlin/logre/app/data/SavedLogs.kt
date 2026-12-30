package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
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
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLogs
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.zip.CRC32
import kotlin.time.Duration.Companion.seconds

/** The list in docs/data-model.md under *Making sure a log arrived*. It has to survive updates of the app. */
class SavedLogs(
    private val store: DataStore<UnsavedLogs>,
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
            .map<UnsavedLogs, UnsavedLogs?> { it }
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
            store.updateData { block(it.including(more)) }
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

    private companion object {
        val READ_AGAIN = 5.seconds
    }
}

/**
 * One line for each log, after a line with how many there are, so that what is damaged takes nothing else with it. A
 * line that can't be read is kept as [UnknownLog]. The file is ASCII, so that no damaged byte is lost on the way.
 */
object UnsavedLogsFile : Serializer<UnsavedLogs> {
    override val defaultValue = UnsavedLogs()

    override suspend fun readFrom(input: InputStream) = unsavedLogsFrom(input.readBytes().toString(Charsets.ISO_8859_1))

    override suspend fun writeTo(
        t: UnsavedLogs,
        output: OutputStream,
    ) = output.write(t.toText().toByteArray(Charsets.ISO_8859_1))
}

/** Of each line. Raise it when an older app would misread what is written, and go on reading the versions before. */
private const val VERSION = 2

internal fun UnsavedLogs.toText(): String {
    val lines =
        logs.map { line("log", it.toJson()) } +
            removedFrom.map { line("removedFrom", it.toJson()) } +
            unknown.map { line("unknown", it.text) }
    return (listOf("${lines.size}") + lines).joinToString("\n")
}

internal fun unsavedLogsFrom(text: String): UnsavedLogs {
    val lines = text.split("\n")
    val read =
        lines.drop(1).fold(UnsavedLogs()) { all, line ->
            readable { all.withLine(line) } ?: all.finding(unknownFrom(line))
        }
    val isWhole = lines.first() == "${lines.size - 1}"
    return if (isWhole) read else read.finding(UnknownLog(lines.first()))
}

private fun UnsavedLogs.withLine(line: String): UnsavedLogs {
    val json = jsonFrom(line)
    check(json.getInt("version") in 1..VERSION)
    return when {
        json.has("log") -> copy(logs = logs + logFrom(json.getJSONObject("log")))
        json.has("removedFrom") -> copy(removedFrom = removedFrom + removedFrom(json.getJSONObject("removedFrom")))
        else -> finding(unknownFrom(json.getString("unknown")))
    }
}

/** What a log from another version still says. Nothing in a damaged line can be trusted. */
private fun unknownFrom(line: String): UnknownLog {
    val log = readable { jsonFrom(line).getJSONObject("log") } ?: return UnknownLog(line)
    return UnknownLog(
        text = line,
        dogName = log.opt("dogName") as? String,
        at = readable { Instant.parse(log.getString("at")).atZone(ZoneId.of(log.getString("zone"))) },
    )
}

private fun line(
    type: String,
    value: Any,
): String {
    val json =
        JSONObject()
            .put("version", VERSION)
            .put(type, value)
            .toString()
            .toAscii()
    return "${json.checksum()} $json"
}

private fun jsonFrom(line: String): JSONObject {
    val json = line.substringAfter(" ")
    check(line.substringBefore(" ") == json.checksum())
    return JSONObject(json)
}

private fun String.toAscii() =
    buildString {
        for (char in this@toAscii) {
            if (char in ' '..'~') append(char) else append("\\u").append(char.code.toString(16).padStart(4, '0'))
        }
    }

private fun String.checksum(): String =
    CRC32()
        .also { it.update(toByteArray(Charsets.ISO_8859_1)) }
        .value
        .toString(16)

private fun RemovedFrom.toJson(): JSONObject = JSONObject().put("uid", uid).put("householdId", householdId)

private fun removedFrom(json: JSONObject) = RemovedFrom(json.getString("uid"), json.getString("householdId"))

/** What phones have stored, so these stay the same whatever the names in the code become. */
private val UnsavedLog.State.stored: String
    get() =
        when (this) {
            UnsavedLog.State.SENT -> "sent"
            UnsavedLog.State.AGAIN -> "again"
            UnsavedLog.State.LOST -> "lost"
            UnsavedLog.State.OVERTAKEN -> "overtaken"
        }

private val NotedWrite.Kind.stored: String
    get() =
        when (this) {
            NotedWrite.Kind.NEW -> "new"
            NotedWrite.Kind.PART -> "part"
            NotedWrite.Kind.CHANGE -> "change"
        }

private fun UnsavedLog.toJson(): JSONObject =
    JSONObject()
        .put("id", id)
        .put("uid", uid)
        .put("householdId", householdId)
        .put("at", at.toString())
        .put("zone", householdZone.id)
        .put("state", state.stored)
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
        state = UnsavedLog.State.entries.first { it.stored == json.getString("state") },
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
        .put("kind", kind.stored)
        .put("fields", JSONArray(fields.map { (path, value) -> JSONArray(listOf(JSONArray(path), toJson(value))) }))
        .putOpt("before", before?.let(::toJson))
        .put("earlier", JSONArray(earlier.map(::toJson)))
        .putOpt("beside", beside?.let(::toJson))
        .put("replaced", JSONArray(replaced.map { JSONArray(it) }))

private fun writeFrom(json: JSONObject) =
    NotedWrite(
        path = json.getString("path"),
        kind = NotedWrite.Kind.entries.first { it.stored == json.getString("kind") },
        fields =
            json.getJSONArray("fields").items().associate {
                val field = it as JSONArray
                field.getJSONArray(0).texts() to valueFrom(field.get(1))
            },
        before = json.opt("before")?.let { mapFrom(it) },
        earlier = json.getJSONArray("earlier").items().map { if (it == JSONObject.NULL) null else mapFrom(it) },
        beside = json.opt("beside")?.let(::besideFrom),
        replaced =
            json
                .getJSONArray("replaced")
                .items()
                .map { (it as JSONArray).texts() }
                .toSet(),
    )

/** Version 1 only had the time of each document, and that is never the same as a whole one. */
private fun besideFrom(json: Any): Map<String, Map<String, Any?>> =
    mapFrom(json).mapValues { (_, known) ->
        if (known is Map<*, *>) known.mapKeys { it.key as String } else mapOf("updatedAt" to known as Instant)
    }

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
