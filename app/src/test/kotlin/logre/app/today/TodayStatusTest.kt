package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.app.ui.StatusKind
import logre.app.ui.statusKind
import logre.app.ui.time
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Somebody who reads that the dog was fed doesn't feed it, so the line may not say more than the phone knows. */
@RunWith(AndroidJUnit4::class)
class TodayStatusTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private var state by mutableStateOf(day())

    @Before
    fun setUp() =
        compose.setContent {
            LogreTheme { TodayContent(PageState.Ready(state), false, recordingActions { }, {}, {}, {}) }
        }

    private fun day(vararg meals: Meal) = Samples.ready(puppy, today, meals.toList())

    private fun log(
        slotId: String,
        vararg logs: Pair<String, String>,
    ): Meal {
        val entries = logs.map { (by, at) -> Samples.given(by, 60, Instant.parse("${at}Z")) }
        val date = LocalDate.parse(logs.first().second.substringBefore("T"))
        return Meal(MealKey(date, slotId), entries)
    }

    private val lunch = "2026-12-28T12:10:00"

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun at(time: String) = time(LocalTime.parse(time))

    private fun assertSays(expected: String) = compose.onNodeWithText(expected).assertExists()

    @Test
    fun whenAndByWhom() {
        state = day(log("b", "ann" to lunch))
        assertSays(text(R.string.last_fed, at("12:10"), text(R.string.you)))
        assertSays(text(R.string.up_to_date))
        state = day(log("b", "bo" to lunch))
        assertSays(text(R.string.last_fed, at("12:10"), "Bo"))
        state = day(log("c", "bo" to "2026-12-27T17:02:00"))
        assertSays(text(R.string.last_fed, text(R.string.yesterday_at, at("17:02")), "Bo"))
        state = day()
        assertSays(text(R.string.no_meals_logged))
    }

    private fun since(time: String) = LastContact.At(Instant.parse("${time}Z"))

    private val fed get() = text(R.string.others_may_have_fed)

    private fun sinceWhen(time: String) = text(R.string.not_up_to_date_since, time) + " " + fed

    @Test
    fun sinceWhenThePhoneIsNotUpToDate() {
        val times =
            mapOf(
                since("2026-12-28T14:02:00") to at("14:02"),
                since("2026-12-27T23:59:00") to text(R.string.yesterday_at, at("23:59")),
                since("2026-12-26T14:02:00") to "Dec 26 " + at("14:02"),
            )
        val says =
            times.mapValues { (_, time) -> sinceWhen(time) to text(R.string.others_may_have_fed_since, time) } +
                (LastContact.Never to (text(R.string.never_up_to_date) + " " + fed to fed)) +
                (LastContact.Unknown to (text(R.string.last_contact_unknown) + " " + fed to fed))
        for ((last, expected) in says) {
            val (all, short) = expected
            state = day(log("b", "bo" to lunch)).copy(contact = Contact.NotUpToDate(last))
            assertSays(all)
            assertSays(text(R.string.last_known, at("12:10"), "Bo"))
            state = state.copy(sent = false)
            assertSays(short + " " + text(R.string.not_sent))
        }
    }

    @Test
    fun checkingTellsTheLastContactAndWarnsOfNothing() {
        state = day().copy(contact = Contact.Checking(since("2026-12-27T14:02:00")))
        assertSays(text(R.string.checking_last, text(R.string.yesterday_at, at("14:02"))))
        for (last in listOf(LastContact.Never, LastContact.Unknown)) {
            state = day().copy(contact = Contact.Checking(last))
            assertSays(text(R.string.checking))
        }
        state = state.copy(sent = false)
        assertSays(text(R.string.checking) + " " + text(R.string.not_sent))
        compose.onNodeWithText(fed, substring = true).assertDoesNotExist()
    }

    /** Where the household is, and not where the phone is. */
    @Test
    fun theDayAndTheTimeAreTheHouseholds() {
        val ready = day()
        val tokyo = ready.session.copy(timeZone = ZoneId.of("Asia/Tokyo"))
        state = ready.copy(session = tokyo, contact = Contact.NotUpToDate(since("2026-12-27T16:30:00")))
        assertSays(sinceWhen(at("01:30")))
        state = ready.copy(session = tokyo, contact = Contact.NotUpToDate(since("2026-12-27T14:30:00")))
        assertSays(sinceWhen(text(R.string.yesterday_at, at("23:30"))))
    }

    @Test
    fun onlyAPageThatIsNotUpToDateIsMarked() {
        val last = since("2026-12-28T14:02:00")
        for (sent in listOf(true, false)) {
            assertEquals(StatusKind.NOT_UP_TO_DATE, statusKind(Contact.NotUpToDate(last), sent))
            assertEquals(StatusKind.CHECKING, statusKind(Contact.Checking(last), sent))
        }
        assertEquals(StatusKind.UP_TO_DATE, statusKind(Contact.UpToDate, sent = true))
        assertEquals(StatusKind.NOT_SENT, statusKind(Contact.UpToDate, sent = false))
    }

    @Test
    fun aDayBeforeYesterdayHasItsDate() {
        state = day(log("c", "bo" to "2026-12-26T17:02:00"))
        compose
            .onNode(
                hasText("26", substring = true) and hasText(at("17:02") + " by Bo", substring = true),
            ).assertExists()
    }

    @Test
    fun aMealThatTwoHaveLoggedNamesNobody() {
        state = day(log("b", "ann" to lunch, "bo" to "2026-12-28T12:20:00"))
        assertSays(text(R.string.last_fed_at, text(R.string.one_or_other, at("12:10"), at("12:20"))))
        state = day(log("b", "ann" to lunch, "bo" to lunch))
        assertSays(text(R.string.last_fed_at, at("12:10")))
    }

    @Test
    fun aMealThatCannotBeReadMayBeLater() {
        val unreadable = log("b", "bo" to lunch).copy(hasUnreadable = true)
        state = day(log("a", "bo" to "2026-12-28T07:05:00"), unreadable)
        assertSays(text(R.string.last_known, at("07:05"), "Bo"))
        assertSays(text(R.string.up_to_date))
        assertSays(text(R.string.unreadable_meal_help))
        state = day(unreadable)
        assertSays(text(R.string.no_meals_known))
    }

    @Test
    fun aPhoneThatIsNotUpToDateOnlySaysWhatItKnows() {
        state = day().copy(contact = Samples.outOfDate)
        assertSays(text(R.string.no_meals_known))
        state = day(log("b", "ann" to lunch)).copy(sent = false)
        assertSays(text(R.string.last_fed, at("12:10"), text(R.string.you)))
        assertSays(text(R.string.not_synced))
    }

    @Test
    fun whatIsSkippedOrUndoneIsNoFood() {
        val breakfast = log("a", "bo" to "2026-12-28T07:05:00")
        for (change in listOf<(MealEntry) -> MealEntry>(
            { it.copy(state = MealEntry.State.SKIPPED, foods = emptyList()) },
            { it.copy(deleted = true) },
        )) {
            val later = log("b", "ann" to lunch)
            state = day(breakfast, later.copy(entries = later.entries.map(change)))
            assertSays(text(R.string.last_fed, at("07:05"), "Bo"))
        }
    }
}
