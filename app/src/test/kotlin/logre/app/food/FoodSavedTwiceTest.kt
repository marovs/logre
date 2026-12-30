package logre.app.food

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
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.NotNotedException
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.writtenAndRead
import logre.domain.dog.Amount
import logre.domain.dog.ChangedBy
import logre.domain.dog.FoodMix
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.BagReading
import logre.domain.food.DayPlan
import logre.domain.food.Food
import logre.domain.food.FoodDraft
import logre.domain.food.FoodKind
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft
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

/** A form that is opened again before the phone has noted what was saved in it. */
@OptIn(ExperimentalCoroutinesApi::class)
class FoodSavedTwiceTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val bo = session.copy(uid = "bo")
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private var saved = SavedStateHandle()
    private val less = AmountDraft(AmountKind.LESS, "10")
    private val more = AmountDraft(AmountKind.MORE, "5")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        FoodViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun record() = dogs.records.value.first()

    private fun dry() = record().foods.first { it.id == "dry" }

    private fun hold() {
        dogs.note = CompletableDeferred()
    }

    private fun TestScope.noted() {
        dogs.note.complete(Unit)
        dogs.note = CompletableDeferred(Unit)
        runCurrent()
    }

    private fun TestScope.notNoted() {
        dogs.note.completeExceptionally(NotNotedException())
        dogs.note = CompletableDeferred(Unit)
        runCurrent()
    }

    /** What [by] stores on another phone, or on this one through the bar for what wasn't saved. */
    private suspend fun TestScope.store(
        by: Session,
        amount: Amount,
    ) {
        val held = dogs.note
        dogs.note = CompletableDeferred(Unit)
        clock.now = clock.now.plusSeconds(1)
        dogs.addSetting(by, "Ada", amount)
        dogs.note = held
        runCurrent()
    }

    private fun FoodViewModel.ready() = assertIs<FoodState.Ready>(state.value)

    private fun FoodViewModel.by() =
        form.value?.let { open -> open.changedBy(assertNotNull(ready().recordFor(open)), ready().today) }

    private fun FoodViewModel.shownMeals() = assertNotNull(form.value?.before?.savedMealSlots).toDraft()

    private fun MealSlotsDraft.with(vararg percents: Int) =
        MealSlotsDraft(slots.zip(percents.toList()) { slot, percent -> slot.copy(percent = "$percent") })

    @Test
    fun `the form shows what is on its way, and the screen what is stored`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            viewModel.save(viewModel.shownMeals().with(45, 30, 25))
            assertEquals(
                listOf(40, 35, 25),
                viewModel
                    .ready()
                    .record
                    ?.savedMealSlots
                    ?.slots
                    ?.map { it.percent },
            )
            assertFalse(viewModel.ready().sent)
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            assertEquals(listOf("45", "30", "25"), viewModel.shownMeals().slots.map { it.percent })
            noted()
            assertNull(viewModel.by())
            assertTrue(viewModel.ready().sent)
            viewModel.save(viewModel.shownMeals().with(45, 31, 24))
            assertNull(viewModel.form.value)
            assertEquals(listOf(45, 31, 24), record().savedMealSlots?.slots?.map { it.percent })
        }

    @Test
    fun `a note that never finishes keeps nobody out of a form`() =
        runTest {
            val viewModel = open()
            hold()
            for (kind in FoodForm.Kind.entries) {
                viewModel.open("Ada", kind, dry())
                assertNotNull(viewModel.form.value)
                viewModel.closeForm()
            }
            repeat(3) {
                viewModel.open("Ada", FoodForm.Kind.AMOUNT)
                viewModel.save(if (it % 2 == 0) less else more)
                assertNull(viewModel.form.value)
            }
            assertEquals(Amount.Calculated(0), viewModel.ready().record?.amount)
            assertEquals(Amount.Calculated(-10), viewModel.ready().expected?.amount)
            assertFalse(viewModel.ready().sent)
        }

    @Test
    fun `a change that could not be noted is told about in the form that shows it, and replaced only on purpose`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(less)
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            assertEquals(
                Amount.Calculated(-10),
                viewModel.form.value
                    ?.before
                    ?.amount,
            )
            notNoted()
            assertEquals(ChangedBy.NOBODY, viewModel.by())
            assertTrue(viewModel.refused.value)
            viewModel.save(less)
            assertEquals(Amount.Calculated(0), record().amount)
            assertTrue(assertNotNull(viewModel.form.value).isWarned)
            viewModel.save(less)
            assertEquals(Amount.Calculated(-10), record().amount)
        }

    @Test
    fun `a change that failed behind another form is still told about after that form is saved`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            viewModel.save(viewModel.shownMeals().with(45, 30, 25))
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            notNoted()
            viewModel.save(less)
            assertEquals(Amount.Calculated(-10), record().amount)
            assertTrue(viewModel.refused.value)
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a change that was lost with the app is told about in the form that comes back`() =
        runTest {
            val first = open()
            hold()
            first.open("Ada", FoodForm.Kind.AMOUNT)
            first.save(less)
            first.open("Ada", FoodForm.Kind.AMOUNT)
            notNoted()
            saved = saved.writtenAndRead()
            val second = open()
            assertEquals(ChangedBy.NOBODY, second.by())
            second.save(less)
            assertEquals(Amount.Calculated(0), record().amount)
        }

    @Test
    fun `my own change is not called somebody else's, and somebody else's is`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            store(session, Amount.Calculated(3))
            assertEquals(ChangedBy.MYSELF, viewModel.by())
            store(bo, Amount.Calculated(4))
            assertEquals(ChangedBy.SOMEBODY_ELSE, viewModel.by())
        }

    @Test
    fun `somebody else's change is told about when mine is on its way, noted or not`() =
        runTest {
            for (isNoted in listOf(true, false)) {
                dogs.records.value = listOf(fedPuppy("Ada", today))
                val viewModel = open()
                hold()
                viewModel.open("Ada", FoodForm.Kind.AMOUNT)
                viewModel.save(less)
                viewModel.open("Ada", FoodForm.Kind.AMOUNT)
                store(bo, Amount.Calculated(7))
                if (isNoted) noted() else notNoted()
                assertEquals(Amount.Calculated(7), viewModel.ready().expected?.amount)
                assertEquals(ChangedBy.SOMEBODY_ELSE, viewModel.by())
                viewModel.save(more)
                assertEquals(Amount.Calculated(7), record().amount)
                viewModel.save(more)
                assertEquals(Amount.Calculated(5), record().amount)
            }
        }

    @Test
    fun `a food keeps both changes, and can be changed back before the first is noted`() =
        runTest {
            val viewModel = open()
            hold()
            val shown = dry()
            viewModel.open("Ada", FoodForm.Kind.FOOD, shown)
            viewModel.save(shown.toDraft('.').copy(name = "Renamed", energy = "3900"))
            viewModel.open("Ada", FoodForm.Kind.FOOD, shown)
            val draft = assertNotNull(viewModel.form.value?.food).toDraft('.')
            assertEquals("Renamed" to "3900", draft.name to draft.energy)
            viewModel.save(draft.copy(energy = "3800"))
            noted()
            assertEquals("Renamed" to 3_800, dry().name to dry().kcalPerKg)
        }

    @Test
    fun `everything the form shows of a food is stored when the change before it was lost`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            viewModel.save(dry().toDraft('.').copy(name = "Renamed", energy = "3900"))
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            val form = assertNotNull(viewModel.form.value)
            val draft = assertNotNull(form.food).toDraft('.').copy(bagGrams = "150", bagKilos = "3.4")
            notNoted()
            assertEquals(ChangedBy.NOBODY, viewModel.by())
            assertFalse(form.keepsWhatIsStored(record()))
            viewModel.save(draft)
            assertEquals("Dry test", dry().name)
            viewModel.save(draft)
            assertEquals("Renamed" to 3_900, dry().name to dry().kcalPerKg)
            assertEquals(BagReading(150, 3_400, today), dry().bag)
        }

    @Test
    fun `a new food is told about from the tap until it is stored`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(FoodDraft("New", FoodKind.DRY, "3800"))
            runCurrent()
            assertEquals(listOf("New"), viewModel.ready().coming.map { it.name })
            assertEquals(
                2,
                viewModel
                    .ready()
                    .record
                    ?.foods
                    ?.size,
            )
            noted()
            assertEquals(emptyList(), viewModel.ready().coming)
            assertEquals(
                3,
                viewModel
                    .ready()
                    .record
                    ?.foods
                    ?.size,
            )
        }

    @Test
    fun `a form for a new food that comes back after it was saved closes, and the food stays as somebody made it`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            val before = saved.writtenAndRead()
            viewModel.save(FoodDraft("New", FoodKind.DRY, "3800"))
            dogs.edit("Ada") { it.copy(foods = it.foods.dropLast(1) + it.foods.last().copy(kcalPerKg = 4_200)) }
            saved = before
            val again = open()
            assertNull(again.form.value)
            again.save(FoodDraft("New", FoodKind.DRY, "3800"))
            assertEquals(listOf(3_800, 900, 4_200), record().foods.map { it.kcalPerKg })
        }

    @Test
    fun `the first food keeps its share when another is added at once`() =
        runTest {
            dogs.edit("Ada") {
                it.copy(
                    foods = emptyList(),
                    settings =
                        it.settings.filterNot { set ->
                            set.value is FoodMix
                        },
                )
            }
            val viewModel = open()
            hold()
            for (name in listOf("First", "Second")) {
                viewModel.open("Ada", FoodForm.Kind.FOOD)
                viewModel.save(FoodDraft(name, FoodKind.DRY, "3800"))
            }
            noted()
            val names = record().foods.associate { it.id to it.name }
            assertEquals(listOf("First", "Second"), names.values.toList())
            assertEquals(listOf("First" to 100), record().foodMix?.parts?.map { names[it.foodId] to it.percent })
        }

    @Test
    fun `a food that gets a share can't be deleted at once, and the plan goes on`() =
        runTest {
            dogs.edit("Ada") { it.copy(foods = it.foods + Food("third", "Third", FoodKind.DRY, 3_900)) }
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            viewModel.save(FoodMixDraft(mapOf("dry" to "70", "third" to "30")))
            viewModel.setDeleted("Ada", record().foods.last(), deleted = true)
            assertTrue(viewModel.refused.value)
            noted()
            assertFalse(record().foods.last().deleted)
            assertIs<DayPlan.Calculated>(record().plan(today))
        }

    @Test
    fun `a bag that is being changed isn't confirmed with its old figures`() =
        runTest {
            val old = BagReading(100, 3_470, today.minusWeeks(5))
            dogs.edit("Ada") { it.copy(foods = it.foods.map { food -> food.copy(bag = old) }) }
            val viewModel = open()
            hold()
            val shown = dry()
            viewModel.open("Ada", FoodForm.Kind.FOOD, shown)
            viewModel.save(shown.toDraft('.').copy(bagGrams = "120"))
            viewModel.confirmBag("Ada", shown)
            noted()
            assertEquals(BagReading(120, 3_470, today), dry().bag)
            assertFalse(viewModel.refused.value)
        }

    private fun TestScope.arrives(
        at: Instant,
        change: Food.() -> Food,
    ) {
        dogs.edit("Ada") { record ->
            val foods =
                record.foods.map {
                    if (it.id ==
                        "dry"
                    ) {
                        it.change().copy(updatedAt = at, updatedBy = "bo")
                    } else {
                        it
                    }
                }
            record.copy(foods = foods)
        }
        runCurrent()
    }

    @Test
    fun `figures that somebody changed before me and arrive late are theirs, and are kept`() =
        runTest {
            val viewModel = open()
            dogs.server = CompletableDeferred()
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            viewModel.save(dry().toDraft('.').copy(name = "First"))
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            val draft = assertNotNull(viewModel.form.value?.food).toDraft('.').copy(name = "Second")
            arrives(clock.now.minusSeconds(3_600)) { copy(kcalPerKg = 4_200) }
            assertEquals(ChangedBy.SOMEBODY_ELSE, viewModel.by())
            repeat(2) { viewModel.save(draft) }
            assertEquals("Second" to 4_200, dry().name to dry().kcalPerKg)
        }

    @Test
    fun `figures that somebody put back after mine were stored stay put back`() =
        runTest {
            val viewModel = open()
            hold()
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            viewModel.save(dry().toDraft('.').copy(energy = "4200"))
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            val draft = assertNotNull(viewModel.form.value?.food).toDraft('.').copy(name = "Second")
            noted()
            arrives(clock.now.plusSeconds(60)) { copy(kcalPerKg = 3_800) }
            assertEquals(ChangedBy.SOMEBODY_ELSE, viewModel.by())
            repeat(2) { viewModel.save(draft) }
            assertEquals("Second" to 3_800, dry().name to dry().kcalPerKg)
        }

    @Test
    fun `figures that arrive under my change that waits for an answer are theirs, and are kept`() =
        runTest {
            val viewModel = open()
            dogs.server = CompletableDeferred()
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            viewModel.save(dry().toDraft('.').copy(name = "First"))
            viewModel.open("Ada", FoodForm.Kind.FOOD, dry())
            val draft = assertNotNull(viewModel.form.value?.food).toDraft('.').copy(name = "Second")
            dogs.edit("Ada") { record ->
                record.copy(foods = record.foods.map { if (it.id == "dry") it.copy(kcalPerKg = 4_200) else it })
            }
            runCurrent()
            assertEquals(ChangedBy.SOMEBODY_ELSE, viewModel.by())
            repeat(2) { viewModel.save(draft) }
            assertEquals("Second" to 4_200, dry().name to dry().kcalPerKg)
        }
}
