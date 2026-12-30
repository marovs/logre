package logre.app.today

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.FakeClosedNotices
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeEvents
import logre.app.FakeMeals
import logre.app.FakeMembers
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.Session
import logre.app.fedPuppy
import logre.domain.contact.Contact
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class TodayReturnTest {
    @get:Rule
    val compose = createComposeRule()

    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val phone = FakeContacts(clock)
    private val meals = FakeMeals()
    private val drawn = mutableListOf<Contact>()

    private val owner =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }

    @Test
    fun theFirstThingDrawnWhenTodayComesBackIsNotUpToDate() {
        val session = Session("ann", "home", ZoneOffset.UTC)
        val dogs = FakeDogs(clock).apply { records.value = listOf(fedPuppy("Ada", LocalDate.of(2026, 12, 28))) }
        val viewModel =
            TodayViewModel(
                FakeSessions(session),
                dogs,
                meals,
                FakeEvents(clock),
                FakeMembers(),
                FakeClosedNotices(),
                phone.follow(),
                clock,
                SavedStateHandle(),
            )
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val contact = (state as? TodayState.Ready)?.contact
                SideEffect { if (contact != null) drawn += contact }
            }
        }
        compose.waitUntil(5_000) { drawn.lastOrNull() == Contact.UpToDate }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        phone.slept = Duration.ofHours(1)
        meals.neverAnswers = true
        drawn.clear()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue("$drawn", drawn.isNotEmpty() && drawn.all { it is Contact.Checking })
    }
}
