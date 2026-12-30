package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.domain.contact.PageState
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.Stool
import logre.domain.event.Toilet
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
class TripScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val now = Instant.parse("2026-12-28T14:00:00Z")
    private val pee = Samples.trip("pee", now.minusSeconds(130 * 60))
    private val poo =
        Samples.trip(
            "poo",
            now.minusSeconds(300 * 60),
            Toilet(pee = false, poop = true, stool = Stool.LOOSE),
            by = "bo",
        )
    private val nothing = Samples.trip("nothing", now.minusSeconds(60 * 60), Toilet(pee = false, poop = false))
    private val calls = mutableListOf<String>()
    private val actions = recordingActions { calls += it }

    private var state by mutableStateOf(ready())
    private var form by mutableStateOf<EventForm?>(null)

    private fun ready(vararg trips: Event) =
        Samples.ready(puppy, today) { copy(events = ShownEvents(trips.toList()).at(this@TripScreenTest.now)) }

    private fun form(
        before: Event? = null,
        dogId: String = puppy.dog.id,
    ) = EventForm(
        state.session,
        dogId,
        "Test",
        EventToLog("new", before, before?.startedAt ?: now, "ann", ZoneOffset.UTC),
        isPage = before != null,
    )

    private fun text(
        @StringRes id: Int,
        vararg values: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *values)

    private fun button(
        @StringRes id: Int,
    ) = compose.onNode(hasText(text(id)))

    private fun show() =
        compose.setContent {
            LogreTheme {
                val open = form
                if (open?.isPage == true) {
                    TripFormScreen(open, state, actions.trips) { calls += "again" }
                } else {
                    TodayContent(PageState.Ready(state), false, actions, {}, {}, {}, trip = open)
                }
            }
        }

    private fun assertSays(
        text: String,
        state: TodayPage,
    ) {
        this.state = state
        val said = text.replace(Regex(" (min|h) "), "\u00A0$1 ")
        compose.onNode(hasText(text(R.string.toilet)) and hasText(said)).assertExists()
    }

    @Test
    fun theButtonSaysHowLongItIsSinceTheLastTrip() {
        show()
        assertSays("No trips logged lately", ready())
        assertSays("2 h 10 min ago: pee", ready(pee, poo))
        assertSays("5 h ago: poo, loose", ready(poo))
        assertSays("1 h ago: went out, nothing happened. Before that, 2 h 10 min ago: pee", ready(nothing, pee))
        assertSays("Just now: pee", ready(pee.copy(startedAt = now.plusSeconds(60))))
        val hall = pee.copy(details = Toilet(pee = true, poop = false, accident = true))
        assertSays("2 h 10 min ago: pee, accident", ready(hall))
    }

    @Test
    fun theButtonIsOnlyAsCertainAsWhatWasRead() {
        show()
        val old = Samples.outOfDate
        assertSays(
            "Last known: 2 h 10 min ago: pee. Others may have been out with the dog.",
            ready(pee).copy(contact = old),
        )
        assertSays("Last known: no trips. Others may have been out with the dog.", ready().copy(contact = old))
        val ahead = pee.copy(id = "ahead", startedAt = now.plusSeconds(7_200))
        assertSays(
            "Last known: 2 h 10 min ago: pee. " + text(R.string.trip_ahead, "4:00\u202FPM"),
            ready(pee, ahead),
        )
        val unreadable = ready(pee).run { copy(shown = shown?.run { copy(events = events.copy(incomplete = true)) }) }
        assertSays("Last known: 2 h 10 min ago: pee. " + text(R.string.event_unreadable), unreadable)
    }

    @Test
    fun theButtonNeverSaysThatThereWereNoTripsBeforeThatIsKnown() {
        show()

        fun trips(trips: ShownEvents) = ready().run { copy(shown = shown?.copy(events = trips)) }
        assertSays("The last trip isn't known yet", trips(ShownEvents(isRead = false)))
        assertSays(
            "The last trip isn't known yet. Others may have been out with the dog.",
            trips(ShownEvents(isRead = false)).copy(contact = Samples.outOfDate),
        )
        assertSays("The trips can't be read right now", trips(ShownEvents(isRead = false, incomplete = true)))
        val known = ShownEvents(listOf(pee), isRead = false).at(now)
        assertSays("Last known: 2 h 10 min ago: pee", trips(known))
        assertNothingSays("No trips")
    }

    private fun assertNothingSays(text: String) = compose.onNode(hasText(text, substring = true)).assertDoesNotExist()

    @Test
    fun anybodysTripCanBeUndoneRestoredAndChanged() {
        state = ready(poo)
        show()
        button(R.string.undo).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.change)) and hasContentDescription("poo", true, true)).performClick()
        assertEquals(listOf("undo poo", "correct poo"), calls)
        calls.clear()
        state = ready(poo.copy(deletedAt = now))
        compose.onNode(hasText(text(R.string.undone_log, "Poo, loose"))).assertExists()
        button(R.string.change).assertDoesNotExist()
        button(R.string.restore).performScrollTo().performClick()
        assertEquals(listOf("restore poo"), calls)
    }

    @Test
    fun theListShowsTheLastTripUntilSomebodyAsksForAll() {
        state = ready(pee, poo)
        show()
        compose.onAllNodes(hasText(text(R.string.undo))).assertCountEquals(1)
        button(R.string.show_events).performScrollTo().performClick()
        compose.onAllNodes(hasText(text(R.string.undo))).assertCountEquals(2)
        button(R.string.hide_events).performScrollTo().performClick()
        compose.onAllNodes(hasText(text(R.string.undo))).assertCountEquals(1)
    }

    @Test
    fun oneTapInTheSheetSaysWhatHappened() {
        form = form()
        show()
        for (answer in listOf(R.string.pee, R.string.poo, R.string.pee_and_poo, R.string.nothing_happened)) {
            button(answer).performScrollTo().performClick()
        }
        assertEquals(listOf("log PEE", "log POOP", "log BOTH", "log NOTHING"), calls)
    }

    @Test
    fun whatCantBeTrueWithWhatWasChosenCantBeAnswered() {
        form = form()
        show()
        button(R.string.trip_inside).performScrollTo().performClick()
        button(R.string.nothing_happened).assertIsNotEnabled()
        button(R.string.pee).assertIsEnabled()
        button(R.string.trip_outside).performScrollTo().performClick()
        button(R.string.nothing_happened).assertIsEnabled()
        button(R.string.stool_soft).performScrollTo().performClick()
        button(R.string.pee).assertIsNotEnabled()
        button(R.string.poo).assertIsEnabled()
        button(R.string.stool_soft).performClick()
        button(R.string.pee).assertIsEnabled()
    }

    @Test
    fun theSheetOnlyLiesOverTheDogItIsFor() {
        form = form(dogId = "another")
        show()
        button(R.string.pee).assertDoesNotExist()
    }

    @Test
    fun aPageWithoutAnAnswerSaysWhatIsMissing() {
        form = form().copy(isPage = true)
        show()
        button(R.string.what_happened_problem).assertDoesNotExist()
        button(R.string.save).performClick()
        button(R.string.what_happened_problem).assertExists()
    }

    @Test
    fun aCorrectionSaysWhatSomebodyElseHasMadeOfTheTrip() {
        state = ready(poo)
        form = form(poo)
        show()
        button(R.string.only_yours_saved).assertDoesNotExist()
        state = ready(poo.copy(note = "Bo was here", updatedAt = now, updatedBy = "bo"))
        compose.onAllNodes(hasText("Bo was here", substring = true)).onLast().assertExists()
        button(R.string.only_yours_saved).assertExists()
        button(R.string.trip_stays_undone).assertDoesNotExist()
        state = ready(poo.copy(deletedAt = now, updatedAt = now, updatedBy = "bo"))
        button(R.string.trip_stays_undone).assertExists()
    }

    @Test
    fun whatWasTypedIsStillThereAfterTheAppWasEnded() {
        form = form().copy(isPage = true)
        val tester = StateRestorationTester(compose)
        tester.setContent { LogreTheme { TripFormScreen(checkNotNull(form), state, actions.trips) {} } }
        compose.onNode(hasSetTextAction() and hasText(text(R.string.note))).performScrollTo().performTextInput("Rain")
        button(R.string.poo).performScrollTo().performClick()
        tester.emulateSavedInstanceStateRestore()
        compose.onNode(hasText("Rain")).assertExists()
        button(R.string.stool_soft).assertExists()
    }
}
