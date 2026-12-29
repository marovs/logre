package logre.app.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import logre.domain.event.Event
import java.time.Clock
import java.time.Instant

class FirestoreEventRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
    private val writes: NotedWrites,
) : EventRepository {
    private fun events(
        session: Session,
        dogId: String,
    ) = firestore.collection("households/${session.householdId}/dogs/$dogId/events")

    override fun observe(
        session: Session,
        dogId: String,
        from: Instant,
    ): Flow<Observed<List<Event>>> {
        val events = events(session, dogId)

        fun since(field: String) =
            events
                .whereGreaterThanOrEqualTo(field, Timestamp(from))
                .observe(events.path, writes.unsettled, { it["type"] in readTypes }, ::eventFrom)
        return with(writes) {
            combine(since("startedAt"), since("deletedAt")) { happened, deleted -> happened.with(deleted) }
                .untilConfirmed(session)
        }
    }

    private fun Observed<List<Event>>.with(more: Observed<List<Event>>) =
        Observed(
            value = (value + more.value).distinctBy { it.id },
            sent = sent && more.sent,
            current = current && more.current,
            incomplete = incomplete || more.incomplete,
            expected = (expected + more.expected).distinctBy { it.id },
            under = under + more.under,
        )

    override fun newId(): String = firestore.collection("households").document().id

    override suspend fun add(
        session: Session,
        dogId: String,
        event: Event,
    ) {
        val stamps = stamps(session).let { it + mapOf("createdBy" to session.uid, "createdAt" to it["updatedAt"]) }
        writes.write(session) { create(events(session, dogId).document(event.id), event.fields() + stamps) }
    }

    override suspend fun correct(
        session: Session,
        dogId: String,
        before: Event,
        after: Event,
    ) {
        val stamps = stamps(session)
        val now = (stamps["updatedAt"] as Timestamp).toInstant()
        val deletedAt = if (before.deleted == after.deleted) before.deletedAt else now.takeIf { after.deleted }
        val changes = before.changesTo(after.copy(deletedAt = deletedAt))
        if (changes.isEmpty()) return
        writes.write(session) {
            changeWithin(events(session, dogId).document(before.id), changes + stamps.mapKeys { listOf(it.key) })
        }
    }

    private fun stamps(session: Session): Map<String, Any> =
        mapOf("updatedBy" to session.uid, "updatedAt" to Timestamp(clock.instant()))
}
