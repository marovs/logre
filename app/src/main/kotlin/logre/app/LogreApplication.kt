package logre.app

import android.app.Application
import androidx.datastore.preferences.preferencesDataStore
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.time.Clock
import java.time.Duration
import java.time.temporal.ChronoUnit

private val Application.settings by preferencesDataStore("settings")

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
    lateinit var closedNotices: ClosedNotices
        private set

    /** Firestore cuts times to microseconds, so a finer one would differ from itself once it is stored. */
    val clock: Clock = Clock.tick(Clock.systemUTC(), Duration.of(1, ChronoUnit.MICROS))

    override fun onCreate() {
        super.onCreate()
        installedAt = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        val firebase = Backend.connect(this)
        val firestore = FirebaseFirestore.getInstance(firebase)
        val saved = FirestoreSessions(FirebaseAuth.getInstance(firebase), firestore, settings, clock)
        sessions = saved
        households = saved
        meals = FirestoreMealRepository(firestore, clock)
        members = FirestoreMemberRepository(firestore, clock)
        dogs = FirestoreDogRepository(firestore, clock)
        closedNotices = SavedClosedNotices(settings)
    }
}
