package logre.app.start

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import logre.app.Backend
import logre.app.R
import logre.app.data.AppClock
import logre.app.data.CopiedSettings
import logre.app.data.FirestoreSessions
import logre.app.ui.LogreTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.util.UUID

/** From a damaged file to what the person sees, with everything in between as in the app. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DamagedSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file by lazy { folder.root.resolve("settings.preferences_pb") }
    private val copy by lazy { folder.root.resolve("copy.preferences_pb") }

    private fun settings(process: Job): CopiedSettings {
        val scope = CoroutineScope(Dispatchers.IO + process)
        val kept =
            PreferenceDataStoreFactory.create(
                ReplaceFileCorruptionHandler {
                    emptyPreferences()
                },
                scope = scope,
            ) { copy }
        return CopiedSettings(kept) { PreferenceDataStoreFactory.create(it, scope = scope) { file } }
    }

    @Before
    fun setUp() =
        runBlocking {
            val before = Job()
            settings(before).updateData {
                preferencesOf(
                    stringPreferencesKey("uid") to "ann",
                    stringPreferencesKey("householdId") to "home",
                    stringPreferencesKey("timeZone") to "Europe/Oslo",
                    longPreferencesKey("joinedAt") to 7L,
                )
            }
            before.cancelAndJoin()
        }

    private fun start() {
        val firebase = Backend.connect(context, name = UUID.randomUUID().toString())
        val settings = settings(Job())
        val auth = FirebaseAuth.getInstance(firebase)
        val firestore = FirebaseFirestore.getInstance(firebase)
        val sessions = FirestoreSessions(auth, firestore, settings, AppClock(), settings::repair)
        val viewModel = StartViewModel(sessions, SavedStateHandle())
        compose.setContent {
            LogreTheme { StartScreen(viewModel) { Text("In ${it.session.householdId} since ${it.joinedAt}") } }
        }
    }

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), 10_000)

    private fun text(
        @StringRes id: Int,
    ) = context.getString(id)

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    @Test
    fun settingsThatCanBeReadNeedNothing() {
        start()
        waitFor("In home since 7")
    }

    @Test
    fun settingsThatCannotBeReadComeBackFromTheCopy() {
        file.writeText("not a file of settings")
        start()
        waitFor(text(R.string.settings_damaged_copy))
        compose.onNodeWithText(text(R.string.no_storage_help)).assertDoesNotExist()
        tap(R.string.use_copy)
        waitFor("In home since 7")
    }

    @Test
    fun aFileThatWasCutToNothingIsNotANewPhone() {
        file.writeBytes(ByteArray(0))
        start()
        waitFor(text(R.string.settings_damaged_copy))
        compose.onNodeWithText(text(R.string.welcome)).assertDoesNotExist()
        tap(R.string.use_copy)
        waitFor("In home since 7")
    }

    @Test
    fun withoutACopyThePersonIsToldBeforeThePhoneIsAsNew() {
        file.writeText("not a file of settings")
        copy.writeText("nor is this")
        start()
        waitFor(text(R.string.settings_damaged_no_copy))
        tap(R.string.set_up_again)
        waitFor(text(R.string.welcome))
    }
}
