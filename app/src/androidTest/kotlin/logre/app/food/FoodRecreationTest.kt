package logre.app.food

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.R
import logre.app.Samples
import logre.app.SlowDisk
import logre.app.clickWhenStill
import logre.app.data.AppClock
import logre.app.data.FirestoreSessions
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.newSettings
import logre.app.scrollAndClickWhenStill
import logre.app.ui.LogreTheme
import logre.app.waitUntilConfirmed
import logre.app.waitingFor
import logre.app.writtenAndRead
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.food.BagReading
import logre.domain.food.savedMealSlots
import logre.domain.unsaved.UnsavedLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Forms about food that Android ends the app under. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FoodRecreationTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private var clock: Clock = AppClock()
    private val disk = SlowDisk()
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
        return phones.closeAfterTest(FoodViewModel(sessions, phone.dogs(clock), phone.follower(clock), clock, saved))
    }

    private fun puppy(name: String) = Samples.puppy(clock.today(session), session.timeZone, name)

    private fun record(name: String) = phone.dogs(clock).observeRecord(session, puppy(name).dog)

    private fun stored(name: String): DogRecord = phone.stored(session, record(name))

    @Before
    fun setUp() {
        waiting {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            for (name in listOf("Ada", "Bob")) phone.store(session, puppy(name))
        }
        saved = SavedStateHandle()
        viewModel = newViewModel()
        screen.setContent { LogreTheme { FoodScreen(onBack = {}, onJoin = {}, viewModel) } }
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

    /** Without a touch, which misses the button while the keyboard slides in. */
    private fun saveForm() {
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.save)) and isEnabled(), 20_000)
        compose.onNodeWithText(text(R.string.save)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun aHalfTypedFoodComesBackAndIsSavedForItsDog() {
        tap(text(R.string.add_another_food))
        field(R.string.food_name).performTextInput("New food")
        compose.scrollAndClickWhenStill(hasText(text(R.string.dry_food)))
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
        val isMeant = hasText(text(R.string.amount_is_meant))
        compose.scrollAndClickWhenStill(isMeant)
        compose.onNode(isMeant).assertIsOn()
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
            val other = phones.start()
            Admin.setMember(session.householdId, other.uid, "active")
            other.dogs(clock).addSetting(session.copy(uid = other.uid), "Bob", Amount.Calculated(-10))
        }
        endTheProcess()
        val theirs = text(R.string.changed_meanwhile, text(R.string.amount_percent_less, 10))
        waitFor(theirs)
        waitFor("447\u00A0kcal")
        saveForm()
        assertEquals(Amount.Calculated(-10), stored("Bob").amount)
        compose.clickWhenStill(hasText(text(R.string.save_anyway)))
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
        waiting { phone.dogs(clock).saveFood(session, "Bob", dry, read) }
        waitFor(text(R.string.changed_by_myself, "").trim())
        waitFor(text(R.string.only_yours_saved))
        compose.onAllNodes(hasText(text(R.string.bag_replaced))).assertCountEquals(0)
        field(R.string.bag_grams).performTextInput("180")
        waitFor(text(R.string.bag_replaced))
    }

    @Test
    fun aReadAfterATapWaitsForAWriteThatHasNotBeenNotedYet() {
        tap(text(R.string.change_amount))
        tap(text(R.string.amount_pinned))
        field(R.string.kcal_per_day).performTextInput("450")
        disk.hold()
        saveForm()
        val read = CoroutineScope(Dispatchers.IO).async { stored("Bob").amount }
        repeat(3) { assertEquals(Amount.Calculated(0), waiting { record("Bob").first { it.current } }.value.amount) }
        assertTrue(read.isActive)
        disk.release()
        assertEquals(Amount.Pinned(450), waiting { read.await() })
    }

    private fun changeMeals() {
        tap(text(R.string.change_meals))
        compose.onNode(hasSetTextAction() and hasText("40")).performScrollTo().performTextReplacement("45")
        compose.onNode(hasSetTextAction() and hasText("35")).performScrollTo().performTextReplacement("30")
    }

    private fun isNotSynced() = hasText(text(R.string.not_synced))

    private fun heightOf(text: String) =
        compose
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .positionInRoot.y

    @Test
    fun aChangeIsNotSyncedFromTheTapUntilItIsConfirmedAndNothingMoves() {
        compose.onNode(isNotSynced()).assertDoesNotExist()
        changeMeals()
        disk.hold()
        saveForm()
        compose.waitUntilExactlyOneExists(isNotSynced(), 20_000)
        waitFor(text(R.string.meals))
        val before = heightOf(text(R.string.meals))
        disk.release()
        phone.writes.waitUntilConfirmed(session)
        compose.waitUntilDoesNotExist(isNotSynced(), 20_000)
        waitFor("45")
        assertEquals(before, heightOf(text(R.string.meals)))
    }

    @Test
    fun aRefusedChangeIsNoLongerWaiting() {
        clock = Clock.offset(AppClock(), Duration.ofDays(3))
        endTheProcess()
        waitFor(text(R.string.change_meals))
        changeMeals()
        disk.hold()
        saveForm()
        compose.waitUntilExactlyOneExists(isNotSynced(), 20_000)
        disk.release()
        phone.writes.waitUntilConfirmed(session)
        assertEquals(listOf(UnsavedLog.State.LOST), waiting { phone.saved.now() }?.logs?.map { it.state })
        compose.waitUntilDoesNotExist(isNotSynced(), 20_000)
        waitFor("40")
    }

    @Test
    fun aFormOpenedAgainAtOnceShowsWhatWasSavedAndTellsWhenItWasNotNoted() {
        changeMeals()
        disk.hold()
        saveForm()
        compose.waitUntilExactlyOneExists(isNotSynced(), 20_000)
        waitFor(text(R.string.meals))
        compose
            .onNode(
                hasText("40", substring = true) and hasText(text(R.string.breakfast), substring = true),
            ).assertExists()
        tap(text(R.string.change_meals))
        compose.onNode(hasSetTextAction() and hasText("45")).performScrollTo().assertExists()
        compose.onNode(hasSetTextAction() and hasText("30")).performScrollTo().assertExists()
        disk.fail()
        waitFor(text(R.string.earlier_not_saved, "").trim())
        saveForm()
        compose.clickWhenStill(hasText(text(R.string.save_anyway)))
        compose.waitForIdle()
        assertEquals(listOf(45, 30, 25), stored("Bob").savedMealSlots?.slots?.map { it.percent })
    }

    @Test
    fun losingAccessWhileTheScreenIsOpenIsToldAndNoted() {
        Admin.setMember(session.householdId, session.uid, "removed")
        compose.runOnIdle { viewModel.select("Ada") }
        waitFor(text(R.string.access_lost))
        waitingFor("the removal to be noted") {
            phone.saved.observe().first { it?.removedFrom.orEmpty().isNotEmpty() }
        }
        assertTrue(phone.localCopy.isToBeCleared)
    }

    @Test
    fun changedMealsComeBackAsTyped() {
        changeMeals()
        endTheProcess()
        waitFor(text(R.string.sum, 100))
        saveForm()
        assertEquals(listOf(45, 30, 25), stored("Bob").savedMealSlots?.slots?.map { it.percent })
        assertEquals(listOf(40, 35, 25), stored("Ada").savedMealSlots?.slots?.map { it.percent })
    }

    @Test
    fun aHalfPlannedFoodChangeComesBackAndIsSavedForItsDog() {
        tap(text(R.string.start_food_change))
        compose.onAllNodes(hasText("Dry test"))[0].performScrollTo().performClick()
        compose.onAllNodes(hasText("Wet test"))[1].performScrollTo().performClick()
        endTheProcess()
        field(R.string.number_of_days).performTextInput("7")
        waitFor(text(R.string.day_by_day))
        saveForm()
        val tomorrow = clock.today(session).plusDays(1)
        val part = stored("Bob").foodMix?.parts?.first()
        assertEquals(FoodPart("dry", 70, FoodChange.Running("wet", tomorrow, 7)), part)
        assertEquals(puppy("Ada").foodMix, stored("Ada").foodMix)
    }

    /** Somebody else starts a change while the form is away. Saving can't put a second one on top of it. */
    @Test
    fun aFoodChangeThatSomebodyElseHasStartedMeanwhileIsNotReplaced() {
        tap(text(R.string.start_food_change))
        compose.onAllNodes(hasText("Dry test"))[0].performScrollTo().performClick()
        compose.onAllNodes(hasText("Wet test"))[1].performScrollTo().performClick()
        field(R.string.number_of_days).performTextInput("7")
        val change = FoodChange.Running("wet", clock.today(session), 12)
        val theirs = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))
        waiting {
            val other = phones.start()
            Admin.setMember(session.householdId, other.uid, "active")
            other.dogs(clock).addSetting(session.copy(uid = other.uid), "Bob", theirs)
        }
        endTheProcess()
        waitFor(text(R.string.already_changing))
        saveForm()
        assertEquals(theirs, stored("Bob").foodMix)
    }
}
