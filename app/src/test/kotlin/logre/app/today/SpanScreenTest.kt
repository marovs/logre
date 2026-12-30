package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.app.ui.label
import logre.domain.contact.PageState
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.ExerciseKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "en")
class SpanScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val now = Instant.parse("2026-12-28T14:00:00Z")

    private fun ago(minutes: Long) = now.minusSeconds(minutes * 60)

    private val nap = Samples.nap("nap", ago(40))
    private val over = Samples.nap("over", ago(300), ago(130), by = "bo")
    private val walk = Samples.walk("walk", ago(100), ago(60), by = "bo")
    private val calls = mutableListOf<String>()
    private val actions = recordingActions { calls += it }

    private var state by mutableStateOf(ready())
    private var napForm by mutableStateOf<EventForm?>(null)
    private var exerciseForm by mutableStateOf<EventForm?>(null)

    private fun ready(vararg events: Event) =
        Samples.ready(puppy, today) { copy(events = ShownEvents(events.toList()).at(this@SpanScreenTest.now)) }

    private fun form(before: Event? = null) =
        EventForm(
            state.session,
            puppy.dog.id,
            "Test",
            EventToLog("new", before, before?.startedAt ?: now, "ann", ZoneOffset.UTC, before?.endedAt ?: now),
            isPage = before != null,
        )

    private fun text(
        @StringRes id: Int,
        vararg values: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *values)

    private fun button(text: String) = compose.onNode(hasText(text))

    private fun button(
        @StringRes id: Int,
    ) = button(text(id))

    private fun show() =
        compose.setContent {
            LogreTheme {
                val (nap, exercise) = napForm to exerciseForm
                when {
                    nap?.isPage == true -> NapFormScreen(nap, state, actions.naps) {}
                    exercise?.isPage == true -> ExerciseFormScreen(exercise, state, actions.exercises) {}
                    else ->
                        TodayContent(
                            PageState.Ready(state),
                            false,
                            actions,
                            {},
                            {},
                            {},
                            nap = nap,
                            exercise = exercise,
                        )
                }
            }
        }

    private fun assertSays(
        @StringRes button: Int,
        text: String,
        state: TodayPage,
    ) {
        this.state = state
        val said = text.replace(Regex("(\\d) (min|h)\\b"), "$1\u00A0$2")
        compose.onNode(hasText(text(button)) and hasText(said)).assertExists()
    }

    @Test
    fun theButtonSaysWhetherTheDogIsAsleepAndForHowLong() {
        show()
        assertSays(R.string.sleep, "No naps logged lately", ready())
        assertSays(R.string.sleep, "Asleep for 40 min", ready(nap, over))
        assertSays(R.string.sleep, "Fell asleep just now", ready(nap.copy(startedAt = ago(-1))))
        assertSays(R.string.sleep, "Awake for 2 h 10 min", ready(over))
        assertSays(R.string.sleep, "Woke up just now", ready(over.copy(endedAt = now)))
        assertSays(
            R.string.sleep,
            "The last nap ended yesterday 8:00\u202FPM",
            ready(over.copy(startedAt = ago(1_200), endedAt = ago(1_080))),
        )
    }

    @Test
    fun theButtonClaimsNothingThatTheLogsLeaveOpen() {
        show()
        val bos = nap.copy(id = "bos", startedAt = ago(30), doneBy = "bo")
        val both = "Asleep. 2 naps have no end, from 1:20\u202FPM, 1:30\u202FPM"
        assertSays(R.string.sleep, both, ready(nap, bos))
        val old = nap.copy(startedAt = ago(2_880))
        val unsure = "The nap from ${text(
            R.string.name_and_day,
            "Dec 26",
            "2:00\u202FPM",
        )} has no end. The dog may be awake"
        assertSays(R.string.sleep, unsure, ready(old))
        val pee = Samples.trip("pee", ago(10))
        assertSays(R.string.sleep, "The nap from 1:20\u202FPM has no end. The dog may be awake", ready(nap, pee))
    }

    @Test
    fun theButtonsAreOnlyAsCertainAsWhatWasRead() {
        show()
        val old = Samples.outOfDate
        assertSays(
            R.string.sleep,
            "Last known: asleep for 40 min. Others may have logged sleep.",
            ready(nap).copy(contact = old),
        )
        assertSays(
            R.string.activity,
            "Last known: 1 h ago: walk, 40 min. Others may have logged activity.",
            ready(walk).copy(contact = old),
        )
        val ahead = nap.copy(id = "ahead", startedAt = ago(-120))
        assertSays(
            R.string.sleep,
            "Last known: awake for 2 h 10 min. " + text(R.string.nap_ahead, "4:00\u202FPM"),
            ready(over, ahead),
        )

        fun events(events: ShownEvents) = ready().run { copy(shown = shown?.copy(events = events)) }
        val unread = events(ShownEvents(isRead = false))
        assertSays(R.string.sleep, "It isn't known yet whether the dog is asleep", unread)
        assertSays(R.string.activity, "The last activity isn't known yet", unread)
        val refused = events(ShownEvents(isRead = false, incomplete = true))
        assertSays(R.string.sleep, "The naps can't be read right now", refused)
        assertSays(R.string.activity, "The activities can't be read right now", refused)
        assertSays(R.string.sleep, "Last known: no naps. Others may have logged sleep.", ready().copy(contact = old))
    }

    @Test
    fun theListSaysWhenItBeganAndEnded() {
        state = ready(nap, over, walk)
        show()
        button("Nap, not ended").assertExists()
        button("From 1:20\u202FPM with you").assertExists()
        button("Walk, 40\u00A0min").assertExists()
        button("12:20\u202FPM to 1:00\u202FPM with Bo").assertExists()
        state = ready(over.copy(startedAt = today.minusDays(1).atTime(22, 10).toInstant(ZoneOffset.UTC)))
        button("Yesterday 10:10\u202FPM to 11:50\u202FAM with Bo").assertExists()
    }

    @Test
    fun oneTapInTheSheetStartsOrEndsANap() {
        napForm = form()
        state = ready(nap, nap.copy(id = "bos", startedAt = ago(30)), over)
        show()
        button(text(R.string.end_nap, "1:20\u202FPM")).performScrollTo().performClick()
        button(text(R.string.end_nap, "1:30\u202FPM")).performScrollTo().performClick()
        button(R.string.start_nap).performScrollTo().performClick()
        assertEquals(listOf("end nap", "end bos", "start"), calls)
    }

    @Test
    fun aForgottenNapIsNeverOfferedToEndNow() {
        napForm = form()
        state = ready(nap, nap.copy(id = "old", startedAt = ago(2_880)))
        show()
        val from = text(R.string.name_and_day, "Dec 26", "2:00\u202FPM")
        button(text(R.string.end_nap, from)).assertDoesNotExist()
        button(text(R.string.say_when_nap_ended, from)).performScrollTo().performClick()
        button(text(R.string.end_nap, "1:20\u202FPM")).assertExists()
        assertEquals(listOf("end old"), calls)
        state = ready(nap, Samples.walk("walk", ago(10)))
        button(text(R.string.end_nap, "1:20\u202FPM")).assertDoesNotExist()
        button(text(R.string.say_when_nap_ended, "1:20\u202FPM")).assertIsEnabled()
    }

    @Test
    fun aNapThatSomebodyElseEndsKeepsItsPlaceInTheSheet() {
        napForm = form()
        state = ready(nap)
        show()
        state = ready(nap.copy(endedAt = ago(5), updatedBy = "bo"))
        button(text(R.string.end_nap, "1:20\u202FPM")).assertDoesNotExist()
        compose
            .onNode(
                hasText("Nap, 35\u00A0min, 1:20\u202FPM to 1:55\u202FPM with you") and hasClickAction(),
            ).assertIsNotEnabled()
        button(R.string.start_nap).assertIsEnabled()
    }

    @Test
    fun oneTapInTheSheetLogsAnActivity() {
        exerciseForm = form()
        show()
        for (kind in ExerciseKind.entries) button(kind.label()).performScrollTo().performClick()
        button(R.string.activity_more).performScrollTo().performClick()
        assertEquals(ExerciseKind.entries.map { "log $it" } + "openPage", calls)
    }

    @Test
    fun aPageSaysWhatIsMissing() {
        napForm = form().copy(isPage = true)
        show()
        button(R.string.end_problem).assertDoesNotExist()
        button(R.string.save).performClick()
        button(R.string.end_problem).assertExists()
        button(R.string.still_asleep).performScrollTo().performClick()
        button(R.string.end_problem).assertDoesNotExist()
        napForm = null
        exerciseForm = form().copy(isPage = true)
        button(R.string.save).performClick()
        button(R.string.which_activity_problem).assertExists()
    }

    @Test
    fun aPageSaysHowLongItLasted() {
        napForm = form(over)
        show()
        button("Lasted 2\u00A0h 50\u00A0min").assertExists()
        button(R.string.still_asleep).performScrollTo().performClick()
        compose.onNode(hasText("Lasted", substring = true)).assertDoesNotExist()
    }

    @Test
    fun aCorrectionSaysWhatSomebodyElseHasMadeOfTheNap() {
        state = ready(nap)
        napForm = form(nap)
        show()
        button(R.string.only_yours_saved).assertDoesNotExist()
        state = ready(nap.copy(endedAt = ago(5), updatedAt = now, updatedBy = "bo"))
        compose.onNode(hasText("1:20\u202FPM to 1:55\u202FPM", substring = true)).assertExists()
        button(R.string.only_yours_saved).assertExists()
        state = ready(nap.copy(deletedAt = now, updatedAt = now, updatedBy = "bo"))
        button(R.string.nap_stays_undone).assertExists()
    }

    @Test
    fun whatWasTypedIsStillThereAfterTheAppWasEnded() {
        val form = form().copy(isPage = true)
        val tester = StateRestorationTester(compose)
        tester.setContent { LogreTheme { ExerciseFormScreen(form, state, actions.exercises) {} } }
        compose.onNode(hasSetTextAction() and hasText(text(R.string.note))).performScrollTo().performTextInput("Rain")
        button(R.string.with_end).performScrollTo().performClick()
        tester.emulateSavedInstanceStateRestore()
        compose.onNode(hasText("Rain")).assertExists()
        button(R.string.end_day).assertExists()
    }
}
