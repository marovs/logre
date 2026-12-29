package logre.app.data

import com.google.firebase.FirebaseException
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import logre.domain.dog.Version
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.onTopOf
import logre.domain.unsaved.under
import java.time.Instant

/** Something read from Firestore, and how far to trust it. */
data class Observed<out T>(
    val value: T,
    /** Everything changed on this phone has reached the server. */
    val sent: Boolean,
    /** Read from the server, so other people's changes are included. */
    val current: Boolean,
    /** Something was left out because this version of the app can't read it. */
    val incomplete: Boolean,
    /**
     * The value once everything that was saved on this phone has been stored. Forms build on it. Never show it as
     * stored, because that may still fail.
     */
    val expected: T = value,
    /** The versions that documents go back to if a change that was made on this phone is never stored. */
    val under: Set<Version> = emptySet(),
)

internal fun <T : Any> Query.observe(read: (String, Map<String, Any?>) -> T?): Flow<Observed<List<T>>> =
    read().map { it.read({ true }, read) }

/** With what the [unsettled] writes make of the documents as [Observed.expected]. */
internal fun <T : Any> CollectionReference.observe(
    unsettled: Flow<Unsettled>,
    isUsed: (Map<String, Any?>) -> Boolean = { true },
    read: (String, Map<String, Any?>) -> T?,
): Flow<Observed<List<T>>> = observe(path, unsettled, isUsed, read)

/** The same for some of the documents in the collection at [path]. Those that are on their way are never left out. */
internal fun <T : Any> Query.observe(
    path: String,
    unsettled: Flow<Unsettled>,
    isUsed: (Map<String, Any?>) -> Boolean,
    read: (String, Map<String, Any?>) -> T?,
): Flow<Observed<List<T>>> =
    combine(read(), unsettled.map { it.of(path) }.distinctUntilChanged()) { stored, writes ->
        val observed = stored.read(isUsed, read)
        if (writes == NOTHING) return@combine observed
        val documents = stored.documents.associate { it.id to it.plain().orEmpty() }
        val expected = writes.coming.onTopOf(path, documents).mapValues { it.value.documentForFirestore() }
        val used = expected.filterValues(isUsed).toSortedMap()
        val under = writes.coming.under(path, documents, writes.noted)
        observed.copy(
            expected = used.mapNotNull { (id, fields) -> read(id, fields) },
            under = under.flatMap { (id, states) -> states.mapNotNull { it.version(id) } }.toSet(),
        )
    }

private val NOTHING = Unsettled(emptyList(), emptyList())

private fun Unsettled.of(collection: String): Unsettled {
    fun List<NotedWrite>.inHere() = filter { it.path.substringBeforeLast('/') == collection }
    return Unsettled(coming.inHere(), noted.inHere())
}

private fun Map<String, Any?>.version(id: String): Version? =
    (this["updatedAt"] as? Instant)?.let { Version(id, it, this["updatedBy"] as? String) }

/** The error is unwrapped here, because [combine] takes a cancelled flow for one that has nothing more to say. */
private fun Query.read(): Flow<QuerySnapshot> =
    snapshots(MetadataChanges.INCLUDE).catch { throw it.fromServer()?.whileReading() ?: it }

/** Firestore ends the flow as cancelled when the server says no, with the reason inside. */
private fun Throwable.fromServer(): FirebaseException? = this as? FirebaseException ?: cause as? FirebaseException

private fun <T : Any> QuerySnapshot.read(
    isUsed: (Map<String, Any?>) -> Boolean,
    read: (String, Map<String, Any?>) -> T?,
): Observed<List<T>> {
    val items = documents.filter { isUsed(it.data.orEmpty()) }.map { read(it.id, it.data.orEmpty()) }
    return Observed(
        value = items.filterNotNull(),
        sent = !metadata.hasPendingWrites(),
        current = !metadata.isFromCache,
        incomplete = null in items,
    )
}
