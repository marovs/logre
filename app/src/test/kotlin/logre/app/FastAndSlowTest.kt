package logre.app

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.data.Session
import logre.app.dog.DogNotice
import logre.app.dog.DogViewModel
import logre.app.food.FoodViewModel
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.Setting
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.recentChanges
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The same taps lead to the same, whether or not the phone notes each of them before the next. */
@OptIn(ExperimentalCoroutinesApi::class)
class FastAndSlowTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val start = Instant.parse("2026-12-28T17:00:00Z")
    private val today = LocalDate.of(2026, 12, 28)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private data class Outcome(
        val record: DogRecord,
        val plan: DayPlan,
        val changes: List<PlanChange>,
        val notice: DogNotice?,
    )

    private fun TestScope.run(
        seed: Int,
        taps: Int,
        isFast: Boolean,
    ): Pair<String, Outcome> {
        val clock = TestClock(start)
        val dogs = FakeDogs(clock)
        val puppy = puppyWithQuestions(start, session.timeZone)
        val less = Setting("less", Amount.Calculated(-10), start.minusSeconds(3_600), start.minusSeconds(3_600))
        val asked = if (seed % 3 < 2) puppy else puppy.withLowerWeight(start)
        dogs.records.value = listOf(if (seed % 4 < 2) asked else asked.copy(settings = asked.settings + less))
        val dog = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
        val food = FoodViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
        backgroundScope.launch { dog.state.collect {} }
        backgroundScope.launch { food.state.collect {} }
        runCurrent()
        if (isFast) dogs.note = CompletableDeferred()
        val person = Tapping(dog, food, clock, seed)
        val done =
            List(taps) {
                clock.now = clock.now.plusSeconds(1)
                person.tap().also { runCurrent() }
            }
        dogs.note.complete(Unit)
        runCurrent()
        val record = dogs.records.value.single()
        val sorted = record.copy(foods = record.foods.sortedBy { it.id })
        return done.joinToString() to
            Outcome(sorted, sorted.plan(today), sorted.recentChanges(today, clock.now), dog.notice.value)
    }

    @Test
    fun `two or three changes in a hurry end like the same changes with time between them`() =
        runTest(timeout = 5.minutes) {
            var different = 0
            var undone = 0
            var answered = 0
            for (seed in 1..600) {
                val taps = 2 + seed % 2
                val (done, slow) = run(seed, taps, isFast = false)
                val (alsoDone, fast) = run(seed, taps, isFast = true)
                val what = "Seed $seed: $done"
                assertEquals(done, alsoDone, what)
                assertEquals(slow.record.dog, fast.record.dog, what)
                assertEquals(slow.record.weights, fast.record.weights, what)
                assertEquals(slow.record.settings, fast.record.settings, what)
                assertEquals(slow.record.foods, fast.record.foods, what)
                assertEquals(slow.changes, fast.changes, what)
                if (Tapping.SAME_AGAIN !in done) assertEquals(slow.notice, fast.notice, what)
                assertEquals(slow.plan, fast.plan, what)
                if (slow.changes.isNotEmpty()) different++
                if (slow.record.settings.any { it.deletedAt != null }) undone++
                if (slow.record.weights.any { it.id == "low" && it.decision != null }) answered++
            }
            assertTrue(different > 200, "Only $different of them changed the food")
            assertTrue(undone > 20, "Only $undone of them took a setting back")
            assertTrue(answered > 20, "Only $answered of them answered about a weight")
        }
}
