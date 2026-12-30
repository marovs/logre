package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import logre.domain.dog.BodyCheck
import java.time.Clock

/** The writes return and throw as those of [DogRepository]. */
interface BodyCheckRepository {
    /**
     * Answers at once and never fails: null means that they haven't been read, or with [Observed.incomplete] that they
     * can't be.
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
    ): Flow<Observed<List<BodyCheck>?>> {
        val checks = checks(session, dogId)
        return with(writes) {
            checks.readings(read = ::bodyCheckFrom).untilConfirmed(session, setOf(checks.path))
        }.unreadAtFirst().unreadIfItFails()
    }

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
