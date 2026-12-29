package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import logre.domain.unsaved.NotedWrite
import java.time.Instant
import logre.domain.unsaved.FieldPath as Path

/** Collects what is stored together. The first one tells the person what it was, if it doesn't arrive. */
class Writes {
    internal val all = mutableListOf<NotedWrite>()

    fun create(
        document: DocumentReference,
        fields: Map<String, Any?>,
    ) = add(document, NotedWrite.Kind.NEW, fields.filterValues { it != null }.mapKeys { listOf(it.key) })

    /** Replaces the fields in [fields] as a whole, and leaves the rest of the document alone. */
    fun createOrReplace(
        document: DocumentReference,
        fields: Map<Path, Any?>,
    ) = add(document, NotedWrite.Kind.PART, fields)

    /** Null removes a field. */
    fun change(
        document: DocumentReference,
        fields: Map<String, Any?>,
    ) = changeWithin(document, fields.mapKeys { listOf(it.key) })

    fun changeWithin(
        document: DocumentReference,
        fields: Map<Path, Any?>,
    ) = add(document, NotedWrite.Kind.CHANGE, fields)

    private fun add(
        document: DocumentReference,
        kind: NotedWrite.Kind,
        fields: Map<Path, Any?>,
    ) {
        all += NotedWrite(document.path, kind, fields.mapValues { (_, value) -> value.plain() })
    }
}

internal fun Any?.plain(): Any? =
    when (this) {
        is Timestamp -> toInstant()
        is Int -> toLong()
        is List<*> -> map { it.plain() }
        is Map<*, *> -> entries.associate { (key, value) -> key as String to value.plain() }
        else -> this
    }

internal fun Any?.forFirestore(): Any? =
    when (this) {
        is Instant -> Timestamp(this)
        is List<*> -> map { it.forFirestore() }
        is Map<*, *> -> mapValues { (_, value) -> value.forFirestore() }
        else -> this
    }

internal fun Map<String, Any?>.documentForFirestore(): Map<String, Any?> = mapValues { it.value.forFirestore() }

/** Nothing but the fields, because [setOptions] says which parts of it to store. */
internal fun NotedWrite.forSet(): Map<String, Any?> = copy(before = null).after.documentForFirestore()

internal fun NotedWrite.setOptions(): SetOptions = SetOptions.mergeFieldPaths(fields.keys.map { it.forFirestore() })

internal fun NotedWrite.forUpdate(): Triple<FieldPath, Any, Array<Any>> {
    val all =
        fields.flatMap { (path, value) ->
            listOf(path.forFirestore(), value.forFirestore() ?: FieldValue.delete())
        }
    return Triple(all[0] as FieldPath, all[1], all.drop(2).toTypedArray())
}

private fun Path.forFirestore(): FieldPath = FieldPath.of(*toTypedArray())
