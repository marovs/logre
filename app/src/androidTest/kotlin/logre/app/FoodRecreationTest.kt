package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import logre.domain.Amount
import logre.domain.BagReading
import logre.domain.DogRecord
import logre.domain.savedMealSlots
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Forms about food that Android ends the app under. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FoodRecreationTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private val clock = Clock.systemUTC()
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var saved: SavedStateHandle
    private lateinit var viewModel: FoodViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun <T> waiting(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    private fun newViewModel(): FoodViewModel {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        return FoodViewModel(sessions, FirestoreDogRepository(phone.firestore, clock), clock, saved)
    }

    private fun puppy(name: String) = Samples.puppy(clock.today(session), session.timeZone, name)

    private fun stored(name: String): DogRecord =
        waiting {
            FirestoreDogRepository(phone.firestore, clock)
                .observeRecord(session, puppy(name).dog)
                .first { it.current && it.sent }
                .value
        }

    @Before
    fun setUp() {
        waiting {
            phone = phones.start()
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            for (name in listOf("Ada", "Bob")) phone.firestore.store(session, puppy(name))
        }
        saved = SavedStateHandle()
        viewModel = newViewModel()
        screen.setContent { FoodScreen(onBack = {}, onJoin = {}, viewModel) }
        viewModel.select("Bob")
        waitFor("Bob")
        waitFor(text(R.string.change_amount))
    }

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
    ) = compose.onNode(hasSetTextAction() and hasText(text(label))).performScrollTo()

    private fun saveForm() {
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.save)) and isEnabled(), 20_000)
        tap(text(R.string.save))
        compose.waitForIdle()
    }

    @Test
    fun aHalfTypedFoodComesBackAndIsSavedForItsDog() {
        tap(text(R.string.add_another_food))
        field(R.string.food_name).performTextInput("New food")
        tap(text(R.string.dry_food))
        endTheProcess()
        waitFor("New food")
        field(R.string.energy).performTextInput("3900")
        saveForm()
        assertEquals(listOf("Dry test", "New food", "Wet test"), stored("Bob").foods.map { it.name }.sorted())
        assertEquals(2, stored("Ada").foods.size)
    }

    @Test
    fun anAmountIsConfirmedForTheDogItWasTypedFor() {
        tap(text(R.string.change_amount))
        tap(text(R.string.amount_pinned))
        field(R.string.kcal_per_day).performTextInput("60")
        saveForm()
        tap(text(R.string.amount_is_meant))
        endTheProcess()
        waitFor(text(R.string.amount_unusual))
        saveForm()
        assertEquals(Amount.Pinned(60), stored("Bob").amount)
        assertEquals(Amount.Calculated(0), stored("Ada").amount)
    }

    @Test
    fun anOpenFormTellsWhatSomebodyElseChangedBeforeItReplacesIt() {
        tap(text(R.string.change_amount))
        waiting {
            FirestoreDogRepository(phone.firestore, clock).addSetting(session, "Bob", Amount.Calculated(-10))
            phone.firestore.waitForPendingWrites().await()
        }
        endTheProcess()
        val theirs = text(R.string.changed_meanwhile, text(R.string.amount_percent_less, 10))
        waitFor(theirs)
        waitFor("447\u00A0kcal")
        saveForm()
        assertEquals(Amount.Calculated(-10), stored("Bob").amount)
        tap(text(R.string.save_anyway))
        compose.waitForIdle()
        assertEquals(Amount.Calculated(0), stored("Bob").amount)
    }

    @Test
    fun aFoodFormSaysThatBothFiguresFromTheBagAreReplaced() {
        val bob = puppy("Bob")
        val dry = bob.foods.first { it.id == "dry" }
        val read = dry.copy(bag = BagReading(170, 3_400, clock.today(session)))
        compose.runOnIdle { viewModel.open("Bob", FoodForm.Kind.FOOD, dry) }
        waitFor(text(R.string.bag_grams))
        waiting { FirestoreDogRepository(phone.firestore, clock).saveFood(session, "Bob", dry, read) }
        waitFor(text(R.string.only_yours_saved))
        compose.onAllNodes(hasText(text(R.string.bag_replaced))).assertCountEquals(0)
        field(R.string.bag_grams).performTextInput("180")
        waitFor(text(R.string.bag_replaced))
    }

    @Test
    fun changedMealsComeBackAsTyped() {
        tap(text(R.string.change_meals))
        compose.onNode(hasSetTextAction() and hasText("40")).performScrollTo().performTextReplacement("45")
        compose.onNode(hasSetTextAction() and hasText("35")).performScrollTo().performTextReplacement("30")
        endTheProcess()
        waitFor(text(R.string.sum, 100))
        saveForm()
        assertEquals(listOf(45, 30, 25), stored("Bob").savedMealSlots?.slots?.map { it.percent })
        assertEquals(listOf(40, 35, 25), stored("Ada").savedMealSlots?.slots?.map { it.percent })
    }
}
