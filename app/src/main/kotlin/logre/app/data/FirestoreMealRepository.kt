package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.Resolution
import logre.domain.unsaved.FieldPath
import java.time.Clock
import java.time.LocalDate

class FirestoreMealRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
    private val writes: NotedWrites,
) : MealRepository {
    private fun meals(
        session: Session,
        dogId: String,
    ) = firestore.collection("households/${session.householdId}/dogs/$dogId/meals")

    override fun observe(
        session: Session,
        dogId: String,
        from: LocalDate,
    ): Flow<Observed<List<Meal>>> {
        val meals = meals(session, dogId)
        return with(writes) {
            meals
                .whereGreaterThanOrEqualTo("date", from.toString())
                .observe { _, stored -> mealFrom(stored) }
                .map { read -> { _: Unsettled -> read } }
                .untilConfirmed(session, setOf(meals.path))
        }
    }

    override suspend fun log(
        session: Session,
        dogId: String,
        key: MealKey,
        entry: MealEntry,
    ) {
        val now = Timestamp(clock.instant())
        writes.write(session) {
            createOrReplace(
                meals(session, dogId).document(key.id),
                mapOf(
                    listOf("date") to key.date.toString(),
                    listOf("slotId") to key.slotId,
                    listOf("updatedBy") to session.uid,
                    listOf("updatedAt") to now,
                    listOf("entries", session.uid) to entry.fields(now).filterValues { it != null },
                ),
            )
        }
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
        update(session, dogId, key, now, changes.mapKeys { (field, _) -> listOf("entries", before.key, field) })
    }

    override suspend fun answer(
        session: Session,
        dogId: String,
        key: MealKey,
        resolution: Resolution?,
    ) {
        val answer = mapOf(listOf("resolution") to resolution?.fields())
        update(session, dogId, key, Timestamp(clock.instant()), answer)
    }

    private suspend fun update(
        session: Session,
        dogId: String,
        key: MealKey,
        now: Timestamp,
        changes: Map<FieldPath, Any?>,
    ) = writes.write(session) {
        val stamps = mapOf(listOf("updatedBy") to session.uid, listOf("updatedAt") to now)
        changeWithin(meals(session, dogId).document(key.id), changes + stamps)
    }
}
