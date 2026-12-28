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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val mutex = Mutex()

    override suspend fun open(): Session =
        mutex.withLock {
            try {
                val saved = settings.data.first()
                val session = saved.toSession() ?: orNoConnection { prepare() }
                if (auth.currentUser?.uid != session.uid) throw AccessLostException()
                if (saved[FOUNDED] != true) {
                    orNoConnection { found(session) }
                    settings.edit { it[FOUNDED] = true }
                }
                session
            } catch (e: FirebaseException) {
                throw e.whileReading()
            } catch (e: IOException) {
                throw AccessLostException(e)
            }
        }

    private suspend fun <T : Any> orNoConnection(block: suspend () -> T): T =
        withTimeoutOrNull(TIMEOUT) { block() } ?: throw NoConnectionException()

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
        val TIMEOUT = 15.seconds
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
