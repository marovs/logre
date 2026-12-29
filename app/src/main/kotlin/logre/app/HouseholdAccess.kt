package logre.app

import kotlinx.coroutines.flow.Flow
import logre.domain.RemovedFrom
import logre.domain.UnsavedLog

/** This phone was removed, and [logs] did not arrive. The local copy is cleared the next time the app starts. */
data class LostAccess(
    val household: RemovedFrom,
    val logs: List<UnsavedLog>,
)

/**
 * Only the server's own word that this person was removed counts. A full disk, no connection or a lost sign-in looks
 * like lost access in other places, but never here, because the local copy is cleared on the strength of this.
 */
interface HouseholdAccess {
    /** Null while this phone has access. Says nothing until the phone can read its own list. */
    fun observeLoss(): Flow<LostAccess?>

    /** Asks the server. Call it also after a new invite, so that the phone learns that it is back. */
    suspend fun isRemoved(session: Session): Boolean
}

/** Asks again on each start, so that a phone that is let back in finds out. */
class CheckedSessions(
    private val sessions: Sessions,
    private val access: HouseholdAccess,
    private val saved: SavedLogs,
) : Sessions {
    override suspend fun open(): Session {
        val session = sessions.open()
        val isKnownRemoved = saved.now()?.removedFrom == RemovedFrom(session.uid, session.householdId)
        if (isKnownRemoved && access.isRemoved(session)) throw AccessLostException()
        return session
    }
}
