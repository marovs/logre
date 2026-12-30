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
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.dog.DogViewModel
import logre.app.food.FoodForm
import logre.app.food.FoodViewModel
import logre.domain.dog.DogRecord
import logre.domain.dog.WeightDraft
import logre.domain.dog.kilosText
import logre.domain.dog.toDraft
import logre.domain.food.toDraft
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

/**
 * Ann changes the same thing twice in a hurry, and what Bo made of it arrives in between, made before or after hers.
 * What Bo changed and Ann didn't touch is never replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LateChangesTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val start = Instant.parse("2026-12-28T17:00:00Z")
    private val today = LocalDate.of(2026, 12, 28)

    private enum class Note { STORED, HELD, LOST }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private inner class Household(
        scope: TestScope,
    ) {
        val clock = TestClock(start)
        val dogs = FakeDogs(clock).apply { records.value = listOf(fedPuppy("Ada", today)) }
        val dog = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
        val food = FoodViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, SavedStateHandle())
        val record get() = dogs.records.value.single()

        init {
            scope.backgroundScope.launch { dog.state.collect {} }
            scope.backgroundScope.launch { food.state.collect {} }
        }
    }

    /** Something with two fields that a form changes. */
    private abstract inner class Thing {
        abstract fun Household.open(): (field: Int, value: Int) -> Unit

        abstract fun DogRecord.field(field: Int): Int

        abstract fun DogRecord.changed(
            field: Int,
            value: Int,
            at: Instant,
        ): DogRecord
    }

    private val food =
        object : Thing() {
            override fun Household.open(): (Int, Int) -> Unit {
                food.open(
                    "Ada",
                    FoodForm.Kind.FOOD,
                    checkNotNull(food.state.value.ready).record?.foods?.first {
                        it.id ==
                            "dry"
                    },
                )
                val draft = checkNotNull(food.form.value?.food).toDraft('.')
                return { field, value ->
                    val new = if (field == 0) draft.copy(name = "$value") else draft.copy(energy = "$value")
                    food.save(new)
                    if (food.form.value != null) food.save(new)
                }
            }

            override fun DogRecord.field(field: Int) =
                foods.first { it.id == "dry" }.run { if (field == 0) name.toIntOrNull() ?: 0 else kcalPerKg }

            override fun DogRecord.changed(
                field: Int,
                value: Int,
                at: Instant,
            ) = copy(
                foods =
                    foods.map {
                        val new = if (field == 0) it.copy(name = "$value") else it.copy(kcalPerKg = value)
                        if (it.id == "dry") new.copy(updatedAt = at, updatedBy = "bo") else it
                    },
            )
        }

    private val dog =
        object : Thing() {
            override fun Household.open(): (Int, Int) -> Unit {
                dog.startEditing("Ada", reviewsAdultWeight = false)
                val draft = checkNotNull(dog.form.value?.before).toDraft('.')
                return { field, value ->
                    val new = if (field == 0) draft.copy(name = "$value") else draft.copy(breed = "$value")
                    dog.save(new, null)
                    if (dog.form.value != null) dog.save(new, null)
                }
            }

            override fun DogRecord.field(field: Int) =
                (if (field == 0) dog.name else dog.breed.orEmpty()).toIntOrNull() ?: 0

            override fun DogRecord.changed(
                field: Int,
                value: Int,
                at: Instant,
            ): DogRecord {
                val new = if (field == 0) dog.copy(name = "$value") else dog.copy(breed = "$value")
                return copy(dog = new.copy(changedAt = at, changedBy = "bo"))
            }
        }

    /** The day counts back from today. */
    private val weight =
        object : Thing() {
            private fun day(value: Int) = today.minusDays(value % 10L)

            override fun Household.open(): (Int, Int) -> Unit {
                val ready = checkNotNull(dog.state.value.ready)
                val shown = checkNotNull(ready.expected).weights.first()
                dog.startCorrecting("Ada", shown.id)
                val draft = WeightDraft(kilosText(shown.grams, '.'), shown.day())
                return { field, value ->
                    val new =
                        if (field ==
                            0
                        ) {
                            draft.copy(kilos = kilosText(value, '.'))
                        } else {
                            draft.copy(date = day(value))
                        }
                    dog.save(new)
                    if (dog.weightForm.value != null) dog.save(new)
                }
            }

            private fun logre.domain.dog.Weight.day() = measuredAt.atZone(session.timeZone).toLocalDate()

            override fun DogRecord.field(field: Int) =
                weights.first().run { if (field == 0) grams else (today.toEpochDay() - day().toEpochDay()).toInt() }

            override fun DogRecord.changed(
                field: Int,
                value: Int,
                at: Instant,
            ): DogRecord {
                val old = weights.first()
                val measured = day(value).atTime(12, 0).atZone(session.timeZone).toInstant()
                val new = if (field == 0) old.copy(grams = value) else old.copy(measuredAt = measured)
                return copy(weights = listOf(new.copy(changedAt = at, changedBy = "bo")) + weights.drop(1))
            }
        }

    private fun Thing.valueOf(
        field: Int,
        number: Int,
    ) = if (this === weight && field == 1) number % 10 else number

    private fun TestScope.run(
        seed: Int,
        name: String,
        thing: Thing,
    ) = with(thing) {
        val random = Random(seed)
        val home = Household(this@run)
        runCurrent()
        val note = Note.entries.random(random)
        val (first, second, theirs) = List(3) { random.nextInt(2) }
        val isBoFirst = random.nextBoolean()
        val isBeforeOpening = random.nextBoolean()
        val what =
            "Seed $seed, $name: $note, fields $first $second $theirs, older $isBoFirst, before opening $isBeforeOpening"
        home.dogs.server = CompletableDeferred()
        if (note != Note.STORED) home.dogs.note = CompletableDeferred()

        fun arrives() {
            val at = home.clock.now.plusSeconds(if (isBoFirst) -3_600 else 30)
            home.dogs.edit("Ada") { it.changed(theirs, 3_333, at) }
            runCurrent()
        }
        home.clock.now = home.clock.now.plusSeconds(60)
        home.run { open() }(first, 3_551)
        runCurrent()
        if (isBeforeOpening) arrives()
        val save = home.run { open() }
        if (!isBeforeOpening) arrives()
        if (note == Note.HELD) home.dogs.note.complete(Unit)
        if (note == Note.LOST) home.dogs.note.completeExceptionally(NotNotedException())
        home.dogs.note = CompletableDeferred(Unit)
        runCurrent()
        home.clock.now = home.clock.now.plusSeconds(60)
        save(second, 3_772)
        runCurrent()
        val isTheirsLast = theirs != first || note == Note.STORED || (note == Note.LOST && !isBeforeOpening)
        assertEquals(valueOf(second, 3_772), home.record.field(second), what)
        if (theirs != second && isTheirsLast) assertEquals(valueOf(theirs, 3_333), home.record.field(theirs), what)
        if (theirs != second && !isTheirsLast) assertEquals(valueOf(first, 3_551), home.record.field(first), what)
        theirs != second && isTheirsLast
    }

    @Test
    fun `what somebody else changed is never replaced by what only the form still had`() =
        runTest(timeout = 5.minutes) {
            for ((name, thing) in mapOf("food" to food, "dog" to dog, "weight" to weight)) {
                val kept = (1..200).count { run(it, name, thing) }
                assertTrue(kept > 50, "Only $kept of them kept what Bo changed of the $name")
            }
        }
}
