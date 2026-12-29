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
import logre.app.ui.time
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
    fun setUp() = compose.setContent { LogreTheme { TodayContent(state, false, recordingActions { }, {}, {}, {}, {}) } }

    private fun day(vararg meals: Meal) = Samples.ready(puppy, today, meals.toList())

    private fun log(
        slotId: String,
        vararg logs: Pair<String, String>,
    ): Meal {
        val entries = logs.map { (by, at) -> Samples.given(by, 60).copy(at = Instant.parse("${at}Z")) }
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

    @Test
    fun theIconSaysTheSameAsTheText() {
        assertEquals(StatusKind.UP_TO_DATE, statusKind(sent = true, current = true))
        assertEquals(StatusKind.NOT_SENT, statusKind(sent = false, current = true))
        for (sent in listOf(true, false)) assertEquals(StatusKind.CHECKING, statusKind(sent, current = false))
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
    fun aPhoneThatHasNotCheckedOnlySaysWhatItKnows() {
        state = day(log("b", "bo" to lunch)).copy(current = false)
        assertSays(text(R.string.last_known, at("12:10"), "Bo"))
        assertSays(text(R.string.not_current))
        state = day().copy(current = false)
        assertSays(text(R.string.no_meals_known))
        state = day(log("b", "ann" to lunch)).copy(sent = false)
        assertSays(text(R.string.last_fed, at("12:10"), text(R.string.you)))
        assertSays(text(R.string.not_synced))
        state = state.copy(current = false)
        assertSays(text(R.string.not_current) + " " + text(R.string.not_synced))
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
