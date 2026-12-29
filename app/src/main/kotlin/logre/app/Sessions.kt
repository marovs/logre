package logre.app

import java.io.Serializable
import java.time.ZoneId

data class Session(
    val uid: String,
    val householdId: String,
    val timeZone: ZoneId,
) : Serializable

interface Sessions {
    /** Safe to repeat after a failure: it finishes the household it started and never founds a second one. */
    suspend fun open(): Session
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

class RefusedException(
    cause: Throwable? = null,
) : Exception(cause)
