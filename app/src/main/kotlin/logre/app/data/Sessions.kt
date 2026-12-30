package logre.app.data

import kotlinx.coroutines.flow.Flow
import logre.domain.household.InviteCode
import logre.domain.household.JoinProblem
import java.io.Serializable
import java.time.ZoneId

data class Session(
    val uid: String,
    val householdId: String,
    val timeZone: ZoneId,
) : Serializable

interface Sessions {
    /** The household this phone has founded or joined. Works offline. */
    suspend fun open(): Session
}

/** What this phone remembers about its household. */
sealed interface SavedHousehold {
    data object None : SavedHousehold

    /** Somebody chose to start a household, but the server may not know it yet. */
    data class Unfinished(
        val name: String?,
    ) : SavedHousehold

    data class Present(
        val session: Session,
        /** Another one each time the phone joins, also when it comes back to the same household. */
        val joinedAt: Long,
    ) : SavedHousehold
}

/** Founding and joining never run at the same time. */
interface Households {
    val saved: Flow<SavedHousehold>

    /** Safe to repeat after a failure: it finishes the household it started and never founds a second one. */
    @IgnorableReturnValue
    suspend fun found(name: String): Session

    /** Safe to repeat after a failure: if the phone got in the first time, that is found out. */
    @IgnorableReturnValue
    suspend fun join(
        code: InviteCode,
        name: String,
    ): Session

    /** The way on from [StorageException.damage]. Brings back the household, or makes the phone as new. */
    suspend fun repair()
}

class NoConnectionException(
    cause: Throwable? = null,
) : Exception(cause)

class AccessLostException(
    cause: Throwable? = null,
) : Exception(cause)

/** Nothing was sent, because the phone couldn't note it. */
class NotNotedException(
    cause: Throwable? = null,
) : Exception(cause)

/** The phone can't read or save its own files, most likely because it is full. */
class StorageException(
    cause: Throwable,
) : Exception(cause) {
    /** Null when it may help to try again. */
    val damage = cause as? DamagedSettings
}

class RefusedException(
    cause: Throwable? = null,
) : Exception(cause)

/** Has no cause, because the server's own error may mention the code. */
class JoinException(
    val problem: JoinProblem,
) : Exception(problem.name)
