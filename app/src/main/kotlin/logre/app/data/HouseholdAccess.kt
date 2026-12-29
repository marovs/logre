package logre.app.data

import logre.domain.unsaved.RemovedFrom

/**
 * Only the server's own word that this person was removed counts. A full disk, no connection or a lost sign-in looks
 * like lost access in other places, but never here, because the local copy is cleared on the strength of this.
 */
interface HouseholdAccess {
    /** Asks the server. After a new invite, this is how the phone learns that it is back. */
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
        val isKnownRemoved =
            saved
                .now()
                ?.removedFrom
                .orEmpty()
                .contains(RemovedFrom(session.uid, session.householdId))
        if (isKnownRemoved && access.isRemoved(session)) throw AccessLostException()
        return session
    }
}
