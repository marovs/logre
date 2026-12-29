package logre.app

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import logre.domain.Amount
import logre.domain.DayPlan
import logre.domain.DogRecord
import logre.domain.Meal
import logre.domain.MealKey
import logre.domain.PlanChange
import logre.domain.PoorAppetite
import logre.domain.Setting
import logre.domain.ShownMeal
import logre.domain.Weight
import logre.domain.mealsOn
import logre.domain.served
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneOffset

/** Nobody may log another meal than the one they aimed at because something came or went. */
@RunWith(AndroidJUnit4::class)
class StillMealsTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val later = puppy.dog.createdAt.plusSeconds(86_400)
    private val calls = mutableListOf<String>()

    private val actions =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TodayActions::class.java)) { proxy, method, arguments ->
            when (method.name) {
                "equals" -> proxy === arguments[0]
                "hashCode" -> 0
                else -> {
                    val meal = arguments.orEmpty().filterIsInstance<ShownMeal>().firstOrNull()
                    calls += "${method.name} ${meal?.meal?.key}"
                }
            }
        } as TodayActions

    private var state: TodayState by mutableStateOf(ready())
    private var refused by mutableStateOf(false)

    private fun ready(
        record: DogRecord = puppy,
        meals: List<Meal> = emptyList(),
        change: ShownDay.() -> ShownDay = { this },
    ): TodayState.Ready {
        val plan = record.plan(today)
        return TodayState.Ready(
            session = Session("ann", "home", ZoneOffset.UTC),
            dogs = listOf(record.dog),
            shown = ShownDay(record, today, plan, record.mealsOn(today, meals, plan)).change(),
            names = mapOf("ann" to "Ann", "bo" to "Bo"),
            active = listOf("ann", "bo"),
            sent = true,
            current = true,
            incomplete = false,
        )
    }

    private fun both(
        daysAgo: Long,
        slotId: String = "c",
    ): ShownMeal {
        val key = MealKey(today.minusDays(daysAgo), slotId)
        val meal = Meal(key, listOf(Samples.given("ann", 60), Samples.given("bo", 61)))
        return puppy.mealsOn(key.date, listOf(meal)).single { it.meal.key == key }
    }

    private val foods = puppy.served((puppy.plan(today) as DayPlan.Calculated).foods)

    private fun changes(count: Int): List<PlanChange> =
        List(count) {
            val setting = Setting("less$it", Amount.Calculated(-10), later, later, updatedBy = "bo")
            PlanChange.BySetting(setting, foods, foods)
        }

    private val waiting = puppy.copy(weights = puppy.weights + Weight("low", 3_200, later, later))
    private val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10))
    private val turnedOne = puppy.copy(dog = puppy.dog.copy(birthDate = today.minusYears(1)))

    private val messages =
        mapOf(
            "a change" to ready { copy(changes = changes(1)) },
            "three changes" to ready { copy(changes = changes(3), foodsBefore = foods) },
            "no weight" to ready(puppy.copy(weights = emptyList())),
            "a weight that waits" to ready(waiting),
            "an adult weight to check" to ready { copy(asksAboutAdultWeight = true) },
            "a double log" to ready { copy(unanswered = listOf(both(1))) },
            "two double logs" to ready { copy(unanswered = listOf(both(1), both(3))) },
            "unreadable data" to ready().copy(incomplete = true),
            "poor appetite" to ready { copy(appetite = poor) },
            "everything" to
                ready(waiting) {
                    copy(
                        changes = changes(3),
                        foodsBefore = foods,
                        unanswered = listOf(both(1)),
                        appetite = poor,
                        asksAboutAdultWeight = true,
                    )
                }.copy(incomplete = true, sent = false),
        )

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun showOnASmallPhone(fontScale: Float) =
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 533.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale),
            ) { TodayContent(state, refused, actions, {}, {}, {}, {}) }
        }

    private val given get() = compose.onAllNodes(hasText(text(R.string.mark_given)))

    /** Also those outside the screen. */
    private fun places(): List<Offset> = given.fetchSemanticsNodes().take(3).map { it.positionInRoot }

    private fun assertStill(what: String) {
        val places = places()
        assertEquals(3, places.size)
        for ((name, message) in messages) {
            state = message
            assertEquals("$name comes, $what", places, places())
            state = messages.getValue("everything")
            assertEquals("everything comes after $name, $what", places, places())
            state = ready()
            assertEquals("$name has gone, $what", places, places())
        }
        refused = true
        assertEquals("not saved comes, $what", places, places())
        refused = false
        assertEquals("not saved has gone, $what", places, places())
    }

    @Test
    fun noMealMovesWhenAMessageComesOrGoes() {
        showOnASmallPhone(fontScale = 1f)
        assertStill("at the top")
        given.onLast().performScrollTo()
        assertStill("at the last meal")
    }

    @Test
    fun noMealMovesWithLargeText() {
        showOnASmallPhone(fontScale = 2f)
        assertStill("at the top")
        given.onLast().performScrollTo()
        assertStill("at the last meal")
    }

    @Test
    fun noMealMovesWhenTheDogTurnsOne() {
        val notCurrent = ready(turnedOne).copy(current = false)
        state = notCurrent
        showOnASmallPhone(fontScale = 2f)
        val places = places()
        state = ready(turnedOne)
        assertEquals(places, places())
        compose.onNode(hasText(text(R.string.see_adult))).assertExists()
        state = notCurrent
        assertEquals(places, places())
    }

    @Test
    fun noMealMovesWhenTheMessageBeingReadGoesAway() {
        showOnASmallPhone(fontScale = 1f)
        state = ready { copy(changes = changes(1)) }
        compose.onNode(hasText(text(R.string.close))).performScrollTo()
        val places = places()
        state = ready()
        assertEquals(places, places())
    }

    private val sign =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun signSaying(
        @StringRes text: Int,
    ) = compose.onNode(hasText(text(text), substring = true) and hasClickAction() and hasAnyAncestor(sign))

    @Test
    fun aQuestionAboutFeedingIsAlwaysInSightAndOneTapAway() {
        showOnASmallPhone(fontScale = 2f)
        compose.onNode(sign).assertExists()
        given.onLast().performScrollTo()
        state = messages.getValue("everything")
        signSaying(R.string.asks_fed_twice).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.messages))).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.logged_by_several))).assertIsDisplayed()
    }

    @Test
    fun theQuestionAboutFeedingIsNotCutOffWithLargeText() {
        showOnASmallPhone(fontScale = 2f)
        state = messages.getValue("everything")
        val question = hasText(text(R.string.asks_fed_twice), substring = true) and hasAnyAncestor(sign)
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNode(question and hasClickAction().not(), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertFalse(layouts.single().hasVisualOverflow)
    }

    @Test
    fun theSignLeadsToTodaysMealThatIsLoggedTwice() {
        showOnASmallPhone(fontScale = 2f)
        state = ready(meals = listOf(both(0).meal))
        signSaying(R.string.asks_fed_twice).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.logged_by_several))).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.messages))).assertDoesNotExist()
    }

    @Test
    fun theSignSaysThatSomethingWasNotSavedOrHasNoAmounts() {
        showOnASmallPhone(fontScale = 1f)
        state = ready(puppy.copy(weights = emptyList()))
        signSaying(R.string.no_amounts).assertIsDisplayed()
        refused = true
        signSaying(R.string.not_saved_title).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.not_saved))).assertIsDisplayed()
    }

    /** Events from the test rule carry its own clock, so only a real touch meets the guard. */
    private fun touch(point: Offset) {
        val at = SystemClock.uptimeMillis()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        compose.waitForIdle()
    }

    private fun yesterdayWithout(vararg slotIds: String) =
        ready {
            val missing = puppy.mealsOn(today.minusDays(1), emptyList()).filterNot { it.meal.key.slotId in slotIds }
            copy(yesterday = missing, isNight = true)
        }

    private fun firstGiven() = given.onFirst().fetchSemanticsNode().run { positionOnScreen + size.toSize().center }

    @Test
    fun aTapMeantForAMealThatHasJustGoneLogsNoOther() {
        state = yesterdayWithout()
        compose.setContent { TodayContent(state, refused, actions, {}, {}, {}, {}) }
        val breakfast = firstGiven()
        state = yesterdayWithout("a")
        assertEquals(breakfast, firstGiven())
        touch(breakfast)
        assertEquals(emptyList<String>(), calls)
        SystemClock.sleep(1_000)
        touch(breakfast)
        assertEquals(listOf("given ${MealKey(today.minusDays(1), "b")}"), calls)
    }

    @Test
    fun aTapOnAMealThatHasJustAppearedLogsNothing() {
        compose.setContent { TodayContent(state, refused, actions, {}, {}, {}, {}) }
        compose.waitForIdle()
        state = yesterdayWithout()
        touch(firstGiven())
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun aMealThatHasNotMovedCanBeLoggedAtOnce() {
        state = yesterdayWithout()
        compose.setContent { TodayContent(state, refused, actions, {}, {}, {}, {}) }
        val breakfast = firstGiven()
        state = yesterdayWithout("b")
        compose.waitForIdle()
        touch(breakfast)
        assertEquals(listOf("given ${MealKey(today.minusDays(1), "a")}"), calls)
    }
}
