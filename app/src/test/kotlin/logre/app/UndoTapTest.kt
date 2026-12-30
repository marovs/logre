package logre.app

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.data.Session
import logre.app.dog.DogForm
import logre.app.dog.DogFormScreen
import logre.app.dog.DogScreen
import logre.app.dog.DogViewModel
import logre.app.dog.WeightScreen
import logre.app.food.FoodForm
import logre.app.food.FoodScreen
import logre.app.food.FoodViewModel
import logre.app.food.MealsForm
import logre.app.ui.LogreTheme
import logre.app.ui.Now
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogDraft
import logre.domain.dog.Setting
import logre.domain.dog.WeightDraft
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** *Restore* comes where *Undo* was. A second tap must not take back what the first one did, but a later one may. */
@RunWith(AndroidJUnit4::class)
class UndoTapTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock).also { it.records.value = listOf(fedPuppy("Ada", today)) }
    private val dog = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
    private val food =
        FoodViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())

    private fun record() = dogs.records.value.single()

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun pass() {
        compose.waitForIdle()
        clock.now = clock.now.plusSeconds(60)
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + REACTED)
    }

    private fun show(screen: @Composable () -> Unit) = compose.setContent { LogreTheme { screen() } }

    private fun showDog() {
        show { WeightScreen({}, {}, dog) }
        compose.waitUntil(TIMEOUT) {
            dog.state.value.ready
                ?.shown != null
        }
        dog.log("Ada", "new", WeightDraft("3.6", today))
        pass()
    }

    private fun touch(at: Offset) {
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

    private fun placeOf(
        @StringRes button: Int,
    ): Offset {
        val node = compose.onNodeWithText(text(button)).performScrollTo()
        pass()
        return node.fetchSemanticsNode().boundsInWindow.center
    }

    /** The second tap is on the [other] one, as soon as it is there. */
    private fun tapTwice(
        @StringRes button: Int,
        @StringRes other: Int,
    ) {
        touch(placeOf(button))
        val there =
            compose
                .onNodeWithText(text(other))
                .fetchSemanticsNode()
                .boundsInWindow.center
        clock.now = clock.now.plusMillis(200)
        touch(there)
        compose.onAllNodes(hasText(text(other))).assertCountEquals(1)
    }

    private fun isDeleted() = record().weights.single { it.id == "new" }.deleted

    @Test
    fun aSecondTapDoesNotTakeBackTheUndoOrRestoreOfAWeight() {
        showDog()
        tapTwice(R.string.undo, R.string.restore)
        assertEquals(true, isDeleted())
        touch(placeOf(R.string.restore))
        assertEquals(false, isDeleted())
    }

    /** A weight from another phone comes first in the list and pushes the others down. */
    @Test
    fun aTapMeantForOneWeightDoesNotOpenAnother() {
        showDog()

        fun row(kilos: String) =
            compose.onNode(hasText(text(R.string.kilos).format(kilos), substring = true) and hasClickAction())
        val place =
            row("3.6")
                .performScrollTo()
                .also { pass() }
                .fetchSemanticsNode()
                .boundsInWindow.center
        dog.log("Ada", "theirs", WeightDraft("3.7", today))
        compose.waitUntil(
            TIMEOUT,
        ) { compose.onAllNodes(hasText("3.7", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        touch(place)
        compose.onAllNodes(hasText(text(R.string.change))).assertCountEquals(0)
        pass()
        touch(place)
        compose.onAllNodes(hasText(text(R.string.change))).assertCountEquals(1)
    }

    /** The next meal comes where the one that was removed stood. */
    @Test
    fun aSecondTapDoesNotRemoveTheNextMealToo() {
        val form = FoodForm(FoodForm.Kind.MEALS, session, record(), today)
        show { MealsForm(form, Now(record(), today), {}, {}, {}) }
        val remove = hasText(text(R.string.remove_meal))
        val meals = compose.onAllNodes(remove).fetchSemanticsNodes().size
        val place =
            compose
                .onAllNodes(
                    remove,
                )[0]
                .performScrollTo()
                .also { pass() }
                .fetchSemanticsNode()
                .boundsInWindow.center
        touch(place)
        touch(place)
        compose.onAllNodes(remove).assertCountEquals(meals - 1)
        pass()
        touch(place)
        compose.onAllNodes(remove).assertCountEquals(0)
    }

    /** The page gets shorter, so the button of the meal before comes where the last one was. */
    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun aSecondTapDoesNotRemoveTheMealBeforeTheLastOne() {
        val form = FoodForm(FoodForm.Kind.MEALS, session, record(), today)
        show { MealsForm(form, Now(record(), today), {}, {}, {}) }
        val remove = hasText(text(R.string.remove_meal))
        val meals = compose.onAllNodes(remove).fetchSemanticsNodes().size
        compose.onNode(hasText(text(R.string.sum).substringBefore("%"), substring = true)).performScrollTo()
        pass()
        val last = compose.onAllNodes(remove)[meals - 1].assertIsDisplayed()
        val place = last.fetchSemanticsNode().boundsInWindow
        touch(place.center)
        val before = compose.onAllNodes(remove)[meals - 2].fetchSemanticsNode().boundsInWindow
        assertTrue("$before isn't where $place was", before.contains(place.center))
        touch(place.center)
        compose.onAllNodes(remove).assertCountEquals(meals - 1)
    }

    private val save get() =
        compose
            .onNodeWithText(text(R.string.save))
            .fetchSemanticsNode()
            .boundsInWindow.center

    /** The first tap only tells what somebody else has changed, and turns *Save* into *Save anyway*. */
    @Test
    fun aDoubleTapDoesNotReplaceTheAmountFromSomebodyElse() {
        show { FoodScreen({}, {}, food) }
        compose.waitUntil(TIMEOUT) {
            food.state.value.ready
                ?.record != null
        }
        food.open("Ada", FoodForm.Kind.AMOUNT)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.amount_less)).performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(text(R.string.percent))).performTextReplacement("5")
        val at = clock.now.plusSeconds(5)
        val byBo = Setting("bo", Amount.Calculated(-10), at, at, updatedBy = "bo")
        dogs.records.value = listOf(record().copy(settings = record().settings + byBo))
        pass()
        val place = save
        touch(place)
        assertEquals(true, food.form.value?.isWarned)
        touch(place)
        assertEquals(Amount.Calculated(-10), record().amount)
        pass()
        touch(place)
        assertEquals(Amount.Calculated(-5), record().amount)
    }

    @Test
    fun aDoubleTapDoesNotReplaceTheAdultWeightFromSomebodyElse() {
        val before = record()
        val seen =
            before.copy(
                settings =
                    before.settings + Setting("bo", AdultWeight(10_000, 12_000), clock.now, clock.now),
            )
        var form by mutableStateOf(DogForm(session, today, before))
        var saves = 0
        show {
            val onSave = { _: DogDraft, _: WeightDraft? ->
                saves++
                form = form.copy(seen = seen)
            }
            DogFormScreen(form, seen, today, canSave = true, onSave, {}, {})
        }
        pass()
        val place = save
        touch(place)
        touch(place)
        assertEquals(1, saves)
        pass()
        touch(place)
        assertEquals(2, saves)
    }

    /** A food from another phone may push the others down. */
    @Test
    fun aTapMeantForOneFoodDoesNotOpenAnother() {
        show { FoodScreen({}, {}, food) }
        compose.waitUntil(TIMEOUT) {
            food.state.value.ready
                ?.record != null
        }
        val first = compose.onNodeWithText(record().foods.first().name).performScrollTo().also { pass() }
        val place = first.fetchSemanticsNode().boundsInWindow.center
        val other = record().foods.first().copy(id = "other", name = "Other test", createdAt = Instant.EPOCH)
        dogs.records.value = listOf(record().copy(foods = listOf(other) + record().foods))
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Other test")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        touch(place)
        assertNull(food.form.value)
        pass()
        touch(place)
        assertEquals(
            "other",
            food.form.value
                ?.food
                ?.id,
        )
    }

    /** The question comes above *Log weight* and pushes it down, so the finger may be on its way there. */
    @Test
    fun aTapMeantForLogWeightDoesNotAnswerAQuestionThatHasJustCome() {
        show { DogScreen({}, {}, {}, {}, dog) }
        compose.waitUntil(TIMEOUT) {
            dog.state.value.ready
                ?.shown != null
        }
        dog.log("Ada", "low", WeightDraft("2.0", today))
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(hasText(text(R.string.no_it_is_wrong))).fetchSemanticsNodes().isNotEmpty()
        }
        val answer =
            compose
                .onNodeWithText(text(R.string.no_it_is_wrong))
                .fetchSemanticsNode()
                .boundsInWindow.center

        fun use() = record().weights.single { it.id == "low" }.decision
        val before = use()
        touch(answer)
        assertEquals(before, use())
        pass()
        touch(answer)
        assertNotEquals(before, use())
    }

    @Test
    fun aSecondTapDoesNotTakeBackTheUndoOfAnAmount() {
        show { FoodScreen({}, {}, food) }
        compose.waitUntil(TIMEOUT) {
            food.state.value.ready
                ?.record != null
        }
        food.open("Ada", FoodForm.Kind.AMOUNT)
        food.save(AmountDraft(AmountKind.LESS, "10"))
        pass()
        tapTwice(R.string.undo, R.string.restore)
        assertEquals(true, record().settings.last().deletedAt != null)
        touch(placeOf(R.string.restore))
        assertEquals(null, record().settings.last().deletedAt)
    }

    private companion object {
        const val TIMEOUT = 5_000L
        const val REACTED = 1_000L
    }
}
