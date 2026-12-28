package logre.app

import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import java.time.Clock
import java.time.LocalDate

class FirestoreMealRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
) : MealRepository {
    private fun meals(
        session: Session,
        dogId: String,
    ) = firestore.collection("households/${session.householdId}/dogs/$dogId/meals")

    override fun observe(
        session: Session,
        dogId: String,
        from: LocalDate,
    ): Flow<Observed<List<Meal>>> =
        meals(session, dogId).whereGreaterThanOrEqualTo("date", from.toString()).observe { _, stored ->
            mealFrom(stored)
        }

    override suspend fun log(
        session: Session,
        dogId: String,
        key: MealKey,
        entry: MealEntry,
    ) {
        val now = Timestamp(clock.instant())
        val data =
            mapOf(
                "date" to key.date.toString(),
                "slotId" to key.slotId,
                "updatedBy" to session.uid,
                "updatedAt" to now,
                "entries" to mapOf(session.uid to entry.fields(now).filterValues { it != null }),
            )
        val fields =
            listOf("date", "slotId", "updatedBy", "updatedAt").map { FieldPath.of(it) } +
                FieldPath.of("entries", session.uid)
        meals(session, dogId).document(key.id).set(data, SetOptions.mergeFieldPaths(fields)).orRefused()
    }

    override suspend fun correct(
        session: Session,
        dogId: String,
        key: MealKey,
        before: MealEntry,
        after: MealEntry,
    ) {
        val now = Timestamp(clock.instant())
        val changes = changedFields(before.fields(now), after.fields(now))
        if (changes.isEmpty()) return
        val paths = changes.flatMap { (field, value) -> listOf(FieldPath.of("entries", before.key, field), value) }
        val more = paths + listOf(FieldPath.of("updatedAt"), now)
        meals(session, dogId)
            .document(key.id)
            .update(FieldPath.of("updatedBy"), session.uid, *more.toTypedArray())
            .orRefused()
    }

    private suspend fun Task<Void>.orRefused() {
        try {
            await()
        } catch (e: FirebaseException) {
            throw RefusedException(e)
        }
    }
}
