package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import logre.domain.dog.Dog
import logre.domain.dog.DogChange
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.stored
import logre.domain.food.Food
import java.time.Clock

class FirestoreDogRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
    private val writes: NotedWrites,
) : DogRepository {
    private fun <T> Flow<Observed<T>>.untilConfirmed(session: Session) = with(writes) { untilConfirmed(session) }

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
        dogs(session).observe(read = ::dogFrom).untilConfirmed(session).map { read ->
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
            settings(session, dog.id).observe(writes.unsettled, { it["kind"] in readKinds }, ::settingFrom)
        return combine(
            weights(session, dog.id).observe(writes.unsettled, read = ::weightFrom),
            settings,
            foods(session, dog.id).observe(writes.unsettled, read = ::foodFrom),
            dogs(session).observe(writes.unsettled, read = ::dogFrom),
        ) { weights, setting, foods, dogs ->
            val all = listOf(weights, setting, foods)
            val incomplete = all.any { it.incomplete }
            val stored = DogRecord(dog, weights.value, setting.value, session.timeZone, foods.value, incomplete)
            Observed(
                value = stored,
                sent = all.all { it.sent },
                current = all.all { it.current },
                incomplete = incomplete,
                expected =
                    stored.copy(
                        dog = dogs.expected.find { it.id == dog.id } ?: dog,
                        weights = weights.expected,
                        settings = setting.expected,
                        foods = foods.expected,
                    ),
                under = (all + dogs).flatMap { it.under }.toSet(),
            )
        }.untilConfirmed(session)
    }

    override fun newId(): String = firestore.collection("households").document().id

    override suspend fun add(
        session: Session,
        dog: Dog,
        settings: List<SettingValue>,
        weight: Weight,
    ) = write(session) { now ->
        val stamps = stamps(session, now)
        create(dogs(session).document(dog.id), dog.fields() + stamps)
        settings.forEach { addSetting(session, dog.id, it, now) }
        create(
            weights(session, dog.id).document(weight.id),
            weight.copy(usedBefore = emptyList()).fields(session.uid, now) + stamps,
        )
    }

    override suspend fun change(
        session: Session,
        change: DogChange,
    ) {
        val fields = changedFields(change.before.fields(), change.after.fields())
        if (fields.isEmpty() && change.settings.isEmpty()) return
        write(session) { now ->
            val dog = dogs(session).document(change.after.id)
            if (fields.isNotEmpty()) change(dog, fields + restamps(session, now))
            change.settings.forEach { addSetting(session, change.after.id, it, now) }
        }
    }

    override suspend fun change(
        session: Session,
        dogId: String,
        change: WeightChange,
    ) {
        if (change.changesNothing) return
        write(session) { now -> put(session, dogId, change, now) }
    }

    private fun Writes.put(
        session: Session,
        dogId: String,
        change: WeightChange,
        now: Timestamp,
    ) {
        val weights = weights(session, dogId)
        val stored = change.stored(session.uid, now.toInstant())
        val after = stored.after.fields(session.uid, now)
        val before = change.before
        if (before == null) {
            create(weights.document(change.after.id), after + stamps(session, now))
        } else {
            change(
                weights.document(before.id),
                changedFields(before.fields(session.uid, now), after) + restamps(session, now),
            )
        }
        change.confirm?.let { kept ->
            val yes = checkNotNull(stored.confirm).fields(session.uid, now)
            change(
                weights.document(kept.id),
                changedFields(kept.fields(session.uid, now), yes) + restamps(session, now),
            )
        }
    }

    override suspend fun addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
    ) = write(session) { now -> addSetting(session, dogId, value, now) }

    override suspend fun change(
        session: Session,
        dogId: String,
        before: Setting,
        after: Setting,
    ) {
        if (before.deletedAt == after.deletedAt) return
        write(session) { now ->
            val deletedAt = if (after.deletedAt == null) null else now
            change(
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
        write(session) { now ->
            if (before == null) {
                create(food, after.fields(now) + stamps(session, now))
            } else {
                change(food, changedFields(before.fields(now), after.fields(now)) + restamps(session, now))
            }
            if (mix != null) addSetting(session, dogId, mix, now)
        }
    }

    private fun Writes.addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
        now: Timestamp,
    ) {
        create(
            settings(session, dogId).document(),
            value.fields() + mapOf("effectiveFrom" to now) + stamps(session, now),
        )
    }

    private suspend fun write(
        session: Session,
        fill: Writes.(Timestamp) -> Unit,
    ) = writes.write(session) { fill(Timestamp(clock.instant())) }

    private fun restamps(
        session: Session,
        now: Timestamp,
    ): Map<String, Any> = mapOf("updatedBy" to session.uid, "updatedAt" to now)

    private fun stamps(
        session: Session,
        now: Timestamp,
    ): Map<String, Any> = restamps(session, now) + mapOf("createdBy" to session.uid, "createdAt" to now)
}
