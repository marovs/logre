package logre.app

import android.app.Application
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import logre.app.data.AppClock
import logre.app.data.AppVersions
import logre.app.data.BodyCheckRepository
import logre.app.data.CheckedSessions
import logre.app.data.ClosedNotices
import logre.app.data.Contacts
import logre.app.data.CopiedSettings
import logre.app.data.DogRepository
import logre.app.data.EventRepository
import logre.app.data.FirestoreBodyCheckRepository
import logre.app.data.FirestoreDogRepository
import logre.app.data.FirestoreEventRepository
import logre.app.data.FirestoreMealRepository
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.data.HouseholdVersions
import logre.app.data.Households
import logre.app.data.LocalCopy
import logre.app.data.MealRepository
import logre.app.data.MemberRepository
import logre.app.data.NotedWrites
import logre.app.data.PhoneTime
import logre.app.data.SavedClosedNotices
import logre.app.data.SavedLogs
import logre.app.data.Sessions
import logre.app.data.StoredChanges
import logre.app.data.StoredContacts
import logre.app.data.UnsavedLogsFile
import logre.app.ui.installedAt
import java.time.Clock
import kotlin.time.Duration.Companion.seconds

private val Application.settingsCopy by preferencesDataStore(
    name = "settings-copy",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
private val Application.unsaved by dataStore("unsaved", UnsavedLogsFile)
private val Application.lastContact by preferencesDataStore(
    name = "contact",
    corruptionHandler = ReplaceFileCorruptionHandler { StoredContacts.lost() },
)

class LogreApplication : Application() {
    lateinit var sessions: Sessions
        private set
    lateinit var households: Households
        private set
    lateinit var meals: MealRepository
        private set
    lateinit var events: EventRepository
        private set
    lateinit var dogs: DogRepository
        private set
    lateinit var bodyChecks: BodyCheckRepository
        private set
    lateinit var members: MemberRepository
        private set
    lateinit var writes: NotedWrites
        private set
    lateinit var closedNotices: ClosedNotices
        private set
    lateinit var contacts: Contacts
        private set
    lateinit var versions: AppVersions
        private set

    val clock: Clock = AppClock()

    override fun onCreate() {
        super.onCreate()
        val installed = packageManager.getPackageInfo(packageName, 0)
        installedAt = installed.lastUpdateTime
        val firebase = Backend.connect(this)
        val firestore = FirebaseFirestore.getInstance(firebase)
        val auth = FirebaseAuth.getInstance(firebase)
        val logs = SavedLogs(unsaved)
        val savedContacts = StoredContacts(lastContact)
        val localCopy = LocalCopy(noBackupFilesDir.resolve("clear-local-copy"), savedContacts)
        if (localCopy.isToBeCleared) {
            runBlocking { withTimeoutOrNull(5.seconds) { localCopy.clearIfAsked(firestore, logs) } }
        }
        val settings =
            CopiedSettings(settingsCopy) { onDamage ->
                PreferenceDataStoreFactory.create(onDamage) { preferencesDataStoreFile("settings") }
            }
        writes = NotedWrites(auth, firestore, logs, localCopy, clock) { ConfirmWorker.schedule(this) }
        val started = FirestoreSessions(auth, firestore, settings, clock, settings::repair) { writes.isRemoved(it) }
        households = started
        sessions = CheckedSessions(started, writes, logs)
        meals = FirestoreMealRepository(firestore, clock, writes)
        events = FirestoreEventRepository(firestore, clock, writes)
        members = FirestoreMemberRepository(firestore, clock)
        dogs = FirestoreDogRepository(firestore, clock, writes, StoredChanges(lastContact))
        bodyChecks = FirestoreBodyCheckRepository(firestore, clock, writes)
        closedNotices = SavedClosedNotices(settings)
        contacts = Contacts(savedContacts, PhoneTime(clock, contentResolver)::now)
        versions = HouseholdVersions(firestore, settings, clock, installed.longVersionCode)
    }
}
