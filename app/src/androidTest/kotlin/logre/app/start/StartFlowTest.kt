package logre.app.start

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import logre.app.Phone
import logre.app.Phones
import logre.app.R
import logre.app.clickWhenStill
import logre.app.data.AppClock
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.newSettings
import logre.app.ui.LogreTheme
import logre.app.writtenAndRead
import logre.domain.household.InviteCode
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/** The screens a new phone goes through, against the server. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class StartFlowTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private val clock = AppClock()
    private val settings: DataStore<Preferences> = newSettings()
    private lateinit var phone: Phone
    private lateinit var saved: SavedStateHandle
    private lateinit var viewModel: StartViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun <T> waiting(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    private fun newViewModel() = StartViewModel(FirestoreSessions(phone.auth, phone.firestore, settings, clock), saved)

    @Before
    fun setUp() {
        phone = phones.create()
        saved = SavedStateHandle()
        viewModel = newViewModel()
        screen.setContent { LogreTheme { StartScreen(viewModel) { Text("In ${it.session.householdId}") } } }
        waitFor(text(R.string.welcome))
        keepTheConnectionFresh()
    }

    /** The app's own sign-in is never tried again here, and fails if the auth emulator closes an idle connection. */
    private fun keepTheConnectionFresh() = waiting { phones.start() }

    private fun endTheProcess() {
        saved = saved.writtenAndRead()
        viewModel = newViewModel()
        screen.emulateSavedInstanceStateRestore()
    }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 30_000)

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    /** At the bottom of the form, outside what scrolls. */
    private fun save(
        @StringRes id: Int,
    ) = compose.clickWhenStill(hasText(text(id)))

    private fun type(
        @StringRes label: Int,
        value: String,
    ) = compose.onNode(hasSetTextAction() and hasText(text(label))).performScrollTo().performTextReplacement(value)

    @Test
    fun aHouseholdIsFoundedUnderYourOwnName() {
        tap(R.string.found_household)
        save(R.string.found_now)
        waitFor(text(R.string.name_problem))
        type(R.string.your_name, "Ann")
        save(R.string.found_now)
        waitFor("In ")
        val session = waiting { FirestoreSessions(phone.auth, phone.firestore, settings, clock).open() }
        val members =
            waiting { FirestoreMemberRepository(phone.firestore, clock).observe(session).first { it.current } }
        check(members.value.single().name == "Ann")
    }

    @Test
    fun whatWasTypedToJoinSurvivesThatAndroidEndsTheAppAndAWrongCode() {
        val (home, code) =
            waiting {
                val ann = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Ann")
                session to FirestoreMemberRepository(ann.firestore, clock).invite(session).code
            }
        tap(R.string.join_household)
        type(R.string.invite_code, "123")
        type(R.string.your_name, "Bo")
        save(R.string.join_now)
        waitFor(text(R.string.invite_code_problem))

        type(R.string.invite_code, InviteCode.new().grouped)
        save(R.string.join_now)
        waitFor(text(R.string.join_wrong_code))

        type(R.string.invite_code, code.grouped.lowercase())
        endTheProcess()
        waitFor(text(R.string.join_now))
        compose.onAllNodesWithText("Bo").assertCountEquals(1)
        save(R.string.join_now)
        waitFor(text(R.string.joined))
        endTheProcess()
        waitFor(text(R.string.joined))
        tap(R.string.go_to_today)
        waitFor("In ${home.householdId}")
    }
}
