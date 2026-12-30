package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import com.google.firebase.FirebaseException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import logre.domain.household.SAME_FOOD_SINCE
import logre.domain.household.isTooOld
import logre.domain.household.newMinAppVersion
import java.io.IOException
import java.time.Clock

/** Whether this app works out the same food as the others in the household. */
interface AppVersions {
    /** Works offline once the phone has heard that it is too old. */
    fun isTooOld(session: Session): Flow<Boolean>

    /** Listens to what the household asks for, and makes it ask for more if this app works out other food. */
    suspend fun follow(session: Session)
}

class HouseholdVersions(
    private val firestore: FirebaseFirestore,
    private val settings: DataStore<Preferences>,
    private val clock: Clock,
    private val version: Long,
    private val sameFoodSince: Long = SAME_FOOD_SINCE,
) : AppVersions {
    /** Also what a full phone couldn't save. */
    private val heard = MutableStateFlow(emptyMap<String, Long>())

    private fun key(session: Session) = longPreferencesKey("minAppVersion ${session.householdId}")

    private fun household(session: Session) = firestore.document("households/${session.householdId}")

    override fun isTooOld(session: Session): Flow<Boolean> =
        combine(settings.data.catch { emit(emptyPreferences()) }, heard) { saved, now ->
            isTooOld(version, now[session.householdId] ?: saved[key(session)] ?: 0)
        }.distinctUntilChanged()

    /** Ends when the server says no. The pages tell about that. */
    override suspend fun follow(session: Session) =
        household(session).snapshots(MetadataChanges.INCLUDE).catch { }.collect { household ->
            val asked = household.get("minAppVersion") as? Long ?: return@collect
            note(session, asked)
            val isFromServer = !household.metadata.isFromCache && !household.metadata.hasPendingWrites()
            if (isFromServer && newMinAppVersion(asked, sameFoodSince) != null) raise(session)
        }

    private suspend fun note(
        session: Session,
        asked: Long,
    ) {
        heard.value += session.householdId to asked
        try {
            settings.edit { it[key(session)] = asked }
        } catch (_: IOException) {
            return
        }
    }

    /** If it fails, the next answer from the server or the next start tries again. */
    private suspend fun raise(session: Session) {
        try {
            firestore
                .runTransaction { transaction ->
                    val asked = transaction.get(household(session)).get("minAppVersion") as? Long ?: 0
                    val needed = newMinAppVersion(asked, sameFoodSince) ?: return@runTransaction
                    val now = Timestamp(clock.instant())
                    transaction.update(
                        household(session),
                        mapOf("minAppVersion" to needed, "updatedBy" to session.uid, "updatedAt" to now),
                    )
                }.await()
        } catch (_: FirebaseException) {
            return
        }
    }
}
