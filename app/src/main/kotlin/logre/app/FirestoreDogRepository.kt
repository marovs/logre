package logre.app

import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import logre.domain.Dog
import logre.domain.DogChange
import logre.domain.DogRecord
import logre.domain.Food
import logre.domain.FoodMix
import logre.domain.Setting
import logre.domain.SettingValue
import logre.domain.Weight
import logre.domain.WeightChange
import logre.domain.decided
import java.time.Clock

class FirestoreDogRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
) : DogRepository {
    private fun dogs(session: Session) = firestore.collection("households/${session.householdId}/dogs")

    private fun weights(
        session: Session,
        dogId: String,
    ) = dogs(session).document(dogId).collection("weights")

    private fun settings(
        session: Session,
        dogId: String,
    ) = dogs(session).document(dogId).collection("settings")

    private fun foods(
        session: Session,
        dogId: String,
    ) = dogs(session).document(dogId).collection("foods")

    override fun observeDogs(session: Session): Flow<Observed<List<Dog>>> =
        dogs(session).observe(read = ::dogFrom).map { read ->
            Observed(
                value = read.value.filterNot { it.deleted }.sortedWith(compareBy({ it.createdAt }, { it.id })),
                sent = read.sent,
                current = read.current,
                incomplete = read.incomplete,
            )
        }

    override fun observeRecord(
        session: Session,
        dog: Dog,
    ): Flow<Observed<DogRecord>> {
        val settings =
            settings(session, dog.id).observe({ it["kind"] in readKinds }) { id, stored -> settingFrom(id, stored) }
        return combine(
            weights(session, dog.id).observe(read = ::weightFrom),
            settings,
            foods(session, dog.id).observe(read = ::foodFrom),
        ) { weights, setting, foods ->
            val all = listOf(weights, setting, foods)
            val incomplete = all.any { it.incomplete }
            Observed(
                value = DogRecord(dog, weights.value, setting.value, session.timeZone, foods.value, incomplete),
                sent = all.all { it.sent },
                current = all.all { it.current },
                incomplete = incomplete,
            )
        }
    }

    override fun newId(): String = firestore.collection("households").document().id

    override suspend fun add(
        session: Session,
        dog: Dog,
        settings: List<SettingValue>,
        weight: Weight,
    ) = write { now ->
        val stamps = stamps(session, now)
        set(dogs(session).document(dog.id), (dog.fields() + stamps).withoutNulls())
        settings.forEach { addSetting(session, dog.id, it, now) }
        set(
            weights(session, dog.id).document(weight.id),
            (weight.fields(session.uid, now) + stamps).withoutNulls(),
        )
    }

    override suspend fun change(
        session: Session,
        change: DogChange,
    ) {
        val fields = changedFields(change.before.fields(), change.after.fields())
        if (fields.isEmpty() && change.settings.isEmpty()) return
        write { now ->
            val dog = dogs(session).document(change.after.id)
            if (fields.isNotEmpty()) update(dog, fields + restamps(session, now))
            change.settings.forEach { addSetting(session, change.after.id, it, now) }
        }
    }

    override suspend fun change(
        session: Session,
        dogId: String,
        change: WeightChange,
    ) {
        if (change.changesNothing) return
        write { now -> put(session, dogId, change, now) }
    }

    private fun WriteBatch.put(
        session: Session,
        dogId: String,
        change: WeightChange,
        now: Timestamp,
    ) {
        val weights = weights(session, dogId)
        val after = change.after.fields(session.uid, now)
        val before = change.before
        if (before == null) {
            set(weights.document(change.after.id), (after + stamps(session, now)).withoutNulls())
        } else {
            update(
                weights.document(before.id),
                changedFields(before.fields(session.uid, now), after) + restamps(session, now),
            )
        }
        change.confirm?.let { kept ->
            val yes = checkNotNull(kept.decided(true).decision).fields(session.uid, now)
            update(weights.document(kept.id), mapOf("decision" to yes) + restamps(session, now))
        }
    }

    override suspend fun addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
    ) = write { now -> addSetting(session, dogId, value, now) }

    override suspend fun change(
        session: Session,
        dogId: String,
        before: Setting,
        after: Setting,
    ) {
        if (before.deletedAt == after.deletedAt) return
        write { now ->
            val deletedAt = if (after.deletedAt == null) FieldValue.delete() else now
            update(
                settings(session, dogId).document(after.id),
                mapOf("deletedAt" to deletedAt) + restamps(session, now),
            )
        }
    }

    override suspend fun saveFood(
        session: Session,
        dogId: String,
        before: Food?,
        after: Food,
        mix: FoodMix?,
    ) {
        val food = foods(session, dogId).document(after.id)
        write { now ->
            if (before == null) {
                set(food, (after.fields(now) + stamps(session, now)).withoutNulls())
            } else {
                update(food, changedFields(before.fields(now), after.fields(now)) + restamps(session, now))
            }
            if (mix != null) addSetting(session, dogId, mix, now)
        }
    }

    private fun WriteBatch.addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
        now: Timestamp,
    ) {
        set(
            settings(session, dogId).document(),
            value.fields() + mapOf("effectiveFrom" to now) + stamps(session, now),
        )
    }

    private suspend fun write(fill: WriteBatch.(Timestamp) -> Unit) {
        val batch = firestore.batch()
        batch.fill(Timestamp(clock.instant()))
        try {
            batch.commit().await()
        } catch (e: FirebaseException) {
            throw RefusedException(e)
        }
    }

    private fun restamps(
        session: Session,
        now: Timestamp,
    ): Map<String, Any> = mapOf("updatedBy" to session.uid, "updatedAt" to now)

    private fun stamps(
        session: Session,
        now: Timestamp,
    ): Map<String, Any> = restamps(session, now) + mapOf("createdBy" to session.uid, "createdAt" to now)

    private fun Map<String, Any?>.withoutNulls() = filterValues { it != null }
}
