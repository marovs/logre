package logre.app.dog

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.R
import logre.app.TestClock
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.ui.LogreTheme
import logre.app.writtenAndRead
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the dialog for a weight says and does when the weight is changed while it is open. */
@RunWith(AndroidJUnit4::class)
class WeightDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock).also { it.records.value = listOf(fedPuppy("Ada", today)) }
    private var saved = SavedStateHandle()
    private var viewModel = start()
    private val screen by lazy { StateRestorationTester(compose) }

    private fun start() = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved)

    private fun weight() =
        dogs.records.value
            .single()
            .weights
            .first()

    @Before
    fun setUp() {
        screen.setContent { LogreTheme { WeightScreen({}, {}, viewModel) } }
        compose.waitUntil(TIMEOUT) {
            viewModel.state.value.ready
                ?.shown != null
        }
        viewModel.startCorrecting("Ada", "first")
        type("3.9")
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().run {
        if (arguments.isEmpty()) getString(id) else getString(id, *arguments)
    }

    private fun type(kilos: String) {
        compose.onNode(hasSetTextAction() and hasText(text(R.string.weight))).performTextReplacement(kilos)
        compose.waitForIdle()
    }

    private fun assertTyped(kilos: String) =
        compose.onAllNodes(hasSetTextAction() and hasText(kilos)).assertCountEquals(1)

    private fun bo(change: Weight.() -> Weight) {
        clock.now = clock.now.plusSeconds(60)
        dogs.edit("Ada") { record ->
            val theirs = record.weights.first().change()
            record.copy(weights = listOf(theirs.copy(changedAt = clock.now, changedBy = "bo")))
        }
        compose.waitForIdle()
    }

    private fun assertSaid(
        @StringRes id: Int,
        count: Int = 1,
    ) = compose.onAllNodes(hasText(text(id).substringBefore("%1"), substring = true)).assertCountEquals(count)

    private fun news() =
        compose
            .onNode(hasText(text(R.string.changed_meanwhile).substringBefore("%1"), substring = true))
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString()

    private fun assertNews(vararg said: String) = said.forEach { assertTrue(news(), it in news()) }

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performClick()

    @Test
    fun whatTheyStoredIsShownBeforeAnythingIsSavedAndWhatISaveReplacesIt() {
        assertSaid(R.string.changed_meanwhile, 0)
        bo { copy(grams = 3_600) }
        assertNews(text(R.string.kilos, "3.6"))
        assertSaid(R.string.save_again)
        tap(R.string.save)
        assertEquals(3_600, weight().grams)
        assertTyped("3.9")
        tap(R.string.save_anyway)
        assertEquals(3_900, weight().grams)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun theDayTheAnswerAndTheDeletionAreNamed() {
        bo { copy(measuredAt = measuredAt - Duration.ofDays(2)) }
        assertNews("19", text(R.string.kilos, "3.47"))
        assertSaid(R.string.only_yours_saved)
        bo { copy(decision = WeightDecision(false, grams)) }
        assertNews(text(R.string.weight_refused))
        assertSaid(R.string.save_again)
        bo { copy(decision = WeightDecision(true, grams)) }
        assertNews(text(R.string.weight_is_approved))
        assertSaid(R.string.weight_stays_deleted, 0)
        bo { copy(decision = null, deleted = true) }
        assertNews(text(R.string.weight_is_deleted))
        assertSaid(R.string.weight_stays_deleted)
        assertSaid(R.string.only_yours_saved)
    }

    @Test
    fun theSameFigureIsNotSaidToBeReplaced() {
        bo { copy(grams = 3_900) }
        assertSaid(R.string.only_yours_saved)
        assertSaid(R.string.save_again, 0)
        tap(R.string.save)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        assertEquals("bo", weight().changedBy)
    }

    @Test
    fun whatITypedAndWhatIWasToldComeBackAfterARotationAndARestart() {
        bo { copy(grams = 3_600) }
        tap(R.string.save)
        for (isEnded in listOf(false, true)) {
            if (isEnded) {
                saved = saved.writtenAndRead()
                viewModel = start()
            }
            screen.emulateSavedInstanceStateRestore()
            compose.waitUntil(TIMEOUT) {
                compose.onAllNodes(hasText(text(R.string.save_anyway))).fetchSemanticsNodes().isNotEmpty()
            }
            assertTyped("3.9")
            assertNews(text(R.string.kilos, "3.6"))
        }
        tap(R.string.save_anyway)
        assertEquals(3_900, weight().grams)
    }

    @Test
    fun myOwnChangeThatWasNeverSavedIsNotSaidToBeSomebodyElses() {
        dogs.note = CompletableDeferred()
        tap(R.string.save)
        viewModel.startCorrecting("Ada", "first")
        compose.waitForIdle()
        assertTyped("3.9")
        assertSaid(R.string.changed_meanwhile, 0)
        dogs.note.completeExceptionally(NotNotedException())
        dogs.note = CompletableDeferred(Unit)
        compose.waitForIdle()
        assertSaid(R.string.earlier_not_saved)
        assertSaid(R.string.changed_meanwhile, 0)
        tap(R.string.save)
        tap(R.string.save_anyway)
        assertEquals(3_900, weight().grams)
    }

    @Test
    fun nothingCanBeSavedWhileTheDogCannotBeJudgedAndWhatWasTypedStays() {
        val settings =
            dogs.records.value
                .single()
                .settings
        dogs.edit("Ada") { it.copy(settings = emptyList()) }
        compose.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
        assertSaid(R.string.cannot_save_yet)
        assertTyped("3.9")
        dogs.edit("Ada") { it.copy(settings = settings) }
        compose.onNodeWithText(text(R.string.save)).assertIsEnabled()
        assertTyped("3.9")
    }

    private fun place(
        @StringRes button: Int,
    ): Offset =
        compose
            .onNodeWithText(text(button))
            .fetchSemanticsNode()
            .boundsInWindow.center

    /** With the clock that the tap guard reads. */
    private fun touch(at: Offset) {
        compose.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            val dialog = checkNotNull(ShadowDialog.getShownDialogs().last { it.isShowing }.window).decorView
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, at.x, at.y, 0)
                dialog.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private fun pass() {
        compose.waitForIdle()
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + REACTED)
    }

    @Test
    fun aQuickSecondTapDoesNotGoThroughTheMessage() {
        bo { copy(grams = 3_600) }
        pass()
        touch(place(R.string.save))
        val again = place(R.string.save_anyway)
        touch(again)
        assertEquals(3_600, weight().grams)
        assertSaid(R.string.save_anyway)
        pass()
        touch(again)
        assertEquals(3_900, weight().grams)
    }

    @Test
    fun aTapThatWasOnItsWayWhenTheirChangeCameDoesNothing() {
        pass()
        val save = place(R.string.save)
        bo { copy(grams = 3_600) }
        touch(save)
        touch(place(R.string.save))
        assertSaid(R.string.save_anyway, 0)
        assertEquals(3_600, weight().grams)
    }

    private companion object {
        const val TIMEOUT = 5_000L
        const val REACTED = 10_000L
    }
}
