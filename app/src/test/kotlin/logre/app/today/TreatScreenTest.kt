package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.domain.contact.PageState
import logre.domain.dog.DogRecord
import logre.domain.dog.Setting
import logre.domain.dog.TreatShare
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class TreatScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val now = Instant.parse("2026-12-28T14:00:00Z")
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val setAside = puppy.copy(settings = puppy.settings + Setting("share", TreatShare(10), now, now))
    private val chew = Samples.treat("chew", now.minusSeconds(600))
    private val some = Samples.treat("some", now.minusSeconds(60), Treat("Dry test", 46, TreatFood("dry", 12)))
    private val calls = mutableListOf<String>()
    private val actions = recordingActions { calls += it }

    private var state by mutableStateOf(ready())
    private var form by mutableStateOf<EventForm?>(null)

    private fun ready(
        vararg treats: Event,
        record: DogRecord = puppy,
    ) = Samples.ready(record, today) { copy(events = ShownEvents(treats.toList()).at(this@TreatScreenTest.now)) }

    private fun form(before: Event? = null) =
        EventForm(
            state.session,
            puppy.dog.id,
            "Test",
            EventToLog("new", before, before?.startedAt ?: now, "ann", ZoneOffset.UTC),
            isPage = true,
        )

    private fun text(
        @StringRes id: Int,
        vararg values: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *values)

    private fun shown(
        @StringRes id: Int,
    ) = compose.onNode(hasText(text(id)))

    private fun field(
        @StringRes id: Int,
    ) = compose.onNode(hasSetTextAction() and hasText(text(id)))

    private fun show() =
        compose.setContent {
            LogreTheme {
                val open = form
                if (open?.isPage == true) {
                    TreatFormScreen(open, state, actions.treats) { calls += "again" }
                } else {
                    TodayContent(PageState.Ready(state), false, actions, {}, {}, {}, treat = open)
                }
            }
        }

    private fun assertSays(
        said: String,
        state: TodayPage,
    ) {
        this.state = state
        compose.onNode(hasText(text(R.string.treats)) and hasText(said)).assertExists()
    }

    @Test
    fun theButtonSaysHowMuchOfTheShareIsUsed() {
        show()
        val setAsideKcal = 50
        assertSays("None today", ready())
        assertSays("91 kcal today", ready(chew, some))
        assertSays("0 of $setAsideKcal kcal today", ready(record = setAside))
        assertSays("45 of $setAsideKcal kcal today", ready(chew, record = setAside))
        assertSays("91 kcal today, ${91 - setAsideKcal} more than you set aside", ready(chew, some, record = setAside))
        assertSays("None today", ready(chew.copy(deletedAt = now)))
        assertSays("None today", ready(chew.copy(startedAt = now.minusSeconds(86_400))))
    }

    @Test
    fun theButtonIsOnlyAsCertainAsWhatWasRead() {
        show()
        val old = Samples.outOfDate
        assertSays("Last known: 45 kcal today. Others may have given treats.", ready(chew).copy(contact = old))
        assertSays("Last known: none today. Others may have given treats.", ready().copy(contact = old))

        fun events(events: ShownEvents) = ready().run { copy(shown = shown?.copy(events = events)) }
        assertSays("Today's treats aren't known yet", events(ShownEvents(isRead = false)))
        assertSays("The treats can't be read right now", events(ShownEvents(isRead = false, incomplete = true)))
        assertSays("Last known: 45 kcal today", events(ShownEvents(listOf(chew), isRead = false).at(now)))
        val unreadable = events(ShownEvents(listOf(chew), incomplete = true).at(now))
        assertSays("Last known: 45 kcal today. " + text(R.string.event_unreadable), unreadable)
    }

    /** Bo's phone may be fast, and then the treat is given already although it is logged for tomorrow. */
    @Test
    fun aTreatForATimeThatHasNotComeMakesTheSumUncertain() {
        show()
        val tomorrow = chew.copy(startedAt = Instant.parse("2026-12-29T00:30:00Z"))
        state = ready(tomorrow, record = setAside)
        val button = hasText(text(R.string.treats)) and hasText("Last known: 0 of 50 kcal today", substring = true)
        compose.onNode(button and hasText("hasn't come yet", substring = true)).assertExists()
        val later = "Last known: 45 of 50 kcal today. " + text(R.string.treat_ahead, "6:00\u202FPM")
        assertSays(later, ready(chew.copy(startedAt = Instant.parse("2026-12-28T18:00:00Z")), record = setAside))
        assertSays("45 of 50 kcal today", ready(chew.copy(startedAt = now.plusSeconds(300)), record = setAside))
    }

    @Test
    fun theDayThatWasChosenIsStillShownAfterMidnight() {
        form = form(chew)
        show()
        compose.onNode(hasText("Dec 26")).performScrollTo().performClick()
        state = Samples.ready(puppy, today.plusDays(2)) { copy(events = ShownEvents(listOf(chew)).at(now)) }
        compose.onNode(hasText("Dec 26") and isSelected()).assertExists()
        compose.onNode(hasText("Dec 28")).assertExists()
    }

    @Test
    fun oneTapGivesTheSameAgain() {
        state = ready(chew, some)
        form = form().copy(isPage = false)
        show()
        compose.onNode(hasClickAction() and hasText("12\u00A0g Dry test, 46 kcal")).performScrollTo().performClick()
        compose.onNode(hasClickAction() and hasText("Chew, 45 kcal")).performScrollTo().performClick()
        shown(R.string.treat_more).performScrollTo().performClick()
        assertEquals(listOf("give Dry test", "give Chew", "openPage"), calls)
    }

    @Test
    fun anybodysTreatCanBeUndoneRestoredAndChanged() {
        state = ready(chew)
        show()
        shown(R.string.undo).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.change)) and hasContentDescription("Chew", true)).performClick()
        state = ready(chew.copy(deletedAt = now))
        shown(R.string.restore).performScrollTo().performClick()
        assertEquals(listOf("undo chew", "correct chew", "restore chew"), calls)
    }

    @Test
    fun whatIsMissingIsSaidAfterSave() {
        form = form()
        show()
        shown(R.string.treat_kcal_problem).assertDoesNotExist()
        shown(R.string.save).performClick()
        shown(R.string.treat_name_problem).assertExists()
        shown(R.string.treat_kcal_problem).assertExists()
        shown(R.string.treat_grams).assertDoesNotExist()
    }

    @Test
    fun theDogsOwnFoodIsGivenByWeightAndShowsItsEnergy() {
        form = form()
        show()
        compose.onNode(hasText("Dry test")).performScrollTo().performClick()
        shown(R.string.save).performClick()
        shown(R.string.treat_grams_problem).assertExists()
        shown(R.string.treat_kcal).assertDoesNotExist()
        field(R.string.treat_grams).performScrollTo().performTextReplacement("12")
        compose.onNode(hasText("That is 46", substring = true)).assertExists()
        shown(R.string.treat_grams_problem).assertDoesNotExist()
    }

    @Test
    fun aFoodThatIsGoneIsStillWhatWasGiven() {
        val before = some.copy(details = Treat("Old food", 46, TreatFood("gone", 12)))
        state = ready(before)
        form = form(before)
        show()
        compose.onNode(hasText("Old food")).assertExists()
        shown(R.string.save).performClick()
        shown(R.string.treat_grams_problem).assertDoesNotExist()
    }

    @Test
    fun aCorrectionSaysWhatSomebodyElseHasMadeOfTheTreat() {
        state = ready(chew)
        form = form(chew)
        show()
        val theirs = chew.copy(details = Treat("Biscuit", 12), updatedAt = now, updatedBy = "bo")
        state = ready(theirs)
        compose.onAllNodes(hasText("Biscuit", substring = true)).onLast().assertExists()
        state = ready(theirs.copy(deletedAt = now))
        shown(R.string.treat_stays_undone).assertExists()
    }

    @Test
    fun whatWasTypedIsStillThereAfterTheAppWasEnded() {
        form = form()
        val tester = StateRestorationTester(compose)
        tester.setContent { LogreTheme { TreatFormScreen(checkNotNull(form), state, actions.treats) {} } }
        field(R.string.name).performScrollTo().performTextReplacement("Chew")
        tester.emulateSavedInstanceStateRestore()
        compose.onNode(hasSetTextAction() and hasText("Chew")).assertExists()
    }
}
