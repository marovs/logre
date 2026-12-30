package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.R
import logre.app.Samples
import logre.app.clickWhenStill
import logre.app.data.AppClock
import logre.app.data.ClosedNotices
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.newSettings
import logre.app.ui.LogreTheme
import logre.app.writtenAndRead
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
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
import kotlin.time.Duration.Companion.seconds

/** Logs and questions that Android ends the app under, at noon and at night. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TodayRecreationTest {
    @get:Rule
    val phones = Phones()

    @get:Rule
    val compose = createComposeRule()

    private lateinit var clock: Clock
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var saved: SavedStateHandle
    private lateinit var viewModel: TodayViewModel
    private val screen by lazy { StateRestorationTester(compose) }
    private lateinit var today: LocalDate

    private fun <T> waiting(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    private val noNotices =
        object : ClosedNotices {
            override fun observe(): Flow<Set<String>> = MutableStateFlow(emptySet())

            override suspend fun close(id: String) = Unit
        }

    private fun newViewModel(): TodayViewModel {
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        return phones.closeAfterTest(
            TodayViewModel(
                sessions = sessions,
                dogs = phone.dogs(clock),
                meals = meals(),
                events = phone.events(clock),
                members = FirestoreMemberRepository(phone.firestore, clock),
                closedNotices = noNotices,
                contacts = phone.follower(),
                clock = clock,
                saved = saved,
            ),
        )
    }

    private fun meals() = phone.meals(clock)

    private fun stored(date: LocalDate = today): List<Meal> =
        phone.stored(session, meals().observe(session, "Test", date))

    @Before
    fun setUp() {
        waiting {
            phone = phones.start()
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), AppClock()).found("Test")
            today = AppClock().today(session)
            phone.store(session, Samples.puppy(today.minusDays(3), session.timeZone))
        }
    }

    private fun startAt(time: LocalTime) {
        clock = Clock.fixed(today.atTime(time).atZone(session.timeZone).toInstant(), session.timeZone)
        saved = SavedStateHandle()
        viewModel = newViewModel()
        screen.setContent { LogreTheme { TodayScreen({}, {}, onJoin = {}, viewModel) } }
        waitFor(text(R.string.not_given_yet))
    }

    private fun endTheProcess() {
        saved = saved.writtenAndRead()
        viewModel = newViewModel()
        screen.emulateSavedInstanceStateRestore()
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 20_000)

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun tapOn(
        @StringRes meal: Int,
        @StringRes button: Int,
        first: Boolean = true,
    ) {
        val nodes = compose.onAllNodes(hasContentDescription(text(R.string.label_and_value, text(meal), text(button))))
        val node = if (first) nodes.onFirst() else nodes[nodes.fetchSemanticsNodes().lastIndex]
        node.performScrollTo().performClick()
    }

    @Test
    fun aHalfWrittenLogComesBackAndTellsAboutOneThatArrivedMeanwhile() {
        startAt(LocalTime.of(12, 30))
        tapOn(R.string.lunch, R.string.more_choices)
        val grams = hasSetTextAction() and hasText(text(R.string.grams_of_food, "Dry test"))
        compose.onNode(grams).performScrollTo().performTextReplacement("21")
        val key = MealKey(today, "b")
        val bo = waiting { phones.start() }
        waiting {
            Admin.setMember(session.householdId, bo.uid, "active")
            val entry = MealEntry(bo.uid, bo.uid, MealEntry.State.GIVEN, clock.instant())
            bo.meals(clock).log(session.copy(uid = bo.uid), "Test", key, entry)
        }
        endTheProcess()
        waitFor(text(R.string.already_logged))
        compose.onNode(grams and hasText("21")).assertExists()
        compose.clickWhenStill(hasText(text(R.string.save)))
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.log_anyway)), 20_000)
        assertEquals(listOf(bo.uid), stored().single().entries.map { it.by })
        compose.clickWhenStill(hasText(text(R.string.log_anyway)))
        waitFor(text(R.string.logged_by_several))
        val meal = stored().single()
        assertTrue(meal.status is MealStatus.LoggedBySeveral)
        val mine = meal.entries.single { it.by == session.uid }
        assertEquals(21, mine.foods.single { it.foodId == "dry" }.grams)
    }

    @Test
    fun theQuestionAboutWhichDayComesBackAndTheAnswerIsStoredOnThatDay() {
        startAt(LocalTime.of(0, 30))
        waitFor(text(R.string.yesterday_not_logged))
        tapOn(R.string.dinner, R.string.mark_given, first = false)
        waitFor(text(R.string.which_day))
        endTheProcess()
        waitFor(text(R.string.which_day))
        compose.onNodeWithText(text(R.string.meal_yesterday)).performClick()
        waitFor(text(R.string.not_given_yet))
        val meal = stored(today.minusDays(2)).single()
        assertEquals(MealKey(today.minusDays(1), "c"), meal.key)
        assertEquals(clock.instant(), meal.entries.single().at)
    }
}
