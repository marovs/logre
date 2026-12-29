package logre.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Clock
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

class FirestoreSessions(
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val settings: DataStore<Preferences>,
    private val clock: Clock,
) : Sessions {
    private val firstStart = SharedRun<Session>(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    override suspend fun open(): Session =
        try {
            withTimeoutOrNull(TIMEOUT) { firstStart.join { start() } } ?: throw NoConnectionException()
        } catch (e: FirebaseException) {
            throw e.whileReading()
        } catch (e: IOException) {
            throw AccessLostException(e)
        }

    private suspend fun start(): Session {
        val saved = settings.data.first()
        val session = saved.toSession() ?: prepare()
        if (auth.currentUser?.uid != session.uid) throw AccessLostException()
        if (saved[FOUNDED] != true) {
            foundOrFindFounded(session)
            settings.edit { it[FOUNDED] = true }
        }
        return session
    }

    /** Saves the IDs before anything is created, so a retry finishes the same household. */
    private suspend fun prepare(): Session {
        val uid = auth.currentUser?.uid ?: checkNotNull(auth.signInAnonymously().await().user).uid
        val household = firestore.collection("households").document()
        val session = Session(uid, household.id, ZoneId.systemDefault())
        settings.edit {
            it[UID] = session.uid
            it[HOUSEHOLD_ID] = session.householdId
            it[TIME_ZONE] = session.timeZone.id
        }
        return session
    }

    /** A run left behind when the app was stopped can get there first, and then the rules refuse this one. */
    private suspend fun foundOrFindFounded(session: Session) {
        try {
            found(session)
        } catch (e: FirebaseFirestoreException) {
            if (e.code != PERMISSION_DENIED || !isActiveMember(session)) throw e
        }
    }

    private suspend fun isActiveMember(session: Session): Boolean {
        val member = firestore.document("households/${session.householdId}/members/${session.uid}")
        return member.get(Source.SERVER).await().getString("status") == "active"
    }

    /** A transaction, because an ordinary write would wait in the queue instead of failing without a connection. */
    private suspend fun found(session: Session) {
        val uid = session.uid
        val now = Timestamp(clock.instant())
        val stamps = mapOf("createdBy" to uid, "createdAt" to now, "updatedBy" to uid, "updatedAt" to now)
        val versions = mapOf("schemaVersion" to 1, "minAppVersion" to 1)
        val household = firestore.collection("households").document(session.householdId)
        val member = household.collection("members").document(uid)
        firestore
            .runTransaction { transaction ->
                if (!transaction.get(member).exists()) {
                    transaction.set(
                        household,
                        stamps + versions + mapOf("name" to "Logre", "timeZone" to session.timeZone.id),
                    )
                    transaction.set(member, mapOf("name" to "Logre", "status" to "active", "joinedAt" to now))
                }
            }.await()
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
        val UID = stringPreferencesKey("uid")
        val HOUSEHOLD_ID = stringPreferencesKey("householdId")
        val TIME_ZONE = stringPreferencesKey("timeZone")
        val FOUNDED = booleanPreferencesKey("founded")
    }
}

internal fun FirebaseException.whileReading(): Exception =
    if (this is FirebaseFirestoreException && code == PERMISSION_DENIED) {
        AccessLostException(this)
    } else {
        NoConnectionException(this)
    }
