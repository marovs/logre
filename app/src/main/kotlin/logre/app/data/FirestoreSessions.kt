package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import logre.domain.household.Invite
import logre.domain.household.InviteCode
import logre.domain.household.JoinProblem
import logre.domain.household.whyRefused
import java.io.IOException
import java.time.Clock
import java.time.DateTimeException
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

private val UID = stringPreferencesKey("uid")
private val HOUSEHOLD_ID = stringPreferencesKey("householdId")
private val TIME_ZONE = stringPreferencesKey("timeZone")

/** Also one that hasn't been founded yet. Once saved, it is only ever replaced by another one. */
internal fun Preferences.hasHousehold(): Boolean = listOf(UID, HOUSEHOLD_ID, TIME_ZONE).all { it in this }

private sealed interface Start {
    data class Found(
        val name: String,
    ) : Start

    data class Join(
        val code: InviteCode,
        val name: String,
    ) : Start
}

class FirestoreSessions(
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val settings: DataStore<Preferences>,
    private val clock: Clock,
    private val repairSettings: suspend () -> Unit = {},
    /** The phone may have been removed from this household before. */
    private val onJoined: suspend (Session) -> Unit = {},
) : Sessions,
    Households {
    private val starts =
        SharedRun<Start, Session>(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { request ->
            when (request) {
                is Start.Found -> foundHousehold(request.name)
                is Start.Join -> joinHousehold(request.code, request.name)
            }
        }

    override val saved: Flow<SavedHousehold> =
        settings.data
            .map { it.toSaved() }
            .distinctUntilChanged()
            .catch { throw if (it is IOException) StorageException(it) else it }

    override suspend fun open(): Session {
        val present = storing { settings.data.first() }.toSaved() as? SavedHousehold.Present
        val session = checkNotNull(present) { "Nobody has chosen to start or join a household" }.session
        if (auth.currentUser?.uid != session.uid) throw AccessLostException()
        return session
    }

    /** The household isn't in use before someone still waits for it. Whoever gave up waiting may join another one. */
    override suspend fun found(name: String): Session =
        try {
            storing {
                val session = waitFor(Start.Found(name))
                settings.edit {
                    if (it[JOINING] != null || it.toSession() != session) {
                        throw JoinException(JoinProblem.HAS_HOUSEHOLD)
                    }
                    it[FOUNDED] = true
                }
                session
            }
        } catch (e: FirebaseException) {
            throw e.whileReading()
        }

    override suspend fun join(
        code: InviteCode,
        name: String,
    ): Session =
        try {
            storing { waitFor(Start.Join(code, name)) }
        } catch (e: FirebaseException) {
            throw if (e.whileReading() is AccessLostException) AccessLostException() else NoConnectionException()
        }

    override suspend fun repair() = storing(repairSettings)

    private suspend fun waitFor(request: Start): Session =
        withTimeoutOrNull(TIMEOUT) { starts.join(request) } ?: throw NoConnectionException()

    private suspend fun <T> storing(block: suspend () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            throw StorageException(e)
        }

    /** Saves the IDs before anything is created, so a retry finishes the same household. */
    private suspend fun foundHousehold(name: String): Session {
        settings.data
            .first()
            .presentUnlessJoined()
            ?.let { return it }
        val uid = identity()
        val new = Session(uid, firestore.collection("households").document().id, ZoneId.systemDefault())
        val saved =
            settings.edit {
                if (it.toSaved() is SavedHousehold.Present) return@edit
                if (it[UID] != uid) it.save(new)
                it[NAME] = name
                it.remove(JOINING)
            }
        saved.presentUnlessJoined()?.let { return it }
        val session = checkNotNull(saved.toSession())
        foundOrFindFounded(session, name)
        return session
    }

    private fun Preferences.presentUnlessJoined(): Session? {
        val present = toSaved() as? SavedHousehold.Present ?: return null
        if (this[JOINED_AT] != null) throw JoinException(JoinProblem.HAS_HOUSEHOLD)
        return present.session
    }

    private suspend fun identity(): String =
        auth.currentUser?.uid ?: checkNotNull(auth.signInAnonymously().await().user).uid

    /** A run left behind when the app was stopped can get there first, and then the rules refuse this one. */
    private suspend fun foundOrFindFounded(
        session: Session,
        name: String,
    ) {
        try {
            found(session, name)
        } catch (e: FirebaseFirestoreException) {
            if (e.code != PERMISSION_DENIED || !isActiveMember(session)) throw e
            found(session, name)
        }
    }

    private suspend fun isActiveMember(session: Session): Boolean {
        val member = firestore.document("households/${session.householdId}/members/${session.uid}")
        return member.get(Source.SERVER).await().getString("status") == "active"
    }

    /**
     * A transaction, because an ordinary write would wait in the queue instead of failing without a connection. An
     * earlier attempt may have got there under another name.
     */
    private suspend fun found(
        session: Session,
        name: String,
    ) {
        val uid = session.uid
        val now = Timestamp(clock.instant())
        val stamps = mapOf("createdBy" to uid, "createdAt" to now, "updatedBy" to uid, "updatedAt" to now)
        val versions = mapOf("schemaVersion" to 1, "minAppVersion" to 1)
        val household = firestore.collection("households").document(session.householdId)
        val member = household.collection("members").document(uid)
        firestore
            .runTransaction { transaction ->
                val known = transaction.get(member)
                if (known.getString("status") == "active" && known.getString("name") != name) {
                    transaction.update(member, "name", name)
                }
                if (!known.exists()) {
                    transaction.set(
                        household,
                        stamps + versions + mapOf("name" to "Logre", "timeZone" to session.timeZone.id),
                    )
                    transaction.set(member, mapOf("name" to name, "status" to "active", "joinedAt" to now))
                }
            }.await()
    }

    /** Saves something first, so that a full phone fails before the invite is used. */
    private suspend fun joinHousehold(
        code: InviteCode,
        name: String,
    ): Session {
        val before = settings.edit { it[JOINING] = clock.millis() }.toSaved() as? SavedHousehold.Present
        val inUse = before?.session?.takeIf { it.uid == auth.currentUser?.uid && isActiveMember(it) }
        val uid = identity()
        val householdId = claim(code, uid, name, inUse?.householdId)
        val session = Session(uid, householdId, timeZoneOf(householdId))
        onJoined(session)
        settings.edit {
            if (it.toSaved() as? SavedHousehold.Present != before) throw JoinException(JoinProblem.HAS_HOUSEHOLD)
            it.save(session)
            it[NAME] = name
            it[JOINED_AT] = maxOf(clock.millis(), (it[JOINED_AT] ?: 0) + 1)
            it.remove(FOUNDED)
            it.remove(JOINING)
        }
        return session
    }

    /** Reads the invite only in transactions, because nothing they read is kept on the phone or mentioned in the log. */
    private suspend fun claim(
        code: InviteCode,
        uid: String,
        name: String,
        householdInUse: String?,
    ): String {
        val invite = firestore.collection("invites").document(code.secret)
        try {
            return firestore
                .runTransaction { transaction ->
                    val stored = transaction.get(invite)
                    val householdId = stored.getString("householdId") ?: throw JoinException(JoinProblem.WRONG_CODE)
                    if (householdInUse != null && householdInUse != householdId) {
                        throw JoinException(JoinProblem.HAS_HOUSEHOLD)
                    }
                    val member = firestore.document("households/$householdId/members/$uid")
                    val known = transaction.get(member)
                    if (known.getString("status") != "active") {
                        if (stored.getString("usedBy") != null) throw JoinException(JoinProblem.USED)
                        val now = Timestamp(clock.instant())
                        val fields =
                            mapOf("name" to name, "status" to "active", "joinedAt" to now, "inviteCode" to code.secret)
                        if (known.exists()) transaction.update(member, fields) else transaction.set(member, fields)
                        transaction.update(invite, mapOf("usedBy" to uid, "usedAt" to now))
                    }
                    householdId
                }.await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code != PERMISSION_DENIED) throw e
            val stored = firestore.runTransaction { it.get(invite) }.await()
            throw JoinException(whyRefused(stored.toInvite(), clock.instant()))
        }
    }

    private fun DocumentSnapshot.toInvite(): Invite? {
        return Invite(
            householdId = getString("householdId") ?: return null,
            expiresAt = getTimestamp("expiresAt")?.toInstant() ?: return null,
            isUsed = getString("usedBy") != null,
        )
    }

    private suspend fun timeZoneOf(householdId: String): ZoneId {
        val household = firestore.document("households/$householdId").get(Source.SERVER).await()
        try {
            return ZoneId.of(household.getString("timeZone").orEmpty())
        } catch (_: DateTimeException) {
            throw JoinException(JoinProblem.UNREADABLE)
        }
    }

    private fun MutablePreferences.save(session: Session) {
        this[UID] = session.uid
        this[HOUSEHOLD_ID] = session.householdId
        this[TIME_ZONE] = session.timeZone.id
    }

    private fun Preferences.toSaved(): SavedHousehold {
        val session = toSession()
        val joinedAt = this[JOINED_AT]
        return when {
            session == null -> SavedHousehold.None
            joinedAt != null || this[FOUNDED] == true -> SavedHousehold.Present(session, joinedAt ?: 0)
            this[JOINING] != null -> SavedHousehold.None
            else -> SavedHousehold.Unfinished(this[NAME])
        }
    }

    private fun Preferences.toSession(): Session? {
        return Session(
            uid = this[UID] ?: return null,
            householdId = this[HOUSEHOLD_ID] ?: return null,
            timeZone = ZoneId.of(this[TIME_ZONE] ?: return null),
        )
    }

    private companion object {
        val TIMEOUT = 30.seconds
        val NAME = stringPreferencesKey("name")

        /** The household was founded, and is in use. */
        val FOUNDED = booleanPreferencesKey("founded")

        /** The household was joined, and is in use. */
        val JOINED_AT = longPreferencesKey("joinedAt")

        /** The person has tried to join since the last founding, so an unfinished one is given up. */
        val JOINING = longPreferencesKey("joining")
    }
}

internal fun FirebaseException.whileReading(): Exception =
    if (this is FirebaseFirestoreException && code == PERMISSION_DENIED) {
        AccessLostException(this)
    } else {
        NoConnectionException(this)
    }
