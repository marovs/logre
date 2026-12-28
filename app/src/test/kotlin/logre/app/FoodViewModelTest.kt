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
import logre.domain.Amount
import logre.domain.AmountDraft
import logre.domain.AmountKind
import logre.domain.DayPlan
import logre.domain.DogRecord
import logre.domain.FoodDraft
import logre.domain.FoodKind
import logre.domain.FoodMix
import logre.domain.FoodMixDraft
import logre.domain.FoodPart
import logre.domain.MealSlots
import logre.domain.MealSlotsDraft
import logre.domain.savedMealSlots
import logre.domain.toDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FoodViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val saved = SavedStateHandle()
    private val newDry = FoodDraft("New", FoodKind.DRY, "3900")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        FoodViewModel(FakeSessions(session), dogs, clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun record(dogId: String = "Ada") = dogs.records.value.first { it.dog.id == dogId }

    private fun unfed(record: DogRecord) =
        record.copy(
            settings = record.settings.filterNot { it.value is FoodMix || it.value is MealSlots },
            foods = emptyList(),
        )

    private fun grams(record: DogRecord = record()) = (record.plan(today) as? DayPlan.Calculated)?.foods

    @Test
    fun `a dog from before foods existed gets a plan in two short steps, without waiting for the server`() =
        runTest {
            dogs.edit("Ada", ::unfed)
            dogs.server = CompletableDeferred()
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(newDry)
            assertNull(viewModel.form.value)
            assertEquals(FoodMix(listOf(FoodPart(record().foods.single().id, 100))), record().foodMix)
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            viewModel.save(MealSlotsDraft.threeMeals())
            assertEquals(3, assertIs<DayPlan.Calculated>(record().plan(today)).meals.size)
        }

    @Test
    fun `another food changes no amounts until the shares are changed`() =
        runTest {
            val before = grams()
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(newDry)
            assertEquals(3, record().foods.size)
            assertEquals(before, grams())
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            val new = record().foods.last().id
            viewModel.save(FoodMixDraft(mapOf("dry" to "", "wet" to "30", new to "70")))
            assertEquals(setOf("wet", new), assertNotNull(grams()).map { it.foodId }.toSet())
        }

    @Test
    fun `a first food never replaces a mix that somebody else has made in the meantime`() =
        runTest {
            val full = record()
            dogs.edit("Ada", ::unfed)
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            dogs.edit("Ada") { full }
            runCurrent()
            viewModel.save(newDry)
            assertEquals(full.foodMix, record().foodMix)
        }

    @Test
    fun `a first food gets no share while the phone may be missing the real mix`() =
        runTest {
            dogs.edit("Ada", ::unfed)
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            dogs.isCurrent.value = false
            runCurrent()
            assertTrue(assertIs<FoodState.Ready>(viewModel.state.value).isMissingHere)
            viewModel.save(newDry)
            assertNull(record().foodMix)
        }

    @Test
    fun `a food in the plan can't be deleted, others can, and come back unchanged`() =
        runTest {
            val before = grams()
            val viewModel = open()
            viewModel.setDeleted("Ada", record().foods.first(), deleted = true)
            assertTrue(viewModel.refused.value)
            assertFalse(record().foods.any { it.deleted })
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(newDry)
            val new = record().foods.last()
            viewModel.setDeleted("Ada", new, deleted = true)
            assertFalse(viewModel.refused.value)
            assertTrue(record().foods.last().deleted)
            viewModel.setDeleted("Ada", record().foods.last(), deleted = false)
            assertEquals(new, record().foods.last())
            assertEquals(before, grams())
        }

    @Test
    fun `saving what was shown stores nothing, so that a newer change stays`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            val shown = assertNotNull(viewModel.form.value).before
            dogs.addSetting(session, "Ada", Amount.Calculated(-10))
            runCurrent()
            viewModel.save(shown.amount.toDraft())
            assertEquals(Amount.Calculated(-10), record().amount)
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            viewModel.save(assertNotNull(record().savedMealSlots).toDraft())
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            viewModel.save(FoodMixDraft(mapOf("dry" to "70", "wet" to "30")))
            assertEquals(5, record().settings.size)
        }

    @Test
    fun `mistakes and unlikely amounts store nothing and keep the form open`() =
        runTest {
            val before = record()
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(newDry.copy(energy = "390"))
            assertNotNull(viewModel.form.value)
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            viewModel.save(FoodMixDraft(mapOf("dry" to "70", "wet" to "20")))
            assertNotNull(viewModel.form.value)
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(AmountDraft(AmountKind.PINNED, "50"))
            viewModel.save(AmountDraft(AmountKind.PINNED, "1", isConfirmed = true))
            assertNotNull(viewModel.form.value)
            assertEquals(before, record())
        }

    @Test
    fun `an open form belongs to its dog after a restart, also if another dog is shown`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            val first = open()
            first.select("Bob")
            runCurrent()
            first.open("Bob", FoodForm.Kind.AMOUNT)
            val second = open()
            assertEquals("Bob", assertNotNull(second.form.value).before.dog.id)
            second.save(AmountDraft(AmountKind.LESS, "10"))
            assertEquals(Amount.Calculated(-10), record("Bob").amount)
            assertEquals(Amount.Calculated(0), record("Ada").amount)
        }

    @Test
    fun `a refused change is told about`() =
        runTest {
            dogs.server = CompletableDeferred()
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(AmountDraft(AmountKind.LESS, "10"))
            assertFalse(viewModel.refused.value)
            dogs.server.completeExceptionally(RefusedException())
            runCurrent()
            assertTrue(viewModel.refused.value)
        }
}
