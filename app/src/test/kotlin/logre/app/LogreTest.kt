package logre.app

import android.content.Context
import android.os.Looper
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import logre.app.data.AccessLostException
import logre.app.data.LogKeeper
import logre.app.data.NotNotedException
import logre.app.data.SavedHousehold
import logre.app.data.Session
import logre.app.data.Unsaved
import logre.app.dog.BodyViewModel
import logre.app.dog.DogViewModel
import logre.app.food.FoodForm
import logre.app.food.FoodViewModel
import logre.app.household.HouseholdViewModel
import logre.app.today.TodayViewModel
import logre.app.ui.LogreTheme
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.AdultWeight
import logre.domain.dog.WeightDraft
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnsavedLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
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
    private val meals = FakeMeals()
    private val events = FakeEvents(clock)
    private val members = FakeMembers()
    private var saved = List(5) { SavedStateHandle() }
    private lateinit var today: TodayViewModel
    private lateinit var dogs: DogViewModel
    private lateinit var food: FoodViewModel
    private lateinit var household: HouseholdViewModel
    private lateinit var body: BodyViewModel
    private val screen by lazy { StateRestorationTester(compose) }

    private fun start() {
        val contacts = FakeContacts(clock, SystemClock::uptimeMillis).follow()
        val closed = FakeClosedNotices()
        today = TodayViewModel(sessions, stored, meals, events, members, closed, contacts, clock, saved[0])
        dogs = DogViewModel(sessions, stored, contacts, clock, saved[1])
        food = FoodViewModel(sessions, stored, contacts, clock, saved[2])
        household = HouseholdViewModel(sessions, members, contacts, clock, saved[3])
        body = BodyViewModel(sessions, stored, FakeBodyChecks(clock), contacts, clock, saved[4])
    }

    @Before
    fun setUp() = start()

    private fun show() {
        val present = SavedHousehold.Present(session, joinedAt = 1)
        screen.setContent {
            LogreTheme { Logre(present, logs, {}, "home", today, dogs, food, body, household) }
        }
        waitFor { shownToday() != null }
    }

    private fun waitFor(isSo: () -> Boolean) = compose.waitUntil(5_000) { isSo() }

    private fun shownToday() =
        today.state.value.ready
            ?.shown
            ?.record

    private fun shownDog() =
        dogs.state.value.ready
            ?.shown

    private fun shownFood() =
        food.state.value.ready
            ?.record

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

    private fun assertWeightsAreShown() = compose.onNodeWithText(text(R.string.weights)).assertExists()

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
    fun theBodyCheckIsAboutTheDogItWasOpenedFor() {
        stored.records.value += fedPuppy("Bea", day)
        show()
        choose(Part.DOG)
        tap("Bea")
        waitFor { shownDog()?.dog?.name == "Bea" }
        tap(text(R.string.body_check))
        waitFor {
            body.state.value.ready
                ?.record
                ?.dog
                ?.name == "Bea"
        }
        tap(text(R.string.check_body))
        compose.onNodeWithText(text(R.string.body_check_of, "Bea")).assertExists()
        back()
        back()
        assertIsOn(Part.DOG)
        assertEquals("Bea", shownDog()?.dog?.name)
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
        assertHiddenWhile({ today.openAdultForm("Ada") }, ::back)
        choose(Part.DOG)
        assertHiddenWhile(dogs::startAdding, ::arrow)
        assertHiddenWhile({ dogs.startEditing("Ada", reviewsAdultWeight = false) }, ::back)
        tap(text(R.string.weight_and_growth))
        assertHiddenWhile({ dogs.startEditing("Ada", reviewsAdultWeight = true) }, ::back)
        assertWeightsAreShown()
        back()
        tap(text(R.string.body_check))
        waitFor {
            body.state.value.ready
                ?.checks != null
        }
        assertHiddenWhile({ body.open("Ada") }, ::back)
        compose.onNodeWithText(text(R.string.body_scale)).assertExists()
        back()
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        for (kind in FoodForm.Kind.entries) assertHiddenWhile({ food.open("Ada", kind) }, ::back)
        assertFoodIsShown()
    }

    private val aWeight =
        NotedWrite(
            "households/home/dogs/Ada/weights/w",
            NotedWrite.Kind.NEW,
            mapOf(listOf("grams") to 3_600L, listOf("measuredAt") to clock.now),
        )
    private val lost =
        ToldLog(UnsavedLog("id", "ann", "home", clock.now, session.timeZone, listOf(aWeight)), ToldLog.Reason.LOST)
    private val twoLost = Unsaved(listOf(lost, lost.copy(log = lost.log.copy(id = "other"))))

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
        logs.unsaved.value = twoLost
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

    private fun shownMeal() =
        today.state.value.ready
            ?.shown
            ?.meals
            ?.first()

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
    fun noPartHasTheBarWhenItHasLostAccess() {
        show()

        fun lose(tryAgain: () -> Unit) {
            sessions.fails = AccessLostException()
            tryAgain()
            waitFor { compose.onAllNodes(hasText(text(R.string.access_lost))).fetchSemanticsNodes().isNotEmpty() }
            bar().assertCountEquals(0)
            sessions.fails = null
            tryAgain()
            waitFor { bar().fetchSemanticsNodes().isNotEmpty() }
        }
        lose(today::tryAgain)
        choose(Part.HOUSEHOLD)
        lose(household::tryAgain)
        choose(Part.DOG)
        lose(dogs::tryAgain)
        waitFor { shownDog() != null }
        tap(text(R.string.weight_and_growth))
        lose(dogs::tryAgain)
        waitFor { shownDog() != null }
        assertWeightsAreShown()
        back()
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        lose(food::tryAgain)
    }

    @Test
    fun aMessageOnTodayOpensTheDogAlsoWhenFoodIsOpenThere() {
        stored.records.value = listOf(fedPuppy("Ada", day).copy(foods = emptyList()))
        show()
        choose(Part.DOG)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        assertFoodIsShown(false)
        choose(Part.TODAY)
        compose.onAllNodes(hasText(text(R.string.open_dog, "Ada")))[0].performScrollTo().performClick()
        compose.waitForIdle()
        assertIsOn(Part.DOG)
        compose.onNodeWithText(text(R.string.add_another_dog)).assertExists()
    }

    private fun assertSeen(
        @StringRes warning: Int,
    ) {
        val shown = hasText(text(warning), substring = true)
        waitFor { compose.onAllNodes(shown).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNode(shown).assertIsDisplayed()
    }

    private fun passSeconds(seconds: Int) =
        repeat(seconds) {
            clock.now = clock.now.plusSeconds(1)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }

    private fun waitForContactToBeMissed(contact: () -> Contact?) {
        passSeconds(10)
        waitFor { contact() is Contact.NotUpToDate }
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aWarningAtTheTopIsSeenWhenThePersonComesBack() {
        show()
        choose(Part.DOG)
        compose.onNodeWithText(text(R.string.add_another_dog)).performScrollTo()
        stored.note = CompletableDeferred()
        dogs.log("Ada", "new", WeightDraft("3.6", day))
        choose(Part.TODAY)
        stored.note.completeExceptionally(NotNotedException())
        waitFor { dogs.refused.value }
        choose(Part.DOG)
        assertSeen(R.string.dog_not_saved)
        compose.onNodeWithText(text(R.string.add_another_dog)).performScrollTo()
        choose(Part.HOUSEHOLD)
        stored.note = CompletableDeferred(Unit)
        dogs.log("Ada", "low", WeightDraft("2.0", day))
        choose(Part.DOG)
        assertSeen(R.string.weight_needs_answer)
    }

    /** *Save* then says *Save anyway*, and is always in sight, so what it replaces must be too. */
    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun whatSavingWouldReplaceIsSeenBeforeASecondTap() {
        show()
        choose(Part.DOG)
        dogs.startEditing("Ada", reviewsAdultWeight = false)
        compose.waitForIdle()

        fun field(
            @StringRes label: Int,
        ) = compose.onNode(hasSetTextAction() and hasText(text(label)))
        field(R.string.highest).performScrollTo().performTextReplacement("12")
        runBlocking { stored.addSetting(session, "Ada", AdultWeight(8_000, 10_000)) }
        field(R.string.name).performScrollTo()
        compose.onNodeWithText(text(R.string.save)).performClick()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        assertSeen(R.string.save_again)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aQuestionIsSeenWhenThePersonComesBackToTheWeights() {
        show()
        choose(Part.DOG)
        tap(text(R.string.weight_and_growth))
        compose.onNodeWithText(text(R.string.weight_in_use)).performScrollTo()
        choose(Part.HOUSEHOLD)
        dogs.log("Ada", "low", WeightDraft("2.0", day))
        choose(Part.DOG)
        assertWeightsAreShown()
        assertSeen(R.string.weight_needs_answer)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aPageThatIsNotUpToDateOpensAtTheTop() {
        show()
        choose(Part.HOUSEHOLD)
        compose.onNodeWithText(text(R.string.wrong_household)).performScrollTo()
        choose(Part.DOG)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        compose.onNodeWithText(text(R.string.change_meals)).performScrollTo()
        stored.isCurrent.value = false
        members.isCurrent.value = false
        waitForContactToBeMissed {
            food.state.value.ready
                ?.contact
        }
        choose(Part.HOUSEHOLD)
        waitForContactToBeMissed {
            household.state.value.ready
                ?.contact
        }
        choose(Part.DOG)
        waitForContactToBeMissed {
            food.state.value.ready
                ?.contact
        }
        assertSeen(R.string.others_may_have_changed)
        arrow()
        compose.onNodeWithText(text(R.string.add_another_dog)).performScrollTo()
        waitForContactToBeMissed {
            dogs.state.value.ready
                ?.contact
        }
        choose(Part.HOUSEHOLD)
        waitForContactToBeMissed {
            household.state.value.ready
                ?.contact
        }
        assertSeen(R.string.others_may_have_changed)
        choose(Part.DOG)
        waitForContactToBeMissed {
            dogs.state.value.ready
                ?.contact
        }
        assertSeen(R.string.others_may_have_changed)
    }

    /** The meals can look as if nobody gave them, so it must be seen that the phone doesn't know. */
    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun todayOpensAtTheTopWhenItIsNotUpToDate() {
        show()
        compose.onNodeWithText(text(R.string.food_and_meals)).performScrollTo()
        val scrolled = placeOf(text(R.string.food_and_meals))
        choose(Part.HOUSEHOLD)
        choose(Part.TODAY)
        assertEquals(scrolled, placeOf(text(R.string.food_and_meals)))
        meals.isCurrent.value = false
        waitForContactToBeMissed {
            today.state.value.ready
                ?.contact
        }
        choose(Part.HOUSEHOLD)
        choose(Part.TODAY)
        compose.onNodeWithText(text(R.string.no_messages)).assertIsDisplayed()
        compose.waitForIdle()
        assertTrue(placeOf(text(R.string.food_and_meals)) > scrolled)
    }

    /** The person may be on the way to *Given* when it turns out that the phone isn't up to date. */
    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun todayNeverGoesToTheTopAfterItHasOpened() {
        fun contact() =
            today.state.value.ready
                ?.contact

        fun given() = compose.onAllNodes(hasText(text(R.string.mark_given)))
        show()
        val last = given().fetchSemanticsNodes().lastIndex
        given()[last].performScrollTo()
        meals.isCurrent.value = false
        waitFor { contact() is Contact.Checking }
        passSeconds(3)
        choose(Part.HOUSEHOLD)
        choose(Part.TODAY)
        assertTrue("${contact()}", contact() is Contact.Checking)
        val button = given()[last].fetchSemanticsNode().boundsInWindow
        var waited = 0
        while (contact() !is Contact.NotUpToDate && waited++ < 10) passSeconds(1)
        assertTrue("${contact()}", contact() is Contact.NotUpToDate)
        compose.waitForIdle()
        assertEquals(button, given()[last].fetchSemanticsNode().boundsInWindow)
        touch(given()[last])
        val shown = checkNotNull(checkNotNull(today.state.value.ready).shown)
        assertEquals(
            listOf(last),
            shown.meals.indices.filter {
                shown.meals[it]
                    .meal.entries
                    .isNotEmpty()
            },
        )
    }

    @Test
    fun aDoubleTapInTheBarOpensThePartAsItWasLeft() {
        show()
        choose(Part.DOG)
        tap(text(R.string.food_and_meals))
        waitFor { shownFood() != null }
        choose(Part.TODAY)
        pass()
        touch(bar()[1])
        touch(bar()[1])
        assertFoodIsShown()
        pass()
        touch(bar()[1])
        assertFoodIsShown(false)
    }

    @Test
    fun aTapWhereTheLineWasDoesNotOpenIt() {
        show()
        choose(Part.DOG)
        logs.unsaved.value = twoLost
        dogs.startAdding()
        pass()
        back()
        val see = compose.onNodeWithText(text(R.string.see))
        touch(see)
        compose.onAllNodes(hasText(text(R.string.not_saved_title))).assertCountEquals(0)
        pass()
        touch(see)
        compose.onAllNodes(hasText(text(R.string.not_saved_title))).assertCountEquals(1)
    }

    /** Only what is at the very bottom leaves room for Android's own buttons. */
    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun theRoomForAndroidsButtonsIsLeftOnce() {
        compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
        show()
        val density = compose.density.density
        val buttons = 48 * density
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, buttons.toInt()))
                .build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets) }

        fun assertRightAbove(
            upper: String,
            lower: Float,
        ) {
            compose.waitForIdle()
            val gap =
                lower -
                    compose
                        .onNodeWithText(upper)
                        .fetchSemanticsNode()
                        .boundsInRoot.bottom
            assertTrue("$upper: ${gap / density} dp", gap >= 0 && gap < buttons / 2)
        }

        fun top(text: String) =
            compose
                .onNodeWithText(text)
                .fetchSemanticsNode()
                .boundsInRoot.top

        fun barTop() =
            bar()
                .fetchSemanticsNodes()
                .first()
                .boundsInRoot.top
        val screen =
            compose
                .onRoot()
                .fetchSemanticsNode()
                .boundsInRoot.bottom
        assertTrue(
            screen -
                bar()
                    .fetchSemanticsNodes()
                    .first()
                    .boundsInRoot.bottom >= buttons.toInt(),
        )
        choose(Part.DOG)
        compose.onNodeWithText(text(R.string.add_another_dog)).performScrollTo()
        assertRightAbove(text(R.string.add_another_dog), barTop())
        logs.unsaved.value = twoLost
        assertRightAbove(text(R.string.see), barTop())
        dogs.startAdding()
        compose.waitForIdle()
        assertTrue(
            screen -
                compose
                    .onNodeWithText(text(R.string.see))
                    .fetchSemanticsNode()
                    .boundsInRoot.bottom >=
                buttons.toInt(),
        )
        assertRightAbove(text(R.string.save), top(text(R.string.see)))
    }

    @Test
    fun aPhoneWithoutAccessShowsNeitherTheBarNorTheDog() {
        sessions.fails = AccessLostException()
        val present = SavedHousehold.Present(session, joinedAt = 1)
        screen.setContent {
            LogreTheme { Logre(present, logs, {}, "home", today, dogs, food, body, household) }
        }
        waitFor { today.state.value == PageState.AccessLost }
        compose.waitForIdle()
        bar().assertCountEquals(0)
        compose.onNodeWithText(text(R.string.access_lost)).assertExists()
    }
}
