package logre.app

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class Member(
    val uid: String,
    val name: String,
    /** Removed members keep their name in the history. */
    val isActive: Boolean,
)

interface MemberRepository {
    fun observe(session: Session): Flow<List<Member>>
}

class FirestoreMemberRepository(
    private val firestore: FirebaseFirestore,
) : MemberRepository {
    override fun observe(session: Session): Flow<List<Member>> =
        firestore
            .collection("households/${session.householdId}/members")
            .observe { uid, stored -> readable { Member(uid, stored["name"] as String, stored["status"] == "active") } }
            .map { it.value }
}
