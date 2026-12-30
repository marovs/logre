package logre.app.food

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import logre.app.data.today
import logre.app.fedPuppy
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch
import logre.domain.contact.LastContact
import logre.domain.contact.Remembered
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealSlots
import logre.domain.dog.Weight
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.AmountProblem
import logre.domain.food.BagReading
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.DayPlan
import logre.domain.food.FoodChangeDraft
import logre.domain.food.FoodDraft
import logre.domain.food.FoodKind
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.PlanChange
import logre.domain.food.StopAt
import logre.domain.food.StopChangeDraft
import logre.domain.food.TreatShareDraft
import logre.domain.food.bagChecks
import logre.domain.food.check
import logre.domain.food.confirmation
import logre.domain.food.problem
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

@OptIn(ExperimentalCoroutinesApi::class)
class FoodViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val bo = session.copy(uid = "bo")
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
        FoodViewModel(FakeSessions(session), dogs, contacts().follow(), clock, saved).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TestScope.contacts() = FakeContacts(clock) { testScheduler.currentTime }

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
    fun `an amount, shares and meals can be taken back and brought back on the page itself`() =
        runTest {
            val viewModel = open()
            val before = record()
            val slots = assertNotNull(before.savedMealSlots).toDraft().slots
            val meals = listOf(slots[0].copy(percent = "35"), slots[1].copy(percent = "40")) + slots.drop(2)
            val changes =
                listOf<FoodViewModel.() -> Unit>(
                    { open("Ada", FoodForm.Kind.AMOUNT).also { save(AmountDraft(AmountKind.LESS, "10")) } },
                    {
                        open("Ada", FoodForm.Kind.SHARES)
                        save(FoodMixDraft(mapOf("dry" to "50", "wet" to "50")))
                    },
                    { open("Ada", FoodForm.Kind.MEALS).also { save(MealSlotsDraft(meals)) } },
                    { open("Ada", FoodForm.Kind.TREATS).also { save(TreatShareDraft("10")) } },
                )
            for (change in changes) {
                dogs.records.value = listOf(before)
                clock.now = clock.now.plusSeconds(60)
                viewModel.change()
                runCurrent()
                val changed = record()

                fun offered() = assertIs<FoodState.Ready>(viewModel.state.value).undoable.changes.single()
                val undo = offered()
                clock.now = clock.now.plusSeconds(60)
                repeat(2) { viewModel.undo("Ada", undo) }
                runCurrent()
                assertEquals(grams(before), grams())
                assertEquals(before.savedMealSlots, record().savedMealSlots)
                assertFalse(viewModel.refused.value)
                if (undo is PlanChange.MealsTomorrow) {
                    assertEquals(emptyList(), assertIs<FoodState.Ready>(viewModel.state.value).undoable.changes)
                    continue
                }
                clock.now = clock.now.plusSeconds(60)
                viewModel.undo("Ada", offered())
                runCurrent()
                assertEquals(grams(changed), grams())
                assertFalse(viewModel.refused.value)
            }
        }

    @Test
    fun `a share for treats makes the meals smaller, and only when a large one is meant`() =
        runTest {
            val viewModel = open()
            val before = assertIs<DayPlan.Calculated>(record().plan(today))
            viewModel.open("Ada", FoodForm.Kind.TREATS)
            viewModel.save(TreatShareDraft("50"))
            assertNotNull(viewModel.form.value)
            assertEquals(before, record().plan(today))
            viewModel.save(TreatShareDraft("10"))
            runCurrent()
            val after = assertIs<DayPlan.Calculated>(record().plan(today))
            assertEquals(before.dailyKcal, after.dailyKcal)
            for ((old, new) in before.foods.zip(after.foods)) assertEquals(old.grams * 0.9, new.grams.toDouble(), 1.0)
            val count = record().settings.size
            viewModel.open("Ada", FoodForm.Kind.TREATS)
            viewModel.save(TreatShareDraft("10"))
            runCurrent()
            assertEquals(count, record().settings.size)
        }

    @Test
    fun `an undo that somebody else came before is not made, and that is told`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(AmountDraft(AmountKind.LESS, "10"))
            runCurrent()
            val undo = assertIs<FoodState.Ready>(viewModel.state.value).undoable.changes.single()
            clock.now = clock.now.plusSeconds(60)
            dogs.addSetting(bo, "Ada", Amount.Calculated(-20))
            val theirs = record()
            viewModel.undo("Ada", undo)
            runCurrent()
            assertEquals(theirs, record())
            assertTrue(viewModel.refused.value)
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
    fun `saving what was shown stores nothing`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(record().amount.toDraft())
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            viewModel.save(assertNotNull(record().savedMealSlots).toDraft())
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            viewModel.save(FoodMixDraft(mapOf("dry" to "70", "wet" to "30")))
            assertNull(viewModel.form.value)
            assertEquals(4, record().settings.size)
        }

    @Test
    fun `a newer change by somebody else stays when the person goes back after being told`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            viewModel.save(Amount.Calculated(0).toDraft())
            assertTrue(assertNotNull(viewModel.form.value).isWarned)
            viewModel.closeForm()
            assertEquals(Amount.Calculated(-10), record().amount)
        }

    @Test
    fun `shares and meals that somebody else has changed are told about before they are replaced`() =
        runTest {
            val viewModel = open()
            val half = FoodMix(listOf(FoodPart("dry", 50), FoodPart("wet", 50)))
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            dogs.addSetting(bo, "Ada", half)
            runCurrent()
            val typed = FoodMixDraft(mapOf("dry" to "80", "wet" to "20"))
            viewModel.save(typed)
            assertEquals(half, record().foodMix)
            viewModel.save(typed)
            assertEquals(listOf(80, 20), record().foodMix?.parts?.map { it.percent })
            viewModel.open("Ada", FoodForm.Kind.MEALS)
            val theirs = assertNotNull(MealSlotsDraft.threeMeals().check())
            dogs.addSetting(bo, "Ada", theirs)
            runCurrent()
            val mine = MealSlotsDraft.threeMeals().plusMeal()
            viewModel.save(mine)
            assertEquals(theirs, record().savedMealSlots)
            viewModel.save(mine)
            assertEquals(4, record().savedMealSlots?.slots?.size)
        }

    @Test
    fun `a food that somebody else corrects keeps their correction and gets the new name`() =
        runTest {
            val viewModel = open()
            val food = record().foods.first { it.id == "dry" }
            viewModel.open("Ada", FoodForm.Kind.FOOD, food)
            dogs.saveFood(bo, "Ada", food, food.copy(kcalPerKg = 3_900, updatedAt = clock.now))
            runCurrent()
            val typed = food.toDraft(',').copy(name = "Better name")
            viewModel.save(typed)
            assertNotNull(viewModel.form.value)
            viewModel.save(typed)
            assertNull(viewModel.form.value)
            val stored = record().foods.first { it.id == "dry" }
            assertEquals("Better name" to 3_900, stored.name to stored.kcalPerKg)
        }

    @Test
    fun `a form that comes back days later is judged by today and by the newest weight`() =
        runTest {
            val first = open()
            first.open("Ada", FoodForm.Kind.AMOUNT)
            clock.now = clock.now.plusSeconds(5 * 86_400)
            weigh(3_900)
            val second = open()
            val ready = assertIs<FoodState.Ready>(second.state.value)
            assertEquals(today.plusDays(5), ready.today)
            assertEquals(record(), ready.recordFor(assertNotNull(second.form.value)))
            second.save(AmountDraft(AmountKind.PINNED, "360"))
            assertEquals(Amount.Calculated(0), record().amount)
        }

    @Test
    fun `a bag that still says the same is read today, and the comparison is back`() =
        runTest {
            val read = BagReading(100, 3_470, today.minusWeeks(5))
            dogs.edit("Ada") { it.copy(foods = it.foods.map { food -> food.copy(bag = read) }) }
            val viewModel = open()

            fun check() = record().bagChecks(assertIs<DayPlan.Calculated>(record().plan(today)), today).first()
            assertTrue(check().isOld)
            assertFalse(check().differs)
            viewModel.confirmBag("Ada", check().food)
            assertFalse(check().isOutdated)
            assertTrue(check().differs)
            assertEquals(read.copy(readOn = today), check().bag)
        }

    private fun confirmed() = confirmation(record().plan(today).estimate)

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
            viewModel.save(AmountDraft(AmountKind.PINNED, "1", confirmed()))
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
    fun `a change that the phone could not note is told about`() =
        runTest {
            dogs.server = CompletableDeferred()
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            viewModel.save(AmountDraft(AmountKind.LESS, "10"))
            assertFalse(viewModel.refused.value)
            dogs.server.completeExceptionally(NotNotedException())
            runCurrent()
            assertTrue(viewModel.refused.value)
        }

    private fun weigh(grams: Int) =
        dogs.edit("Ada") { it.copy(weights = it.weights + Weight("new", grams, clock.now, clock.now)) }

    @Test
    fun `an amount is judged against the estimate now, not the one from when the form was opened`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            assertEquals(null, AmountDraft(AmountKind.PINNED, "360").problem(record(), today))
            weigh(3_900)
            runCurrent()
            assertEquals(AmountProblem.UNUSUAL, AmountDraft(AmountKind.PINNED, "360").problem(record(), today))
            viewModel.save(AmountDraft(AmountKind.PINNED, "360"))
            assertEquals(Amount.Calculated(0), record().amount)
            assertNotNull(viewModel.form.value)
            viewModel.save(AmountDraft(AmountKind.PINNED, "360", confirmed()))
            assertEquals(Amount.Pinned(360), record().amount)
        }

    @Test
    fun `an amount that somebody else has changed is not replaced without a word`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.AMOUNT)
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            viewModel.save(AmountDraft(AmountKind.MORE, "5"))
            assertEquals(Amount.Calculated(-10), record().amount)
            assertNotNull(viewModel.form.value)
            viewModel.save(AmountDraft(AmountKind.MORE, "5"))
            assertEquals(Amount.Calculated(5), record().amount)
            assertNull(viewModel.form.value)
        }

    /** This page doesn't read the meals, so its own time would be too new for Today. */
    @Test
    fun `the page tells its own last contact, or that of Today when it opens, and never stores one`() =
        runTest {
            val phone = contacts()
            phone.stored.value = Remembered(mapOf("Ada" to phone.now()))
            val stored = phone.stored.value
            val opened = clock.now
            clock.now = opened.plusSeconds(600)
            advanceTimeBy(600_000)
            val viewModel = FoodViewModel(FakeSessions(session), dogs, phone.follow(), clock, saved)
            backgroundScope.launch { viewModel.state.collect {} }

            fun contact() = assertIs<FoodState.Ready>(viewModel.state.value).contact
            for (read in listOf(dogs.isCurrent, dogs.isListCurrent)) {
                read.value = true
                runCurrent()
                assertEquals(Contact.UpToDate, contact())
                val own = LastContact.At(clock.now)
                read.value = false
                runCurrent()
                assertEquals(Contact.Checking(own), contact())
                clock.now += ContactWatch.PATIENCE
                advanceTimeBy(ContactWatch.PATIENCE.toMillis())
                runCurrent()
                assertEquals(Contact.NotUpToDate(own), contact())
                read.value = true
            }
            assertEquals(stored, phone.stored.value)
            assertEquals(0, phone.saves)
            dogs.isCurrent.value = false
            val other = FoodViewModel(FakeSessions(session), dogs, phone.follow(), clock, saved)
            backgroundScope.launch { other.state.collect {} }
            runCurrent()
            assertEquals(
                Contact.Checking(LastContact.At(opened)),
                assertIs<FoodState.Ready>(other.state.value).contact,
            )
        }

    private fun FoodViewModel.start(
        from: String = "dry",
        to: String = "wet",
        on: LocalDate = today,
        days: Int = 4,
    ) {
        open("Ada", FoodForm.Kind.START_CHANGE)
        save(FoodChangeDraft(from, to, on, "$days"))
    }

    /** From whole grams, so each food can be half a gram off on both days. */
    private fun kcal(on: LocalDate): Map<String, Double> {
        val foods = assertIs<DayPlan.Calculated>(record().plan(on)).foods
        val energy = record().foods.associate { it.id to it.kcalPerKg / 1_000.0 }
        return foods.associate { it.foodId to it.grams * energy.getValue(it.foodId) }
    }

    private fun TestScope.nextDay(viewModel: FoodViewModel) {
        clock.now = clock.now.plusSeconds(86_400)
        advanceTimeBy(60_001)
        assertEquals(day(), assertIs<FoodState.Ready>(viewModel.state.value).today)
    }

    private fun day() = clock.today(session)

    @Test
    fun `a food change is started, slowed down, paused, resumed and stopped with the energy unchanged`() =
        runTest {
            val viewModel = open()
            val before = kcal(today)
            viewModel.start()
            assertNull(viewModel.form.value)
            nextDay(viewModel)
            val second = kcal(day())
            assertTrue(second.getValue("wet") > before.getValue("wet"))
            assertEquals(before.values.sum(), second.values.sum(), absoluteTolerance = ROUNDING)
            viewModel.open("Ada", FoodForm.Kind.CHANGE_DAYS)
            viewModel.save(ChangeDaysDraft("6"))
            assertTrue(kcal(day()).getValue("wet") >= second.getValue("wet"))
            nextDay(viewModel)
            viewModel.pauseChange("Ada", assertNotNull(record().foodMix))
            val paused = kcal(day())
            repeat(3) { nextDay(viewModel) }
            assertEquals(paused, kcal(day()))
            viewModel.open("Ada", FoodForm.Kind.CHANGE_DAYS)
            viewModel.save(ChangeDaysDraft("3"))
            assertEquals(paused, kcal(day()))
            nextDay(viewModel)
            assertTrue(kcal(day()).getValue("wet") > paused.getValue("wet"))
            viewModel.open("Ada", FoodForm.Kind.STOP_CHANGE)
            viewModel.save(StopChangeDraft(StopAt.OLD_FOOD))
            assertFalse(viewModel.refused.value)
            assertEquals(FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))), record().foodMix)
        }

    @Test
    fun `a food change without days or a choice stores nothing and keeps the form open`() =
        runTest {
            val viewModel = open()
            val before = record()
            viewModel.open("Ada", FoodForm.Kind.START_CHANGE)
            viewModel.save(FoodChangeDraft("dry", "wet", today, days = ""))
            assertNotNull(viewModel.form.value)
            assertEquals(before, record())
            viewModel.start()
            val started = record()
            viewModel.open("Ada", FoodForm.Kind.STOP_CHANGE)
            viewModel.save(StopChangeDraft())
            assertNotNull(viewModel.form.value)
            assertEquals(started, record())
        }

    @Test
    fun `two quick taps on Pause are one pause`() =
        runTest {
            val viewModel = open()
            viewModel.start()
            runCurrent()
            val shown = assertNotNull(record().foodMix)
            repeat(2) { viewModel.pauseChange("Ada", shown) }
            runCurrent()
            assertFalse(viewModel.refused.value)
            assertEquals(
                1,
                record().settings.count { (it.value as? FoodMix)?.parts?.first()?.change is FoodChange.Paused },
            )
        }

    @Test
    fun `a pause of a change that somebody else has stopped is not made, and that is told`() =
        runTest {
            val viewModel = open()
            viewModel.start()
            val shown = assertNotNull(record().foodMix)
            clock.now = clock.now.plusSeconds(60)
            dogs.addSetting(bo, "Ada", FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))))
            runCurrent()
            val theirs = record()
            viewModel.pauseChange("Ada", shown)
            assertEquals(theirs, record())
            assertTrue(viewModel.refused.value)
        }

    @Test
    fun `a pause tapped in the moment the day ends is not made for another day than the one shown`() =
        runTest {
            val viewModel = open()
            viewModel.start()
            runCurrent()
            val before = record()
            clock.now = clock.now.plusSeconds(86_400)
            viewModel.pauseChange("Ada", assertNotNull(before.foodMix))
            assertEquals(before, record())
            assertTrue(viewModel.refused.value)
        }

    @Test
    fun `a food change saved in the moment the day ends is not stored for another day than the one shown`() =
        runTest {
            val viewModel = open()
            viewModel.start()
            runCurrent()
            val before = record()
            viewModel.open("Ada", FoodForm.Kind.CHANGE_DAYS)
            clock.now = clock.now.plusSeconds(86_400)
            viewModel.save(ChangeDaysDraft("9"))
            assertEquals(before, record())
            assertNotNull(viewModel.form.value)
            advanceTimeBy(60_001)
            viewModel.save(ChangeDaysDraft("9"))
            assertNull(viewModel.form.value)
            assertEquals(
                FoodChange.Running("wet", day().plusDays(1), 9, 50),
                record()
                    .foodMix
                    ?.parts
                    ?.first()
                    ?.change,
            )
        }

    @Test
    fun `shares typed for both foods of a change are not saved for the old food alone when it is over`() =
        runTest {
            val viewModel = open()
            dogs.addSetting(session, "Ada", FoodMix(listOf(FoodPart("dry", 100))))
            viewModel.start(days = 2)
            runCurrent()
            val before = record()
            viewModel.open("Ada", FoodForm.Kind.SHARES)
            val typed = FoodMixDraft(mapOf("dry" to "100", "wet" to ""))
            nextDay(viewModel)
            val form = assertNotNull(viewModel.form.value)
            assertTrue(form.isOnlyOver(record(), day()))
            assertNull(form.changedBy(record(), day()))
            viewModel.save(typed)
            assertEquals(before, record())
            assertTrue(assertNotNull(viewModel.form.value).isWarned)
            viewModel.save(typed)
            assertNull(viewModel.form.value)
            assertEquals(FoodMix(listOf(FoodPart("dry", 100))), record().foodMix)
        }

    @Test
    fun `a food change that has not begun is cancelled without touching today's food`() =
        runTest {
            val before = grams()
            val viewModel = open()
            viewModel.start(on = today.plusDays(2))
            assertEquals(before, grams())
            viewModel.cancelChange("Ada", assertNotNull(record().foodMix))
            assertEquals(before, grams())
            assertEquals(before, assertIs<DayPlan.Calculated>(record().plan(today.plusDays(3))).foods)
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a food change that begins later can be taken back`() =
        runTest {
            val viewModel = open()
            viewModel.start(on = today.plusDays(2))
            runCurrent()
            val undo = assertIs<FoodState.Ready>(viewModel.state.value).undoable.changes.single()
            clock.now = clock.now.plusSeconds(60)
            repeat(2) { viewModel.undo("Ada", undo) }
            assertFalse(viewModel.refused.value)
            assertNull(assertNotNull(record().foodMix).parts.firstNotNullOfOrNull { it.change })
        }

    @Test
    fun `a start is not saved over a change that somebody else has started, before or after being told`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.START_CHANGE)
            val theirs = FoodMix(listOf(FoodPart("dry", 70, FoodChange.Running("wet", today, 9)), FoodPart("wet", 30)))
            dogs.addSetting(bo, "Ada", theirs)
            runCurrent()
            repeat(2) { viewModel.save(FoodChangeDraft("dry", "wet", today, "4")) }
            assertNotNull(viewModel.form.value)
            assertEquals(theirs, record().foodMix)
        }

    @Test
    fun `neither food of a change on its way can be deleted`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", FoodForm.Kind.FOOD)
            viewModel.save(newDry)
            val new = record().foods.last()
            viewModel.start(to = new.id)
            for (food in record().foods) {
                viewModel.setDeleted("Ada", food, deleted = true)
                assertTrue(viewModel.refused.value)
            }
            assertFalse(record().foods.any { it.deleted })
        }

    private companion object {
        const val ROUNDING = 3.8 + 0.9
    }
}
