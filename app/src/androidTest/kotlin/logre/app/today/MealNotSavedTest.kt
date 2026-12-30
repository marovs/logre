package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import logre.app.Phone
import logre.app.Phones
import logre.app.R
import logre.app.Samples
import logre.app.SlowDisk
import logre.app.data.AppClock
import logre.app.data.ClosedNotices
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.data.SavedLogs
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.Unsaved
import logre.app.data.today
import logre.app.newSettings
import logre.app.ui.LogreTheme
import logre.app.unsaved.UnsavedBar
import logre.app.waitingFor
import logre.domain.meal.MealStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/** The phone is full for a moment, so a meal that somebody has given isn't saved. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MealNotSavedTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private val disk = SlowDisk()
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var clock: Clock
    private lateinit var today: LocalDate
    private lateinit var viewModel: TodayViewModel

    private val noNotices =
        object : ClosedNotices {
            override fun observe() = flowOf(emptySet<String>())

            override suspend fun close(id: String) = Unit
        }

    @Before
    fun setUp() {
        waitingFor("a phone with a dog") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), AppClock()).found("Test")
            today = AppClock().today(session)
            phone.store(session, Samples.puppy(today.minusDays(3), session.timeZone))
        }
        clock = Clock.fixed(today.atTime(LocalTime.of(12, 30)).atZone(session.timeZone).toInstant(), session.timeZone)
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        viewModel =
            TodayViewModel(
                sessions,
                phone.dogs(clock),
                phone.meals(clock),
                phone.events(clock),
                FirestoreMemberRepository(phone.firestore, clock),
                noNotices,
                phone.follower(clock),
                clock,
                SavedStateHandle(),
            )
        phones.closeAfterTest(viewModel)
        compose.setContent {
            LogreTheme {
                Column {
                    Box(Modifier.weight(1f)) { TodayScreen({}, {}, {}, viewModel) }
                    val unsaved by remember { phone.writes.observe() }.collectAsState(Unsaved())
                    UnsavedBar(unsaved, phone.writes::tryAgain, phone.writes::forget)
                }
            }
        }
        compose.waitUntilAtLeastOneExists(button(R.string.breakfast, R.string.mark_given), LIMIT)
        ready { it.sent }
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun button(
        @StringRes meal: Int,
        @StringRes button: Int,
    ) = hasContentDescription(text(R.string.label_and_value, text(meal), text(button)))

    private fun tap(
        @StringRes meal: Int,
        @StringRes button: Int,
    ) = compose.onNode(button(meal, button)).performScrollTo().performClick()

    private fun ready(until: (TodayState.Ready) -> Boolean) =
        waitingFor("Today") { viewModel.state.filterIsInstance<TodayState.Ready>().first(until) }

    private fun TodayState.Ready.isLogged(slot: String) =
        shown?.meals?.any { it.meal.key.slotId == slot && it.meal.status is MealStatus.Logged } == true

    private fun assertSaid(vararg parts: String) {
        val said = parts.map { hasText(it, substring = true) }.reduce { all, part -> all and part }
        compose.waitUntilAtLeastOneExists(said, LIMIT)
        compose.onNode(said).assertIsDisplayed()
    }

    @Test
    fun aMealThatFailsBehindAFormIsStillToldAboutWhenTheFormHasBeenSaved() {
        disk.hold()
        tap(R.string.breakfast, R.string.mark_given)
        ready { !it.sent }
        tap(R.string.dinner, R.string.more_choices)
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.save)), LIMIT)
        disk.fail()
        ready { it.sent }
        compose.onNodeWithText(text(R.string.save)).performSemanticsAction(SemanticsActions.OnClick)
        ready { it.isLogged("c") && it.sent }
        assertTrue(!ready { true }.isLogged("a"))
        assertSaid(text(R.string.not_saved_title), text(R.string.breakfast))
    }

    @Test
    fun twoMealsThatFailAreBothToldAboutUntilTheyAreSaved() {
        disk.fail()
        tap(R.string.breakfast, R.string.mark_given)
        assertSaid(text(R.string.not_saved_title), text(R.string.breakfast))
        disk.fail()
        tap(R.string.lunch, R.string.mark_given)
        val two = ApplicationProvider.getApplicationContext<Context>().resources
        assertSaid(two.getQuantityString(R.plurals.not_saved_count, 2, 2))

        tap(R.string.breakfast, R.string.mark_given)
        ready { it.isLogged("a") && it.sent }
        assertSaid(text(R.string.not_saved_title), text(R.string.lunch))

        compose.onNode(hasText(text(R.string.see))).performClick()
        compose.onNodeWithText(text(R.string.try_again)).performClick()
        ready { it.isLogged("b") && it.sent }
        waitingFor("the list to be empty") { phone.writes.observe().first { it == Unsaved() } }
        val stored = phone.stored(session, phone.meals(clock).observe(session, "Test", today))
        assertEquals(setOf("a", "b"), stored.filter { it.status is MealStatus.Logged }.map { it.key.slotId }.toSet())
        assertEquals(listOf(clock.instant()), stored.flatMap { it.entries }.map { it.at }.distinct())
    }

    @Test
    fun aMealThatFailedIsToldAboutAfterARestartWhenThePhoneHasHadRoomSince() {
        disk.fail()
        tap(R.string.breakfast, R.string.mark_given)
        assertSaid(text(R.string.not_saved_title), text(R.string.breakfast))
        tap(R.string.lunch, R.string.mark_given)
        ready { it.isLogged("b") && it.sent }
        val afterRestart = SavedLogs(disk)
        val left = waitingFor("the list") { afterRestart.observe().first { it?.hasWaiting == false } }
        val told = checkNotNull(left).told(session.uid).single()
        assertTrue(
            told.log.writes
                .single()
                .path
                .endsWith("${today}_a"),
        )
    }

    @Test
    fun aMealThatFailedCanBeRemovedFromTheListWhileThePhoneIsStillFull() {
        disk.fail()
        tap(R.string.breakfast, R.string.mark_given)
        assertSaid(text(R.string.not_saved_title), text(R.string.breakfast))
        disk.fail()
        compose.onNode(hasText(text(R.string.see))).performClick()
        compose.onNodeWithText(text(R.string.remove_from_list)).performClick()
        waitingFor("the list to be empty") { phone.writes.observe().first { it == Unsaved() } }
        assertTrue(!ready { true }.isLogged("a"))
    }

    @Test
    fun aTripThatFailedIsToldAboutUntilItIsSaved() {
        disk.fail()
        compose.onNode(hasText(text(R.string.toilet)) and hasClickAction()).performScrollTo().performClick()
        val answer = hasText(text(R.string.nothing_happened)) and hasClickAction()
        compose.waitUntilAtLeastOneExists(answer, LIMIT)
        compose.onNode(answer).performScrollTo().performClick()
        assertSaid(text(R.string.not_saved_title), text(R.string.nothing_happened))

        compose.onNode(hasText(text(R.string.see))).performClick()
        compose.onNodeWithText(text(R.string.try_again)).performClick()
        waitingFor("the list to be empty") { phone.writes.observe().first { it == Unsaved() } }
        val stored = phone.stored(session, phone.events(clock).observe(session, "Test", session.eventsFrom(today)))
        assertEquals(clock.instant(), stored?.single()?.startedAt)
        ready {
            it.shown
                ?.events
                ?.lastTrip
                ?.trip
                ?.event
                ?.id == stored?.single()?.id
        }
    }

    private companion object {
        const val LIMIT = 20_000L
    }
}
