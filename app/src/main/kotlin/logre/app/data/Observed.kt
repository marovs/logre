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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import logre.domain.dog.Versioned
import logre.domain.unsaved.onTopOf
import logre.domain.unsaved.under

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
    /** What documents go back to if a change that was made on this phone is never stored, and nobody else changes them. */
    val under: Set<Versioned> = emptySet(),
)

internal fun <T : Any> Query.observe(read: (String, Map<String, Any?>) -> T?): Flow<Observed<List<T>>> =
    read().map { it.read({ true }, read) }

/** What was read, as it is with what is on its way. Everything that belongs together is given the same [Unsettled]. */
internal typealias Reading<T> = (Unsettled) -> Observed<T>

/** With what the writes on their way make of the documents as [Observed.expected]. */
internal fun <T : Versioned> CollectionReference.readings(
    isUsed: (Map<String, Any?>) -> Boolean = { true },
    read: (String, Map<String, Any?>) -> T?,
): Flow<Reading<List<T>>> = readings(path, isUsed, read)

/** The same for some of the documents in the collection at [path]. Those that are on their way are never left out. */
internal fun <T : Versioned> Query.readings(
    path: String,
    isUsed: (Map<String, Any?>) -> Boolean,
    read: (String, Map<String, Any?>) -> T?,
): Flow<Reading<List<T>>> =
    read().map { stored ->
        val observed = stored.read(isUsed, read)
        val reading: Reading<List<T>> = { unsettled ->
            val writes = unsettled.about(setOf(path))
            if (writes.coming.isEmpty() && writes.noted.isEmpty()) {
                observed
            } else {
                val documents = stored.documents.associate { it.id to it.plain().orEmpty() }
                val expected = writes.coming.onTopOf(path, documents).mapValues { it.value.documentForFirestore() }
                val used = expected.filterValues(isUsed).toSortedMap()
                val under = writes.coming.under(path, documents, writes.noted)
                observed.copy(
                    expected = used.mapNotNull { (id, fields) -> read(id, fields) },
                    under =
                        under
                            .flatMap { (id, all) ->
                                all.mapNotNull { read(id, it.documentForFirestore()) }
                            }.toSet(),
                )
            }
        }
        reading
    }

/** Answers at once that nothing has been read, so that a page never waits for this. */
internal fun <T : Any> Flow<Observed<T?>>.unreadAtFirst(): Flow<Observed<T?>> = onStart { emit(UNREAD) }

internal val UNREAD = Observed(null, sent = true, current = false, incomplete = false)

/** The server can fail one read alone, as when its rules are older than the app. The rest of the page still stands. */
internal fun <T : Any> Flow<Observed<T?>>.unreadIfItFails(): Flow<Observed<T?>> =
    catch {
        if (it !is AccessLostException && it !is NoConnectionException) throw it
        emit(Observed(null, sent = true, current = true, incomplete = true))
    }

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
