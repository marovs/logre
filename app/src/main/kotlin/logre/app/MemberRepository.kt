package logre.app

import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import logre.domain.INVITE_LASTS
import logre.domain.InviteCode
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

data class Member(
    val uid: String,
    val name: String,
    /** Removed members keep their name in the history. */
    val isActive: Boolean,
    val joinedAt: Instant = Instant.EPOCH,
    /** The invite they came in with. */
    val invite: InviteCode? = null,
)

/** An invite made on this phone. Kept in memory only. */
data class NewInvite(
    val code: InviteCode,
    val expiresAt: Instant,
)

interface MemberRepository {
    fun observe(session: Session): Flow<Observed<List<Member>>>

    /** Returns once the server has answered, which offline may be never. */
    suspend fun rename(
        session: Session,
        name: String,
    )

    /** Needs a connection, like [invite], and can be repeated if it fails. */
    suspend fun remove(
        session: Session,
        uid: String,
    )

    /** With [replacing], that member is removed in the same step. */
    suspend fun invite(
        session: Session,
        replacing: String? = null,
    ): NewInvite
}

/** Removals and invites are transactions, because they must fail without a connection instead of waiting in a queue. */
class FirestoreMemberRepository(
    private val firestore: FirebaseFirestore,
    private val clock: Clock,
) : MemberRepository {
    private fun member(
        session: Session,
        uid: String,
    ) = firestore.document("households/${session.householdId}/members/$uid")

    override fun observe(session: Session): Flow<Observed<List<Member>>> =
        firestore.collection("households/${session.householdId}/members").observe { uid, stored ->
            readable {
                Member(
                    uid = uid,
                    name = stored["name"] as String,
                    isActive = stored["status"] == "active",
                    joinedAt = stored.time("joinedAt"),
                    invite = (stored["inviteCode"] as String?)?.let(InviteCode::from),
                )
            }
        }

    override suspend fun rename(
        session: Session,
        name: String,
    ) {
        try {
            member(session, session.uid).update("name", name).await()
        } catch (e: FirebaseException) {
            throw RefusedException(e)
        }
    }

    override suspend fun remove(
        session: Session,
        uid: String,
    ) = online { transaction ->
        val member = member(session, uid)
        if (transaction.isActive(member)) transaction.remove(member, session)
    }

    override suspend fun invite(
        session: Session,
        replacing: String?,
    ): NewInvite {
        val household = firestore.document("households/${session.householdId}")
        val replaced = replacing?.let { member(session, it) }
        val invite = NewInvite(InviteCode.new(), clock.instant() + INVITE_LASTS)
        online { transaction ->
            val makerCode = transaction.get(member(session, session.uid)).getString("inviteCode")
            val fields =
                mapOf(
                    "householdId" to session.householdId,
                    "householdName" to transaction.get(household).getString("name"),
                    "createdBy" to session.uid,
                    "expiresAt" to Timestamp(invite.expiresAt),
                ) + listOfNotNull(makerCode?.let { "makerCode" to it })
            if (replaced != null && transaction.isActive(replaced)) transaction.remove(replaced, session)
            transaction.set(firestore.collection("invites").document(invite.code.secret), fields)
        }
        return invite
    }

    /** Somebody else may have removed the member already. */
    private fun Transaction.isActive(member: DocumentReference) = get(member).getString("status") == "active"

    private fun Transaction.remove(
        member: DocumentReference,
        session: Session,
    ) {
        val now = Timestamp(clock.instant())
        update(member, mapOf("status" to "removed", "removedBy" to session.uid, "removedAt" to now))
    }

    /** The errors have no cause, because it may mention an invite's code. */
    private suspend fun online(block: (Transaction) -> Unit) {
        try {
            withTimeoutOrNull(TIMEOUT) { firestore.runTransaction { block(it) }.await() }
                ?: throw NoConnectionException()
        } catch (e: FirebaseException) {
            throw if (e.whileReading() is AccessLostException) RefusedException() else NoConnectionException()
        }
    }

    private companion object {
        val TIMEOUT = 30.seconds
    }
}
