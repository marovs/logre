package logre.app

import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import logre.domain.Dog
import logre.domain.DogChange
import logre.domain.DogRecord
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

    /** Leaves out the skeleton's placeholder, which goes away together with the fixed dinner. */
    override fun observeDogs(session: Session): Flow<Observed<List<Dog>>> =
        dogs(session).observe { id, stored -> dogFrom(id, stored) }.map { read ->
            Observed(
                value =
                    read.value
                        .filter { it.id != session.dogId && !it.deleted }
                        .sortedWith(compareBy({ it.createdAt }, { it.id })),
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
        return combine(weights(session, dog.id).observe(read = ::weightFrom), settings) { weights, setting ->
            Observed(
                value = DogRecord(dog, weights.value, setting.value, session.timeZone),
                sent = weights.sent && setting.sent,
                current = weights.current && setting.current,
                incomplete = weights.incomplete || setting.incomplete,
            )
        }
    }

    private fun <T : Any> CollectionReference.observe(
        isUsed: (Map<String, Any?>) -> Boolean = { true },
        read: (String, Map<String, Any?>) -> T?,
    ): Flow<Observed<List<T>>> =
        snapshots(MetadataChanges.INCLUDE)
            .map { it.read(isUsed, read) }
            .catch { throw if (it is FirebaseException) it.whileReading() else it }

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
