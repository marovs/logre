package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import logre.domain.dog.BodyCheck
import java.time.Clock

/** The writes return and throw as those of [DogRepository]. */
interface BodyCheckRepository {
    /**
     * Answers at once and never says that access is lost: null means that they haven't been read, or with
     * [Observed.incomplete] that they can't be.
     */
    fun observe(
        session: Session,
        dogId: String,
    ): Flow<Observed<List<BodyCheck>?>>

    fun newId(): String

    suspend fun add(
        session: Session,
        dogId: String,
        check: BodyCheck,
    )

    suspend fun setDeleted(
        session: Session,
        dogId: String,
        check: BodyCheck,
        deleted: Boolean,
    )
}

class FirestoreBodyCheckRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
    private val writes: NotedWrites,
) : BodyCheckRepository {
    private fun checks(
        session: Session,
        dogId: String,
    ) = firestore.collection("households/${session.householdId}/dogs/$dogId/bodyChecks")

    override fun observe(
        session: Session,
        dogId: String,
    ): Flow<Observed<List<BodyCheck>?>> =
        with(writes) {
            checks(session, dogId).observe(writes.unsettled, read = ::bodyCheckFrom).untilConfirmed(session)
        }.orUnread()

    override fun newId(): String = firestore.collection("households").document().id

    override suspend fun add(
        session: Session,
        dogId: String,
        check: BodyCheck,
    ) = writes.write(session) {
        val now = Timestamp(clock.instant())
        val created = mapOf("createdBy" to session.uid, "createdAt" to now)
        create(checks(session, dogId).document(check.id), check.fields() + created + stamps(session, now))
    }

    override suspend fun setDeleted(
        session: Session,
        dogId: String,
        check: BodyCheck,
        deleted: Boolean,
    ) = writes.write(session) {
        val now = Timestamp(clock.instant())
        change(
            checks(session, dogId).document(check.id),
            mapOf("deletedAt" to now.takeIf { deleted }) + stamps(session, now),
        )
    }

    private fun stamps(
        session: Session,
        now: Timestamp,
    ): Map<String, Any?> = mapOf("updatedBy" to session.uid, "updatedAt" to now)
}

/** The server can refuse them alone, when its rules are older than the app. That says nothing about the household. */
internal fun Flow<Observed<List<BodyCheck>>>.orUnread(): Flow<Observed<List<BodyCheck>?>> =
    map<_, Observed<List<BodyCheck>?>> { it }
        .onStart { emit(Observed(null, sent = true, current = false, incomplete = false)) }
        .catch {
            if (it !is AccessLostException) throw it
            emit(Observed(null, sent = true, current = true, incomplete = true))
        }

internal fun bodyCheckFrom(
    id: String,
    stored: Map<String, Any?>,
): BodyCheck? =
    readable {
        BodyCheck(
            id = id,
            score = stored.whole("score"),
            checkedAt = stored.time("checkedAt"),
            note = stored["note"] as String?,
            createdAt = stored.time("createdAt"),
            deleted = stored["deletedAt"] != null,
            changedAt = stored.time("updatedAt"),
            changedBy = stored["updatedBy"] as String?,
        )
    }

internal fun BodyCheck.fields(): Map<String, Any?> =
    mapOf("score" to score, "checkedAt" to Timestamp(checkedAt), "note" to note)
