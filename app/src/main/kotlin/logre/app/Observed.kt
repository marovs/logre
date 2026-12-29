package logre.app

import com.google.firebase.FirebaseException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Something read from Firestore, and how far to trust it. */
data class Observed<out T>(
    val value: T,
    /** Everything changed on this phone has reached the server. */
    val sent: Boolean,
    /** Read from the server, so other people's changes are included. */
    val current: Boolean,
    /** Something was left out because this version of the app can't read it. */
    val incomplete: Boolean,
)

internal fun <T : Any> Query.observe(
    isUsed: (Map<String, Any?>) -> Boolean = { true },
    read: (String, Map<String, Any?>) -> T?,
): Flow<Observed<List<T>>> =
    snapshots(MetadataChanges.INCLUDE)
        .map { it.read(isUsed, read) }
        .catch { throw it.fromFirebase()?.whileReading() ?: it }

/** `snapshots` wraps an error in a cancellation, which `combine` would ignore and wait for ever. */
private fun Throwable.fromFirebase() =
    generateSequence(this) {
        it.cause
    }.firstNotNullOfOrNull { it as? FirebaseException }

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
