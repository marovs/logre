package logre.app

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import logre.domain.Amount
import logre.domain.DayPlan
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import logre.domain.PlanChange
import logre.domain.Setting
import logre.domain.mealToLog
import logre.domain.mealsOn
import logre.domain.served
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** A tap that comes just after something has changed was meant for what was there before. */
@RunWith(AndroidJUnit4::class)
class TapGuardTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val calls = mutableListOf<String>()
    private val actions = recordingActions { calls += it }

    private var state by mutableStateOf(Samples.ready(puppy, today))
    private var question by mutableStateOf<DayQuestion?>(null)
    private var unsaved by mutableStateOf(Unsaved())
    private var form by mutableStateOf<MealForm?>(null)
    private var millisToReact by mutableLongStateOf(0)
    private var isInFront = false

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun show() {
        compose.setContent {
            isInFront = LocalWindowInfo.current.isWindowFocused
            CompositionLocalProvider(LocalMillisToReact provides millisToReact) { Screen() }
        }
        if (question == null) compose.waitUntil(10_000) { isInFront }
    }

    @Composable
    private fun Screen() =
        Column {
            Box(Modifier.weight(1f)) {
                when (val open = form) {
                    null -> TodayContent(state, false, actions, {}, {}, {}, {}, question)
                    else -> MealFields(open, state, { Instant.EPOCH }, { calls += "save" }, {}, {}, {})
                }
            }
            UnsavedBar(unsaved, {}, {})
        }

    private fun nodes(
        @StringRes button: Int,
    ) = compose.onAllNodes(hasText(text(button)))

    /** Events from the test rule carry its own clock, so only a real touch meets the guard. */
    private fun touch(
        point: Offset,
        at: Long,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, at, action, point.x, point.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        compose.waitForIdle()
    }

    /** Makes the [change], and taps the [button] as if no time had passed since. Returns what that did. */
    private fun tapJustAfter(
        @StringRes button: Int,
        index: Int = 0,
        change: () -> Unit,
    ): List<String> {
        compose.waitForIdle()
        SystemClock.sleep(5)
        val before = SystemClock.uptimeMillis()
        change()
        compose.waitForIdle()
        if (question == null) compose.waitUntil(10_000) { isInFront }
        val now = SystemClock.uptimeMillis()
        millisToReact = now - before
        tap(button, index, now)
        return calls.toList().also { calls.clear() }
    }

    private fun tap(
        @StringRes button: Int,
        index: Int,
        at: Long,
    ) {
        compose.waitForIdle()
        touch(nodes(button)[index].fetchSemanticsNode().run { positionOnScreen + size.toSize().center }, at)
    }

    /** The same tap does nothing just after the [change], and what it says when the person has had time to look. */
    private fun assertTooSoon(
        does: String,
        @StringRes button: Int,
        index: Int = 0,
        change: () -> Unit,
    ) {
        assertEquals(emptyList<String>(), tapJustAfter(button, index, change))
        millisToReact = 0
        tap(button, index, SystemClock.uptimeMillis())
        assertEquals(listOf(does), calls)
    }

    private fun given(
        slotId: String,
        vararg people: String,
    ) = Meal(MealKey(today, slotId), people.mapIndexed { index, uid -> Samples.given(uid, 60 + index) })

    private fun logged(vararg meals: Meal) = Samples.ready(puppy, today, meals.toList())

    private fun lastNightWithout(vararg slotIds: String) =
        Samples.ready(puppy, today) {
            val missing = puppy.mealsOn(today.minusDays(1), emptyList()).filterNot { it.meal.key.slotId in slotIds }
            copy(yesterday = missing, isNight = true)
        }

    @Test
    fun aMealThatHasTakenThePlaceOfAnother() {
        state = lastNightWithout()
        show()
        assertTooSoon("given b", R.string.mark_given) { state = lastNightWithout("a") }
    }

    @Test
    fun aMealThatHasJustAppeared() {
        show()
        assertTooSoon("given a", R.string.mark_given) { state = lastNightWithout() }
    }

    @Test
    fun aMealThatStaysAsItIsCanBeLoggedAtOnce() {
        state = lastNightWithout()
        show()
        assertEquals(listOf("given a"), tapJustAfter(R.string.mark_given) { state = lastNightWithout("b") })
    }

    @Test
    fun theQuestionThatComesWhenSomebodyElseLogsTheSameMeal() {
        val mine = given("a", "ann")
        state = logged(mine)
        show()
        assertTooSoon("answer a", R.string.same_meal) {
            state = logged(mine.copy(entries = mine.entries + Samples.given("bo", 61)))
        }
    }

    @Test
    fun anotherLogOfAMealThatIsAlreadyAskedAbout() {
        state = logged(given("a", "ann", "bo"))
        show()
        assertTooSoon("answer a", R.string.same_meal) { state = logged(given("a", "ann", "bo", "cy")) }
    }

    /** The meal stays where it is and as high as it was, but the logs change places. */
    @Test
    fun twoLogsThatChangePlacesWhenATimeIsCorrected() {
        val at = Instant.parse("2026-12-28T07:05:00Z")
        val mine = Samples.given("ann", 60).copy(at = at)
        val other = Samples.given("bo", 61).copy(at = at.plusSeconds(60))

        fun both(other: MealEntry) = logged(Meal(MealKey(today, "a"), listOf(mine, other)))
        state = both(other)
        show()
        assertTooSoon("undo a", R.string.undo) { state = both(other.copy(at = at.minusSeconds(60))) }
    }

    @Test
    fun aMealThatMovesALittleWhenTheOneAboveIsUndone() {
        val breakfast = given("a", "bo")
        val undone = breakfast.copy(entries = breakfast.entries.map { it.copy(deleted = true) })
        state = logged(breakfast, given("b", "ann"))
        show()
        assertTooSoon("undo b", R.string.undo) { state = logged(undone, given("b", "ann")) }
    }

    @Test
    fun aMealThatMovesWhenTheOtherPhoneLogsTheOneAbove() {
        show()
        assertTooSoon("given b", R.string.mark_given) { state = logged(given("a", "bo")) }
    }

    @Test
    fun theMealsWhenTheHouseholdGetsASecondDog() {
        show()
        val other = Samples.puppy(today, ZoneOffset.UTC, "Other")
        assertTooSoon("given a", R.string.mark_given) { state = state.copy(dogs = state.dogs + other.dog) }
    }

    @Test
    fun theMealsOfAnotherDog() {
        show()
        val other = Samples.puppy(today, ZoneOffset.UTC, "Other")
        assertTooSoon("given a", R.string.mark_given) { state = Samples.ready(other, today) }
    }

    @Test
    fun whatStoodBehindTheBarAtTheBottom() {
        unsaved = Unsaved(isUnreadable = true)
        show()
        assertTooSoon("given a", R.string.mark_given) { unsaved = Unsaved() }
    }

    private fun openForm() =
        puppy.mealToLog(state.shown!!.meals.first(), entry = null, by = "ann", now = Instant.EPOCH).let {
            MealForm(state.session, puppy.dog.id, it, seen = emptySet())
        }

    @Test
    fun theMealsWhenAFormHasClosed() {
        form = openForm()
        show()
        assertTooSoon("given a", R.string.mark_given) { form = null }
    }

    @Test
    fun theFormWhenItHasJustOpened() {
        show()
        assertTooSoon("save", R.string.save) { form = openForm() }
    }

    /** The second half of a double tap must not say yes to a warning that nobody has read. */
    @Test
    fun theFormWhenItWarnsInsteadOfSaving() {
        val entry = Samples.given("bo", 61)
        state = logged(Meal(MealKey(today, "a"), listOf(entry)))
        form = openForm()
        show()
        assertTooSoon("save", R.string.log_anyway) { form = form?.copy(seen = setOf(entry.covered)) }
    }

    private fun whichDay() =
        DayQuestion(
            dogId = puppy.dog.id,
            today = puppy.mealsOn(today, emptyList()).first(),
            yesterday = puppy.mealsOn(today.minusDays(1), emptyList()).first(),
            at = Instant.EPOCH,
        )

    @Test
    fun theQuestionAboutWhichDayWhenItHasJustOpened() {
        show()
        assertTooSoon("chooseDay a", R.string.meal_yesterday) { question = whichDay() }
    }

    @Test
    fun theMealsWhenTheQuestionAboutWhichDayHasClosed() {
        question = whichDay()
        show()
        assertTooSoon("given a", R.string.mark_given) { question = null }
    }

    @Test
    fun undoThatBecomesRestoreWhenBothTapIt() {
        val at = puppy.dog.createdAt.plusSeconds(86_400)
        val foods = puppy.served((puppy.plan(today) as DayPlan.Calculated).foods)
        val less = Setting("less", Amount.Calculated(-10), at, at, updatedBy = "bo")

        fun shown(setting: Setting) =
            Samples.ready(puppy, today) {
                copy(changes = listOf(PlanChange.BySetting(setting, foods, foods)), meals = emptyList())
            }
        state = shown(less)
        show()
        assertTooSoon("undo", R.string.restore) {
            state = shown(less.copy(deletedAt = at.plusSeconds(1), updatedAt = at.plusSeconds(1)))
        }
    }
}
