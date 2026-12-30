package logre.app.dog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.R
import logre.app.clickWhenStill
import logre.app.data.AppClock
import logre.app.data.FirestoreSessions
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.newSettings
import logre.app.ui.LogreTheme
import logre.app.writtenAndRead
import logre.domain.dog.AdultWeight
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

/** What is on the screen when Android rebuilds it, after a rotation or after ending the app in the background. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DogRecreationTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var saved: SavedStateHandle
    private lateinit var viewModel: DogViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun daysAgo(days: Long) = now.minus(days, ChronoUnit.DAYS)

    private fun <T> waiting(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    private fun dogs(at: Instant = AppClock().instant()) = phone.dogs(Clock.fixed(at, session.timeZone))

    private fun add(
        name: String,
        grams: Int,
        days: Long,
    ) = waiting {
        val dog = Dog(name, name, LocalDate.now().minusWeeks(14), Sex.FEMALE, createdAt = daysAgo(days))
        val weight = Weight("first", grams, daysAgo(days), daysAgo(days))
        dogs(daysAgo(days)).add(session, dog, listOf(AdultWeight(7_000, 9_000), LifeStage.Puppy), weight)
    }

    private fun stored(name: String): DogRecord {
        val dog = phone.stored(session, dogs().observeDogs(session)).first { it.id == name }
        return phone.stored(session, dogs().observeRecord(session, dog))
    }

    private fun grams(name: String) = stored(name).weights.map { it.grams }

    private fun newViewModel(): DogViewModel {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        val repository = phone.dogs(AppClock())
        return phones.closeAfterTest(DogViewModel(sessions, repository, phone.follower(), AppClock(), saved))
    }

    @Before
    fun setUp() {
        waiting {
            phone = phones.start()
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), AppClock()).found("Test")
        }
        saved = SavedStateHandle()
    }

    private fun open() {
        viewModel = newViewModel()
        screen.setContent { LogreTheme { Screen() } }
    }

    private var showsWeights by mutableStateOf(false)

    @Composable
    private fun Screen() =
        if (showsWeights) WeightScreen({}, {}, viewModel) else DogScreen({ showsWeights = true }, {}, {}, {}, viewModel)

    /** The view model is lost, and what was saved has been written out and read back. */
    private fun endTheProcess() {
        saved = saved.writtenAndRead()
        viewModel = newViewModel()
        screen.emulateSavedInstanceStateRestore()
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 20_000)

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun field(
        @StringRes label: Int,
    ) = compose.onNode(hasSetTextAction() and hasText(text(label)))

    /** Until the screen has been drawn, the keyboard has the old text, and may put it back. */
    private fun type(
        @StringRes label: Int,
        text: String,
    ) {
        field(label).performTextReplacement(text)
        compose.waitForIdle()
    }

    private fun logFor(name: String) {
        waitFor(text(R.string.about_dog, name))
        tap(text(R.string.log_weight))
        type(R.string.weight, "4,2")
    }

    private fun saveWeight() = compose.clickWhenStill(hasText(text(R.string.save)))

    private fun saveForm() {
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.save)) and isEnabled(), 20_000)
        saveWeight()
    }

    @Test
    fun aWeightTypedBeforeTheAppWasEndedStaysWithItsDog() {
        add("Ada", 4_000, days = 8)
        add("Bob", 4_000, days = 7)
        open()
        waitFor(text(R.string.about_dog, "Ada"))
        tap("Bob")
        logFor("Bob")
        endTheProcess()
        waitFor("4,2")
        saveWeight()
        compose.waitForIdle()
        assertEquals(listOf(4_000), grams("Ada"))
        assertEquals(setOf(4_000, 4_200), grams("Bob").toSet())
    }

    @Test
    fun aWeightBeingTypedStaysWithItsDogWhenAnOlderDogArrives() {
        add("Bob", 4_000, days = 7)
        open()
        logFor("Bob")
        add("Ada", 4_000, days = 8)
        waitFor("Ada")
        compose.onNode(hasSetTextAction() and hasText("4,2")).assertExists()
        saveWeight()
        compose.waitForIdle()
        assertEquals(listOf(4_000), grams("Ada"))
        assertEquals(setOf(4_000, 4_200), grams("Bob").toSet())
    }

    @Test
    fun aFormBelongsToItsDogAndKeepsWhatWasShownWhenTheAppIsEnded() {
        add("Ada", 4_000, days = 8)
        add("Bob", 4_000, days = 7)
        open()
        waitFor(text(R.string.about_dog, "Ada"))
        tap(text(R.string.about_dog, "Ada"))
        type(R.string.name, "Ada II")
        waiting { dogs().addSetting(session, "Ada", AdultWeight(8_000, 10_000)) }
        endTheProcess()
        waitFor("Ada II")
        saveForm()
        waitFor(text(R.string.about_dog, "Ada II"))
        assertEquals("Ada II", stored("Ada").dog.name)
        assertEquals(AdultWeight(8_000, 10_000), stored("Ada").adultWeight)

        tap("Bob")
        waitFor(text(R.string.about_dog, "Bob"))
        tap(text(R.string.about_dog, "Bob"))
        compose.onNode(hasSetTextAction() and hasText("Bob")).assertExists()
    }

    @Test
    fun anOldDraftNeverTurnsUpInAnotherDogsForm() {
        add("Ada", 4_000, days = 8)
        add("Bob", 4_000, days = 7)
        open()
        waitFor(text(R.string.about_dog, "Ada"))
        tap(text(R.string.about_dog, "Ada"))
        endTheProcess()
        compose.waitForIdle()
        if (viewModel.form.value != null) compose.runOnIdle { viewModel.closeForm() }
        waitFor(text(R.string.about_dog, "Ada"))
        tap("Bob")
        waitFor(text(R.string.about_dog, "Bob"))
        tap(text(R.string.about_dog, "Bob"))
        compose.onNode(hasSetTextAction() and hasText("Bob")).assertExists()
        compose.onAllNodes(hasSetTextAction() and hasText("Ada")).assertCountEquals(0)
    }

    @Test
    fun aRotationDoesNotUndoAnotherPersonsCorrection() {
        add("Ada", 3_900, days = 7)
        open()
        waitFor(text(R.string.about_dog, "Ada"))
        tap(text(R.string.weight_and_growth))
        waitFor(text(R.string.weight_in_use))
        tap(text(R.string.weight_in_use))
        tap(text(R.string.change))
        waitFor("3.9")
        val before = stored("Ada").weights.single()
        waiting { dogs().change(session, "Ada", WeightChange(before, before.copy(grams = 4_100))) }
        waitFor(text(R.string.kilos, "4.1"))
        screen.emulateSavedInstanceStateRestore()
        waitFor("3.9")
        saveWeight()
        waitFor(text(R.string.save_anyway))
        compose.onAllNodesWithText(text(R.string.only_yours_saved)).assertCountEquals(1)
        compose.clickWhenStill(hasText(text(R.string.save_anyway)))
        compose.waitUntilDoesNotExist(hasText(text(R.string.save_anyway)), 20_000)
        assertEquals(listOf(4_100), grams("Ada"))
    }

    @Test
    fun anOfflinePhoneDoesNotAskForSettingsItHasNeverRead() {
        add("Ada", 4_000, days = 7)
        val other = phone
        waiting {
            phone = phones.start()
            Admin.setMember(session.householdId, phone.uid, "active")
            session = session.copy(uid = phone.uid)
            dogs().observeDogs(session).first { it.current && it.value.isNotEmpty() }
            phone.firestore.disableNetwork().await()
        }
        open()
        waitFor(text(R.string.others_may_have_changed))
        compose.waitForIdle()
        compose.onAllNodesWithText(text(R.string.settings_missing)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.about_dog, "Ada")).assertCountEquals(0)
        waiting { phone.firestore.enableNetwork().await() }
        waitFor(text(R.string.about_dog, "Ada"))
        phone = other
    }
}
