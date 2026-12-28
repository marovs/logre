package logre.app

import android.content.Context
import androidx.annotation.StringRes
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.domain.AdultWeight
import logre.domain.Dog
import logre.domain.DogRecord
import logre.domain.LifeStage
import logre.domain.Sex
import logre.domain.Weight
import logre.domain.WeightChange
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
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
    val compose = createComposeRule()

    private val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var saved: SavedStateHandle
    private lateinit var viewModel: DogViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun daysAgo(days: Long) = now.minus(days, ChronoUnit.DAYS)

    private fun <T> waiting(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    private fun dogs(at: Instant = Instant.now()) =
        FirestoreDogRepository(phone.firestore, Clock.fixed(at, session.timeZone))

    private fun add(
        name: String,
        grams: Int,
        days: Long,
    ) = waiting {
        val dog = Dog(name, name, LocalDate.now().minusWeeks(14), Sex.FEMALE, createdAt = daysAgo(days))
        val weight = Weight("first", grams, daysAgo(days), daysAgo(days))
        dogs(daysAgo(days)).add(session, dog, listOf(AdultWeight(7_000, 9_000), LifeStage.Puppy), weight)
    }

    private fun stored(name: String): DogRecord =
        waiting {
            val dog =
                dogs()
                    .observeDogs(session)
                    .first { read -> read.value.any { it.id == name } }
                    .value
                    .first { it.id == name }
            dogs().observeRecord(session, dog).first { it.current && it.sent }.value
        }

    private fun grams(name: String) = stored(name).weights.map { it.grams }

    private fun newViewModel(): DogViewModel {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        val repository = FirestoreDogRepository(phone.firestore, Clock.systemUTC())
        return DogViewModel(sessions, repository, Clock.systemUTC(), saved)
    }

    @Before
    fun setUp() {
        waiting {
            phone = Phone.start()
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), Clock.systemUTC()).open()
        }
        saved = SavedStateHandle()
    }

    private fun open() {
        viewModel = newViewModel()
        screen.setContent { DogScreen(onBack = {}, viewModel) }
    }

    /** The view model is lost, and what was saved has been written out and read back. */
    private fun endTheProcess() {
        saved = SavedStateHandle(saved.keys().associateWith { copy(saved[it]) })
        viewModel = newViewModel()
        screen.emulateSavedInstanceStateRestore()
    }

    private fun copy(value: Any?): Any? {
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { it.writeObject(value) }
        return ObjectInputStream(ByteArrayInputStream(bytes.toByteArray())).use { it.readObject() }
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

    private fun logFor(name: String) {
        waitFor(text(R.string.edit_dog, name))
        tap(text(R.string.log_weight))
        field(R.string.weight).performTextInput("4,2")
    }

    private fun saveWeight() = compose.onNodeWithText(text(R.string.save)).performClick()

    private fun saveForm() = tap(text(R.string.save))

    @Test
    fun aWeightTypedBeforeTheAppWasEndedStaysWithItsDog() {
        add("Ada", 4_000, days = 8)
        add("Bob", 4_000, days = 7)
        open()
        waitFor(text(R.string.edit_dog, "Ada"))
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
        waitFor(text(R.string.edit_dog, "Ada"))
        tap(text(R.string.edit_dog, "Ada"))
        field(R.string.name).performTextReplacement("Ada II")
        waiting { dogs().addSetting(session, "Ada", AdultWeight(8_000, 10_000)) }
        endTheProcess()
        waitFor("Ada II")
        saveForm()
        waitFor(text(R.string.edit_dog, "Ada II"))
        assertEquals("Ada II", stored("Ada").dog.name)
        assertEquals(AdultWeight(8_000, 10_000), stored("Ada").adultWeight)

        tap("Bob")
        waitFor(text(R.string.edit_dog, "Bob"))
        tap(text(R.string.edit_dog, "Bob"))
        compose.onNode(hasSetTextAction() and hasText("Bob")).assertExists()
    }

    @Test
    fun anOldDraftNeverTurnsUpInAnotherDogsForm() {
        add("Ada", 4_000, days = 8)
        add("Bob", 4_000, days = 7)
        open()
        waitFor(text(R.string.edit_dog, "Ada"))
        tap(text(R.string.edit_dog, "Ada"))
        endTheProcess()
        compose.waitForIdle()
        if (viewModel.form.value != null) compose.runOnIdle { viewModel.closeForm() }
        waitFor(text(R.string.edit_dog, "Ada"))
        tap("Bob")
        waitFor(text(R.string.edit_dog, "Bob"))
        tap(text(R.string.edit_dog, "Bob"))
        compose.onNode(hasSetTextAction() and hasText("Bob")).assertExists()
        compose.onAllNodes(hasSetTextAction() and hasText("Ada")).assertCountEquals(0)
    }

    @Test
    fun aRotationDoesNotUndoAnotherPersonsCorrection() {
        add("Ada", 3_900, days = 7)
        open()
        waitFor(text(R.string.edit_dog, "Ada"))
        tap(text(R.string.weight_in_use))
        tap(text(R.string.correct))
        waitFor("3.9")
        val before = stored("Ada").weights.single()
        waiting { dogs().change(session, "Ada", WeightChange(before, before.copy(grams = 4_100))) }
        waitFor("4.1 kg")
        screen.emulateSavedInstanceStateRestore()
        waitFor("3.9")
        saveWeight()
        compose.waitForIdle()
        assertEquals(listOf(4_100), grams("Ada"))
    }

    @Test
    fun anOfflinePhoneDoesNotAskForSettingsItHasNeverRead() {
        add("Ada", 4_000, days = 7)
        val other = phone
        waiting {
            phone = Phone.start()
            Admin.setMember(session.householdId, phone.uid, "active")
            session = session.copy(uid = phone.uid)
            dogs().observeDogs(session).first { it.current && it.value.isNotEmpty() }
            phone.firestore.disableNetwork().await()
        }
        open()
        waitFor(text(R.string.dog_not_current))
        compose.waitForIdle()
        compose.onAllNodesWithText(text(R.string.settings_missing)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.edit_dog, "Ada")).assertCountEquals(0)
        waiting { phone.firestore.enableNetwork().await() }
        waitFor(text(R.string.edit_dog, "Ada"))
        phone = other
    }
}
