package logre.app

import android.app.Application
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.Duration
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

private val Application.settings by preferencesDataStore("settings")
private val Application.unsaved by preferencesDataStore(
    name = "unsaved",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class LogreApplication : Application() {
    lateinit var sessions: Sessions
        private set
    lateinit var households: Households
        private set
    lateinit var meals: MealRepository
        private set
    lateinit var dogs: DogRepository
        private set
    lateinit var members: MemberRepository
        private set
    lateinit var writes: NotedWrites
        private set
    lateinit var closedNotices: ClosedNotices
        private set

    /** Firestore cuts times to microseconds, so a finer one would differ from itself once it is stored. */
    val clock: Clock = Clock.tick(Clock.systemUTC(), Duration.of(1, ChronoUnit.MICROS))

    override fun onCreate() {
        super.onCreate()
        installedAt = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        val firebase = Backend.connect(this)
        val firestore = FirebaseFirestore.getInstance(firebase)
        val auth = FirebaseAuth.getInstance(firebase)
        val logs = SavedLogs(unsaved)
        val localCopy = LocalCopy(noBackupFilesDir.resolve("clear-local-copy"))
        if (localCopy.isToBeCleared) {
            runBlocking { withTimeoutOrNull(5.seconds) { localCopy.clearIfAsked(firestore, logs) } }
        }
        writes = NotedWrites(auth, firestore, logs, localCopy, clock) { ConfirmWorker.schedule(this) }
        val started = FirestoreSessions(auth, firestore, settings, clock) { writes.isRemoved(it) }
        households = started
        sessions = CheckedSessions(started, writes, logs)
        meals = FirestoreMealRepository(firestore, clock, writes)
        members = FirestoreMemberRepository(firestore, clock)
        dogs = FirestoreDogRepository(firestore, clock, writes)
        closedNotices = SavedClosedNotices(settings)
    }
}
