package logre.app

import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import java.time.Clock

class FirestoreMealRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
) : MealRepository {
    private fun document(
        session: Session,
        key: MealKey,
    ) = firestore.document("households/${session.householdId}/dogs/${session.dogId}/meals/${key.id}")

    override fun observe(
        session: Session,
        key: MealKey,
    ): Flow<ObservedMeal> =
        document(session, key)
            .snapshots(MetadataChanges.INCLUDE)
            .map {
                ObservedMeal(
                    meal = mealFrom(key, it.get("entries")),
                    sent = !it.metadata.hasPendingWrites(),
                    current = !it.metadata.isFromCache,
                )
            }.catch { throw if (it is FirebaseException) it.whileReading() else it }

    override suspend fun logGiven(
        session: Session,
        key: MealKey,
    ) {
        val now = Timestamp(clock.instant())
        val entry =
            mapOf("by" to session.uid, "doneBy" to session.uid, "state" to "given", "at" to now, "loggedAt" to now)
        val data =
            mapOf(
                "date" to key.date.toString(),
                "slotId" to key.slotId,
                "updatedBy" to session.uid,
                "updatedAt" to now,
                "entries" to mapOf(session.uid to entry),
            )
        // Replaces this person's entry as a whole and leaves everyone else's alone.
        val fields =
            listOf("date", "slotId", "updatedBy", "updatedAt").map { FieldPath.of(it) } +
                FieldPath.of("entries", session.uid)
        try {
            document(session, key).set(data, SetOptions.mergeFieldPaths(fields)).await()
        } catch (e: FirebaseException) {
            throw RefusedException(e)
        }
    }
}

internal fun mealFrom(
    key: MealKey,
    stored: Any?,
): Meal {
    val entries = (stored as? Map<*, *>).orEmpty().values.map { (it as? Map<*, *>)?.toEntry() }
    return Meal(key, entries.filterNotNull(), hasUnreadable = null in entries)
}

private fun Map<*, *>.toEntry(): MealEntry? {
    val by = get("by") as? String ?: return null
    val at = get("at") as? Timestamp ?: return null
    val state =
        when (get("state")) {
            "given" -> MealEntry.State.GIVEN
            "skipped" -> MealEntry.State.SKIPPED
            else -> return null
        }
    return MealEntry(by, get("doneBy") as? String ?: by, state, at.toInstant(), deleted = get("deletedAt") != null)
}
