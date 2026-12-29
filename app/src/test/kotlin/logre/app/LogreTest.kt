package logre.app

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import logre.app.data.AccessLostException
import logre.app.data.LogKeeper
import logre.app.data.SavedHousehold
import logre.app.data.Session
import logre.app.data.Unsaved
import logre.app.dog.DogState
import logre.app.dog.DogViewModel
import logre.app.food.FoodForm
import logre.app.food.FoodState
import logre.app.food.FoodViewModel
import logre.app.household.HouseholdViewModel
import logre.app.today.TodayState
import logre.app.today.TodayViewModel
import logre.app.ui.LogreTheme
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnsavedLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Moving around between the parts, with everything but the server. */
@RunWith(AndroidJUnit4::class)
class LogreTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val day = LocalDate.of(2026, 12, 28)
    private val sessions = FakeSessions(session)
    private val stored = FakeDogs(clock).also { it.records.value = listOf(fedPuppy("Ada", day)) }
    private val logs =
        object : LogKeeper {
            val unsaved = MutableStateFlow(Unsaved())

            override fun observe() = unsaved

            override fun tryAgain(id: String) = Unit

            override fun forget(id: String) = Unit
        }
    private var saved = List(4) { SavedStateHandle() }
    private lateinit var today: TodayViewModel
    private lateinit var dogs: DogViewModel
    private lateinit var food: FoodViewModel
    private lateinit var household: HouseholdViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun start() {
        val contacts = FakeContacts(clock, SystemClock::uptimeMillis).follow()
        val closed = FakeClosedNotices()
        today = TodayViewModel(sessions, stored, FakeMeals(), FakeMembers(), closed, contacts, clock, saved[0])
        dogs = DogViewModel(sessions, stored, clock, saved[1])
        food = FoodViewModel(sessions, stored, clock, saved[2])
        household = HouseholdViewModel(sessions, FakeMembers(), clock, saved[3])
    }

    @Before
    fun setUp() = start()

    private fun show() {
        val present = SavedHousehold.Present(session, joinedAt = 1)
        screen.setContent {
            LogreTheme { Logre(present, logs, {}, "home", today, dogs, food, household) }
        }
        waitFor { shownToday() != null }
    }

    private fun waitFor(isSo: () -> Boolean) = compose.waitUntil(5_000) { isSo() }

    private fun shownToday() = (today.state.value as? TodayState.Ready)?.shown?.record

    private fun shownDog() = (dogs.state.value as? DogState.Ready)?.shown

    private fun shownFood() = (food.state.value as? FoodState.Ready)?.record

    private fun endTheProcess() {
        saved = saved.map { it.writtenAndRead() }
        start()
        screen.emulateSavedInstanceStateRestore()
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private val isInBar =
        SemanticsMatcher("is in the bar") { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }

    private fun bar() = compose.onAllNodes(isInBar)

    private fun choose(part: Part) {
        bar()[part.ordinal].performClick()
        compose.waitForIdle()
        assertIsOn(part)
        waitUntilRead(part)
    }

    private fun waitUntilRead(part: Part) =
        when (part) {
            Part.TODAY -> waitFor { shownToday() != null }
            Part.DOG -> waitFor { shownDog() != null || shownFood() != null }
            Part.HOUSEHOLD -> Unit
        }

    private fun assertIsOn(part: Part) {
        bar().assertCountEquals(Part.entries.size)
        bar()[part.ordinal].assertIsSelected()
        compose.onAllNodes(isInBar and isNotSelected()).assertCountEquals(Part.entries.size - 1)
    }

    private fun back() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun arrow() = compose.onNodeWithContentDescription(text(R.string.back)).performClick()

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun placeOf(text: String) =
        compose
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .positionInRoot.y

    private fun assertFoodIsShown(isShown: Boolean = true) {
        compose.waitForIdle()
        compose.onAllNodes(hasText(text(R.string.add_another_food))).assertCountEquals(if (isShown) 1 else 0)
    }

    @Test
    fun backFromEachPartGoesToTodayAndThereItLeavesTheApp() {
        show()
        assertIsOn(Part.TODAY)
        for (part in listOf(Part.DOG, Part.HOUSEHOLD)) {
            choose(part)
            back()
            assertIsOn(Part.TODAY)
        }
        choose(Part.DOG)
        choose(Part.HOUSEHOLD)
        back()
        assertIsOn(Part.TODAY)
        assertEquals(false, compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    private fun assertCanBeGivenWithoutScrolling(meals: Int) {
        val barAt =
            bar()[0]
                .fetchSemanticsNode()
                .boundsInRoot.top
        val button = compose.onAllNodes(hasText(text(R.string.mark_given)))[meals - 1].fetchSemanticsNode()
        val bottom = button.positionInRoot.y + button.size.height
        assertTrue("$bottom is under the bar at $barAt", bottom <= barAt)
    }

    /** What a phone of 914 dp has left between Android's own bars. */
    @Test
    @Config(qualifiers = "+nb-w360dp-h866dp")
    fun allThreeMealsCanBeGivenWithoutScrollingOnANarrowPhone() {
        show()
        assertIsOn(Part.TODAY)
        assertCanBeGivenWithoutScrolling(meals = 3)
    }

    @Test
    @Config(qualifiers = "+nb-w360dp-h866dp", fontScale = 2f)
    fun theFirstMealCanBeGivenWithoutScrollingWithTheLargestText() {
        show()
        assertIsOn(Part.TODAY)
        assertCanBeGivenWithoutScrolling(meals = 1)
    }

    @Test
    fun foodGoesBackToWhereItWasOpened() {
        show()
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        assertFoodIsShown()
        assertIsOn(Part.DOG)
        arrow()
        assertIsOn(Part.TODAY)
        choose(Part.DOG)
        assertFoodIsShown(false)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        back()
        assertIsOn(Part.DOG)
        assertFoodIsShown(false)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun eachPartIsAsItWasLeftWhenThePersonComesBack() {
        show()
        choose(Part.DOG)
        val lastOnDog = text(R.string.add_another_dog)
        compose.onNodeWithText(lastOnDog).performScrollTo()
        val dogAt = placeOf(lastOnDog)
        choose(Part.HOUSEHOLD)
        val lastInHousehold = text(R.string.wrong_household)
        compose.onNodeWithText(lastInHousehold).performScrollTo()
        val householdAt = placeOf(lastInHousehold)
        choose(Part.DOG)
        assertEquals(dogAt, placeOf(lastOnDog))
        choose(Part.TODAY)
        choose(Part.HOUSEHOLD)
        assertEquals(householdAt, placeOf(lastInHousehold))
        endTheProcess()
        assertIsOn(Part.HOUSEHOLD)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun foodStaysOpenBehindTheBarButOpensAtTheTopAnotherTime() {
        show()
        choose(Part.DOG)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        val first = text(R.string.foods)
        val top = placeOf(first)
        compose.onNodeWithText(text(R.string.change_amount)).performScrollTo()
        val scrolled = placeOf(first)
        assert(scrolled < top)
        choose(Part.TODAY)
        choose(Part.DOG)
        assertEquals(scrolled, placeOf(first))
        back()
        tap(text(R.string.food_and_meals))
        compose.waitForIdle()
        assertEquals(top, placeOf(first))
    }

    @Test
    fun theSameDogIsShownInEveryPart() {
        stored.records.value += fedPuppy("Bea", day)
        show()
        tap("Bea")
        choose(Part.HOUSEHOLD)
        choose(Part.DOG)
        assertEquals("Bea", shownDog()?.dog?.name)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood()?.dog?.name == "Bea" }
        choose(Part.TODAY)
        assertEquals("Bea", shownToday()?.dog?.name)
        tap("Ada")
        waitFor { shownToday()?.dog?.name == "Ada" }
        choose(Part.DOG)
        assertFoodIsShown(false)
        waitFor { shownDog()?.dog?.name == "Ada" }
        tap("Bea")
        waitFor { shownDog()?.dog?.name == "Bea" }
        choose(Part.HOUSEHOLD)
        choose(Part.TODAY)
        waitFor { shownToday()?.dog?.name == "Bea" }
    }

    @Test
    fun theBarHasTheNameOfTheOnlyDog() {
        show()

        fun assertCalled(name: String) {
            compose.waitForIdle()
            compose.onAllNodes(isInBar and hasText(name)).assertCountEquals(1)
        }
        assertCalled("Ada")
        stored.records.value += fedPuppy("Bea", day)
        assertCalled(text(R.string.dogs))
        choose(Part.DOG)
        stored.records.value = stored.records.value.take(1)
        assertCalled("Ada")
        choose(Part.HOUSEHOLD)
        assertCalled("Ada")
        endTheProcess()
        assertCalled("Ada")
        choose(Part.TODAY)
        stored.records.value = emptyList()
        assertCalled(text(R.string.dogs))
    }

    @Test
    fun theBarIsHiddenInFormsAndComesBackAfterwards() {
        show()

        fun assertHiddenWhile(
            open: () -> Unit,
            close: () -> Unit,
        ) {
            open()
            compose.waitForIdle()
            bar().assertCountEquals(0)
            close()
            compose.waitForIdle()
            bar().assertCountEquals(Part.entries.size)
        }
        assertHiddenWhile({ today.open("Ada", checkNotNull(shownMeal())) }, ::back)
        choose(Part.DOG)
        assertHiddenWhile(dogs::startAdding, ::arrow)
        assertHiddenWhile({ dogs.startEditing("Ada", reviewsAdultWeight = false) }, ::back)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        for (kind in FoodForm.Kind.entries) assertHiddenWhile({ food.open("Ada", kind) }, ::back)
        assertFoodIsShown()
    }

    private val lost =
        ToldLog(UnsavedLog("id", "ann", "home", clock.now, session.timeZone, emptyList()), ToldLog.Reason.LOST)

    @Test
    fun whatWasNotSavedStandsRightAboveTheBarAndMovesNeitherItNorTheMeals() {
        show()

        fun bounds() = bar().fetchSemanticsNodes().map { it.boundsInRoot }

        fun meals() =
            compose
                .onAllNodes(hasText(text(R.string.mark_given)))
                .fetchSemanticsNodes()
                .map { it.positionInRoot }
        val (barAt, mealsAt) = bounds() to meals()
        assertEquals(3, mealsAt.size)
        logs.unsaved.value = Unsaved(listOf(lost, lost.copy(log = lost.log.copy(id = "other"))))
        val line = compose.onNodeWithText(text(R.string.see)).fetchSemanticsNode().boundsInRoot
        val gap = barAt.first().top - line.bottom
        assert(gap in 0f..compose.density.run { 16.dp.toPx() }) { "$gap" }
        assertEquals(barAt to mealsAt, bounds() to meals())
        choose(Part.HOUSEHOLD)
        compose.onNodeWithText(text(R.string.see)).assertExists()
        logs.unsaved.value = Unsaved()
        assertEquals(barAt, bounds())
        choose(Part.TODAY)
        assertEquals(mealsAt, meals())
    }

    private fun touch(button: SemanticsNodeInteraction) {
        val at = button.fetchSemanticsNode().boundsInWindow.center
        compose.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, at.x, at.y, 0)
                compose.activity.window.decorView
                    .dispatchTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private fun pass() = SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 1_000)

    private fun onBack(does: OnBackPressedDispatcher.() -> Unit) {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.does() }
        compose.waitForIdle()
    }

    /** A preview of Today while swiping would make the guard count from before the person let go. */
    @Test
    fun aTapRightAfterASlowSwipeBackLogsNothing() {
        show()
        choose(Part.DOG)
        onBack { dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT)) }
        onBack { dispatchOnBackProgressed(BackEventCompat(400f, 900f, 0.9f, BackEventCompat.EDGE_LEFT)) }
        pass()
        onBack { onBackPressed() }
        assertIsOn(Part.TODAY)
        val given = compose.onAllNodes(hasText(text(R.string.mark_given)))[0]
        touch(given)
        assertEquals(emptyList<Any>(), checkNotNull(shownMeal()).meal.entries)
        pass()
        touch(given)
        assertEquals(1, checkNotNull(shownMeal()).meal.entries.size)
    }

    @Test
    fun aSecondTapWhereSaveWasDoesNotChangeThePage() {
        show()
        choose(Part.DOG)
        dogs.startAdding()
        back()
        touch(bar()[0])
        assertIsOn(Part.DOG)
        pass()
        touch(bar()[0])
        assertIsOn(Part.TODAY)
        touch(bar()[2])
        assertIsOn(Part.HOUSEHOLD)
    }

    private fun shownMeal() = (today.state.value as? TodayState.Ready)?.shown?.meals?.first()

    @Test
    fun aFormIsStillOpenWithWhatWasTypedAfterAndroidHasEndedTheApp() {
        show()
        choose(Part.DOG)
        dogs.startEditing("Ada", reviewsAdultWeight = false)
        val name = hasSetTextAction() and hasText(text(R.string.name))
        compose.onNode(name).performTextReplacement("Ada II")
        endTheProcess()
        bar().assertCountEquals(0)
        compose.onAllNodes(name and hasText("Ada II")).assertCountEquals(1)
        back()
        compose.onNodeWithText(text(R.string.discard_question)).assertExists()
        compose.onNodeWithText(text(R.string.discard)).performClick()
        assertIsOn(Part.DOG)
    }

    @Test
    fun aDialogIsStillOpenWithWhatWasTypedAfterAndroidHasEndedTheApp() {
        show()
        choose(Part.HOUSEHOLD)
        tap(text(R.string.name_and_me, "Ann"))
        compose.onNode(hasSetTextAction()).performTextReplacement("Anna")
        endTheProcess()
        compose.onAllNodes(hasSetTextAction() and hasText("Anna")).assertCountEquals(1)
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        assertIsOn(Part.HOUSEHOLD)
    }

    @Test
    fun aPhoneWithoutAccessShowsNeitherTheBarNorTheDog() {
        sessions.fails = AccessLostException()
        val present = SavedHousehold.Present(session, joinedAt = 1)
        screen.setContent {
            LogreTheme { Logre(present, logs, {}, "home", today, dogs, food, household) }
        }
        waitFor { today.state.value == TodayState.AccessLost }
        compose.waitForIdle()
        bar().assertCountEquals(0)
        compose.onNodeWithText(text(R.string.access_lost)).assertExists()
    }
}
