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
import logre.app.dog.DogViewModel
import logre.app.today.TodayViewModel
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightQuestion
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.kilosText
import logre.domain.dog.stored
import logre.domain.dog.weightQuestion
import logre.domain.dog.with
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** A question about a weight is on two pages, and it must not matter where it is answered. */
@OptIn(ExperimentalCoroutinesApi::class)
class SameAnswerTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val start = Instant.parse("2026-12-28T17:00:00Z")
    private val today = LocalDate.of(2026, 12, 28)

    private enum class Before {
        NOTHING,
        OWN_WEIGHT,
        SAME_ANSWER,
        OTHER_ANSWER,
        THEIR_ANSWER,
        THEIR_WEIGHT,
        THEIR_CORRECTION,
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun puppy(random: Random): DogRecord {
        val puppy = fedPuppy("Ada", today)
        val more =
            List(1 + random.nextInt(3)) {
                val measured = start.minusSeconds(3_600L * (1 + random.nextInt(140)))
                val created = minOf(start.minusSeconds(60), measured.plusSeconds(3_600L * random.nextInt(48)))
                Weight("more$it", 2_600 + 50 * random.nextInt(60), measured, created, usedBefore = emptyList())
            }
        return puppy.copy(weights = puppy.weights + more)
    }

    private data class Outcome(
        val record: DogRecord,
        val isRefused: Boolean,
        val writes: Int,
    )

    private fun TestScope.answered(
        seed: Int,
        puppy: DogRecord,
        question: WeightQuestion,
        onToday: Boolean,
    ): Pair<Before, Outcome> {
        val random = Random(seed + 1_000_000)
        val clock = TestClock(start)
        val dogs = FakeDogs(clock).apply { records.value = listOf(puppy) }
        val dog = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
        val contacts = FakeContacts(clock) { testScheduler.currentTime }.follow()
        val day =
            TodayViewModel(
                FakeSessions(session),
                dogs,
                FakeMeals(),
                FakeEvents(clock),
                FakeMembers(),
                FakeClosedNotices(),
                contacts,
                clock,
                SavedStateHandle(),
            )
        backgroundScope.launch { dog.state.collect {} }
        backgroundScope.launch { day.state.collect {} }
        runCurrent()
        val before = Before.entries.random(random)
        val (first, second) = List(2) { random.nextBoolean() }
        val grams = 2_600 + 50 * random.nextInt(60)
        if (random.nextBoolean()) dogs.note = CompletableDeferred()

        fun answer(use: Boolean) = if (onToday) day.answer("Ada", question, use) else dog.answer("Ada", question, use)

        fun theirs(change: (Weight) -> Weight) =
            dogs.edit("Ada") { record ->
                val asked = record.weights.first { it.id == question.weightId }
                record.with(checkNotNull(record.changeWeight(change(asked))).stored("bo", clock.now))
            }
        when (before) {
            Before.NOTHING -> Unit
            Before.OWN_WEIGHT -> {
                val draft = WeightDraft(kilosText(grams, '.'), today.minusDays(random.nextLong(8)))
                dog.log("Ada", "own", draft)
            }
            Before.SAME_ANSWER -> answer(second)
            Before.OTHER_ANSWER -> answer(!second)
            Before.THEIR_ANSWER -> theirs { it.decided(first) }
            Before.THEIR_WEIGHT ->
                theirs { Weight("theirs", grams, clock.now, clock.now, usedBefore = emptyList()) }
            Before.THEIR_CORRECTION -> theirs { it.copy(grams = grams) }
        }
        runCurrent()
        clock.now = clock.now.plusSeconds(1)
        val writes = dogs.changes.size
        answer(second)
        runCurrent()
        val isRefused = if (onToday) day.refused.value else dog.refused.value
        val made = dogs.changes.drop(writes).count { !it.changesNothing }
        dogs.note.complete(Unit)
        runCurrent()
        return before to Outcome(dogs.records.value.single(), isRefused, made)
    }

    @Test
    fun `an answer on Today stores exactly what the same answer on the page for the dog stores`() =
        runTest(timeout = 5.minutes) {
            val stored = mutableMapOf<Before, Int>()
            val refused = mutableMapOf<Before, Int>()
            for (seed in 1..1_500) {
                val puppy = puppy(Random(seed))
                val question = puppy.weightQuestion ?: continue
                val (before, onToday) = answered(seed, puppy, question, onToday = true)
                val (_, onDog) = answered(seed, puppy, question, onToday = false)
                assertEquals(onDog, onToday, "Seed $seed, $before")
                if (onToday.isRefused) assertEquals(0, onToday.writes, "Seed $seed, $before")
                if (before == Before.SAME_ANSWER) assertEquals(0, onToday.writes, "Seed $seed")
                if (before == Before.THEIR_ANSWER) assertTrue(onToday.isRefused, "Seed $seed")
                (if (onToday.isRefused) refused else stored).merge(before, 1, Int::plus)
            }
            assertEquals(Before.entries.toSet() - Before.THEIR_ANSWER, stored.keys.toSet())
            assertEquals(Before.entries.toSet() - Before.NOTHING - Before.SAME_ANSWER, refused.keys.toSet())
        }
}
