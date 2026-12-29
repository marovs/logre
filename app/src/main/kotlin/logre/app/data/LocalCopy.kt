package logre.app.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.IOException

/** Firestore's copy of the household. It can only be cleared before Firestore is used, so that waits for a start. */
class LocalCopy(
    private val marker: File,
) {
    /** Whether the phone could note it, which it can't when the disk is full. */
    fun clearOnNextStart(): Boolean =
        try {
            marker.createNewFile()
            true
        } catch (_: IOException) {
            false
        }

    fun keep() {
        marker.delete()
    }

    val isToBeCleared: Boolean get() = marker.exists()

    /** Clearing also destroys what hasn't been sent, so nothing may be waiting. If it fails, the next start tries. */
    suspend fun clearIfAsked(
        firestore: FirebaseFirestore,
        saved: SavedLogs,
    ) {
        if (!isToBeCleared) return
        val logs = saved.now() ?: return
        if (logs.removedFrom.isEmpty() || logs.hasWaiting) return
        try {
            firestore.clearPersistence().await()
            keep()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
