package logre.app.today

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.app.FakeClosedNotices
import logre.app.FakeContacts
import logre.app.FakeDogs
import logre.app.FakeEvents
import logre.app.FakeMeals
import logre.app.FakeMembers
import logre.app.FakeSessions
import logre.app.TestClock
import logre.app.data.AccessLostException
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.RefusedException
import logre.app.data.SavedClosedNotices
import logre.app.data.Session
import logre.app.fedPuppy
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.dog.Activity
import logre.domain.dog.AdultDraft
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Weight
import logre.domain.dog.adultDraft
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.weightQuestion
import logre.domain.food.DayPlan
import logre.domain.food.NotCalculatedReason
import logre.domain.food.PlanChange
import logre.domain.food.WeightEvent
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.NeedsAnswer
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import logre.domain.meal.toDraft
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModelTest {
    private val session = Session("ann", "home", ZoneId.of("Europe/Oslo"))
    private val bo = session.copy(uid = "bo")
    private val clock = TestClock(Instant.parse("2026-12-28T17:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val sessions = FakeSessions(session)
    private val dogs = FakeDogs(clock)
    private val meals = FakeMeals()
    private val events = FakeEvents(clock)
    private val members = FakeMembers()
    private val closedNotices = FakeClosedNotices()
    private val saved = SavedStateHandle()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dogs.records.value = listOf(fedPuppy("Ada", today))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        viewModel().also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TestScope.viewModel() =
        TodayViewModel(sessions, dogs, meals, events, members, closedNotices, contacts(), clock, saved)

    private fun TestScope.contacts() = FakeContacts(clock) { testScheduler.currentTime }.follow()

    private fun TodayViewModel.ready() = assertNotNull(state.value.ready)

    private fun TodayViewModel.day() = assertNotNull(ready().shown)

    private fun entryBy(uid: String) = MealEntry(uid, uid, MealEntry.State.GIVEN, clock.now)

    @Test
    fun `trying again works once the connection is back`() =
        runTest {
            sessions.fails = NoConnectionException()
            val viewModel = open()
            assertEquals(PageState.CannotStart, viewModel.state.value)
            sessions.fails = null
            viewModel.tryAgain()
            runCurrent()
            viewModel.ready()
        }

    @Test
    fun `a phone without access is told so`() =
        runTest {
            sessions.fails = AccessLostException()
            assertEquals(PageState.AccessLost, open().state.value)
            sessions.fails = null
            meals.observeFails = AccessLostException()
            assertEquals(PageState.AccessLost, open().state.value)
        }

    @Test
    fun `a meal that failed is left to the list of unsaved logs, however it failed`() =
        runTest {
            val viewModel = open()
            for (error in listOf(NotNotedException(), RefusedException())) {
                meals.writeFails = error
                viewModel.given("Ada", viewModel.day().meals.first())
                runCurrent()
                assertFalse(viewModel.refused.value)
            }
        }

    private fun TestScope.undoThatFailsBehind(
        viewModel: TodayViewModel,
        openForm: () -> Unit,
    ) {
        dogs.note = CompletableDeferred()
        viewModel.undo("Ada", viewModel.day().changes.first())
        openForm()
        dogs.note.completeExceptionally(NotNotedException())
        runCurrent()
        dogs.note = CompletableDeferred(Unit)
        assertTrue(viewModel.refused.value)
    }

    @Test
    fun `a change that failed while a form covered Today is told about after the form is saved`() =
        runTest {
            val viewModel = open()
            dogs.addSetting(session, "Ada", Amount.Calculated(-10))
            runCurrent()
            undoThatFailsBehind(viewModel) { viewModel.openAdultForm("Ada") }
            viewModel.save(AdultDraft("8.2", Activity.LOW))
            runCurrent()
            assertNull(viewModel.adultForm.value)
            assertTrue(viewModel.refused.value)

            val dinner = viewModel.day().meals.last()
            undoThatFailsBehind(viewModel) { viewModel.open("Ada", dinner) }
            viewModel.save(assertNotNull(viewModel.mealForm.value).meal.toDraft())
            runCurrent()
            assertNull(viewModel.mealForm.value)
            assertTrue(viewModel.refused.value)

            viewModel.given("Ada", viewModel.day().meals.first())
            runCurrent()
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a tap logs the planned foods with the plan behind them, and undo takes it back`() =
        runTest {
            val viewModel = open()
            val breakfast = viewModel.day().meals.first()
            val planned = assertNotNull(breakfast.planned)
            assertTrue(planned.foods.isNotEmpty())
            viewModel.given("Ada", breakfast)
            runCurrent()
            val logged = viewModel.day().meals.first()
            val entry = assertIs<MealStatus.Logged>(logged.meal.status).entry
            assertEquals(planned.foods, entry.foods)
            assertEquals(planned, entry.planned)
            assertEquals("ann", entry.doneBy)
            viewModel.undo("Ada", logged, entry)
            runCurrent()
            assertEquals(
                MealStatus.NotLogged,
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status,
            )
            val key = breakfast.meal.key
            assertTrue(
                meals.stored.value
                    .getValue("Ada" to key)
                    .entries
                    .single()
                    .deleted,
            )
        }

    @Test
    fun `a log keeps the amounts that were shown, also when the plan has changed since`() =
        runTest {
            val viewModel = open()
            val shown = viewModel.day().meals.first()
            dogs.edit("Ada") { it.copy(weights = it.weights.map { weight -> weight.copy(grams = 3_900) }) }
            runCurrent()
            assertTrue(
                viewModel
                    .day()
                    .meals
                    .first()
                    .planned != shown.planned,
            )
            viewModel.given("Ada", shown)
            runCurrent()
            val status =
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status
            assertEquals(shown.planned?.foods, assertIs<MealStatus.Logged>(status).entry.foods)
        }

    @Test
    fun `a tap on a meal that somebody else has just logged does not log it twice`() =
        runTest {
            val viewModel = open()
            val shown = viewModel.day().meals.first()
            meals.put("Ada", shown.meal.key, entryBy("bo"))
            runCurrent()
            viewModel.given("Ada", shown)
            runCurrent()
            assertEquals(
                setOf("bo"),
                viewModel.mealForm.value
                    ?.seen
                    ?.map { it.key }
                    ?.toSet(),
            )
            val status =
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status
            assertEquals("bo", assertIs<MealStatus.Logged>(status).entry.by)
        }

    @Test
    fun `an open screen moves to the next day, but a tap logs the meal it was shown`() =
        runTest {
            val viewModel = open()
            val yesterday = viewModel.day().meals.first()
            clock.now = Instant.parse("2026-12-28T23:00:00Z")
            advanceTimeBy(1.minutes)
            assertEquals(today.plusDays(1), viewModel.day().date)
            assertTrue(viewModel.day().meals.all { it.meal.key.date == today.plusDays(1) })
            viewModel.given("Ada", yesterday)
            runCurrent()
            assertEquals(setOf("Ada" to MealKey(today, yesterday.meal.key.slotId)), meals.stored.value.keys)
        }

    @Test
    fun `an open screen follows the time to the next meal`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T05:30:00Z")
            val viewModel = open()
            val (breakfast, lunch, dinner) = viewModel.day().meals.map { it.meal.key }
            assertEquals(breakfast, viewModel.day().next)
            assertEquals(setOf(breakfast, lunch, dinner), viewModel.day().notYet)
            clock.now = Instant.parse("2026-12-28T15:55:00Z")
            advanceTimeBy(1.minutes)
            assertEquals(dinner, viewModel.day().next)
            assertEquals(setOf(dinner), viewModel.day().notYet)
        }

    @Test
    fun `a log changes when the dog was last fed, and the next meal`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T06:05:00Z")
            val viewModel = open()
            assertTrue(
                viewModel
                    .day()
                    .lastFed.possible
                    .isEmpty(),
            )
            val (breakfast, lunch) = viewModel.day().meals
            viewModel.given("Ada", breakfast)
            runCurrent()
            assertEquals(
                "ann",
                viewModel
                    .day()
                    .lastFed.entry
                    ?.by,
            )
            assertEquals(lunch.meal.key, viewModel.day().next)
        }

    @Test
    fun `each dog has its own meals, and the selected one is shown again after a restart`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            val viewModel = open()
            val adas = viewModel.day().meals.first()
            viewModel.given("Ada", adas)
            viewModel.select("Bob")
            runCurrent()
            assertEquals(
                "Bob",
                viewModel
                    .day()
                    .record.dog.name,
            )
            assertTrue(viewModel.day().meals.all { it.meal.status == MealStatus.NotLogged })
            viewModel.given("Ada", viewModel.day().meals.last())
            runCurrent()
            assertTrue(
                meals.stored.value.keys
                    .all { (dog, _) -> dog == "Ada" },
            )
            assertEquals(
                "Bob",
                open()
                    .day()
                    .record.dog.name,
            )
        }

    private fun bothFed(
        dogId: String,
        daysAgo: Long = 0,
    ) {
        val meal = MealKey(today.minusDays(daysAgo), "c")
        for (uid in listOf("ann", "bo")) meals.put(dogId, meal, entryBy(uid))
    }

    @Test
    fun `every dog that needs an answer is known while another one is shown, until it is answered`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            val viewModel = open()

            fun asked(dogId: String) = viewModel.ready().needsAnswer[dogId].orEmpty()
            assertEquals(emptySet(), asked("Bob"))
            bothFed("Bob", daysAgo = 2)
            val low = Weight("low", 3_200, clock.now, clock.now)
            dogs.edit("Bob") { it.copy(weights = it.weights + low) }
            runCurrent()
            assertEquals(setOf(NeedsAnswer.FED_TWICE, NeedsAnswer.WEIGHT), asked("Bob"))
            assertEquals(emptySet(), asked("Ada"))
            assertEquals(
                "Ada",
                viewModel
                    .day()
                    .record.dog.id,
            )
            viewModel.select("Bob")
            runCurrent()
            viewModel.answer("Bob", viewModel.day().unanswered.single(), Resolution.Answer.SAME)
            viewModel.answer("Bob", assertNotNull(viewModel.day().record.weightQuestion), use = false)
            viewModel.select("Ada")
            runCurrent()
            assertEquals(emptySet(), asked("Bob"))
        }

    @Test
    fun `another dog that can't be read never holds Today back, and is not said to be fine or up to date`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            meals.neverAnswersAbout = "Bob"
            bothFed("Bob")
            val viewModel = open()
            assertEquals(
                "Ada",
                viewModel
                    .day()
                    .record.dog.id,
            )
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
            assertNull(viewModel.ready().needsAnswer["Bob"])
        }

    @Test
    fun `a mark stays when Today is opened again and the other dog isn't read yet`() =
        runTest {
            dogs.records.value += fedPuppy("Bob", today)
            bothFed("Bob")
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, closedNotices, contacts(), clock, saved)
            val open = launch { viewModel.state.collect {} }
            runCurrent()
            open.cancel()
            advanceTimeBy(1.minutes)
            meals.neverAnswersAbout = "Bob"
            viewModel.given("Ada", viewModel.day().meals.first())
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertIs<MealStatus.Logged>(
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status,
            )
            assertEquals(setOf(NeedsAnswer.FED_TWICE), viewModel.ready().needsAnswer["Bob"])
        }

    /** A phone whose clock is ahead may have logged it already. */
    @Test
    fun `marks follow the household's day, on an open page and on one that is kept`() {
        dogs.records.value += fedPuppy("Bob", today)
        bothFed("Bob", daysAgo = -1)
        for (isLeft in listOf(false, true)) {
            clock.now = Instant.parse("2026-12-28T21:00:00Z")
            meals.neverAnswers = false
            runTest {
                val viewModel =
                    TodayViewModel(
                        sessions,
                        dogs,
                        meals,
                        events,
                        members,
                        closedNotices,
                        contacts(),
                        clock,
                        SavedStateHandle(),
                    )
                val open = launch { viewModel.state.collect {} }
                runCurrent()
                assertEquals(emptySet(), viewModel.ready().needsAnswer["Bob"])
                if (isLeft) {
                    open.cancel()
                    advanceTimeBy(1.minutes)
                    meals.neverAnswers = true
                }
                clock.now = Instant.parse("2026-12-29T06:10:00Z")
                if (isLeft) backgroundScope.launch { viewModel.state.collect {} } else advanceTimeBy(31_000)
                runCurrent()
                assertEquals(tomorrow, viewModel.day().date)
                assertEquals(setOf(NeedsAnswer.FED_TWICE), viewModel.ready().needsAnswer["Bob"])
                open.cancel()
            }
        }
    }

    @Test
    fun `a household with one dog reads nothing more`() =
        runTest {
            bothFed("Ada")
            val viewModel = open()
            assertEquals(1, meals.observed.size)
            assertEquals(emptyMap(), viewModel.ready().needsAnswer)
            dogs.records.value += fedPuppy("Bob", today)
            runCurrent()
            assertEquals(setOf("Ada", "Bob"), meals.observed.toSet())
            assertEquals(setOf(NeedsAnswer.FED_TWICE), viewModel.ready().needsAnswer["Ada"])
        }

    @Test
    fun `without meals or foods the day says what is missing`() =
        runTest {
            dogs.edit("Ada") { record ->
                record.copy(settings = record.settings.filterNot { it.value is MealSlots }, foods = emptyList())
            }
            val day = open().day()
            val plan = assertIs<DayPlan.NotCalculated>(day.plan)
            assertEquals(setOf(NotCalculatedReason.MEAL_SLOTS_MISSING, NotCalculatedReason.FOOD_MISSING), plan.reasons)
            assertEquals(emptyList(), day.meals)
        }

    @Test
    fun `Today is up to date only when the server has answered every read`() =
        runTest {
            val viewModel = open()
            for (read in listOf(meals.isCurrent, dogs.isCurrent, dogs.isListCurrent, members.isCurrent)) {
                assertTrue(viewModel.ready().current)
                assertEquals(Contact.UpToDate, viewModel.ready().contact)
                read.value = false
                runCurrent()
                assertFalse(viewModel.ready().current)
                assertIs<Contact.Checking>(viewModel.ready().contact)
                advanceTimeBy(ContactWatch.PATIENCE.toMillis() + 1_000)
                runCurrent()
                assertIs<Contact.NotUpToDate>(viewModel.ready().contact)
                read.value = true
                runCurrent()
            }
        }

    @Test
    fun `without dogs it is up to date once the server has said so`() =
        runTest {
            dogs.records.value = emptyList()
            dogs.isListCurrent.value = false
            val viewModel = open()
            assertFalse(viewModel.ready().current)
            dogs.isListCurrent.value = true
            runCurrent()
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
        }

    @Test
    fun `Today that is opened again shows what it had, but not as up to date before the server has answered`() =
        runTest {
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, closedNotices, contacts(), clock, saved)
            val open = launch { viewModel.state.collect {} }
            runCurrent()
            val answered = clock.now
            open.cancel()
            advanceTimeBy(1.minutes)
            clock.now = answered.plusSeconds(60)
            assertTrue(viewModel.ready().current)
            meals.neverAnswers = true
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertNotNull(viewModel.ready().shown)
            assertFalse(viewModel.ready().current)
            val last = assertIs<Contact.Checking>(viewModel.ready().contact).last
            assertEquals(LastContact.At(answered), last)
        }

    @Test
    fun `Today that is opened again is checked at once, also while the household is being opened`() =
        runTest {
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, closedNotices, contacts(), clock, saved)
            val open = launch { viewModel.state.collect {} }
            runCurrent()
            open.cancel()
            advanceTimeBy(1.minutes)
            sessions.opens = CompletableDeferred()
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertNotNull(viewModel.ready().shown)
            assertIs<Contact.Checking>(viewModel.ready().contact)
            advanceTimeBy(ContactWatch.PATIENCE.toMillis() + 1_000)
            assertIs<Contact.NotUpToDate>(viewModel.ready().contact)
            sessions.opens.complete(Unit)
            runCurrent()
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
        }

    @Test
    fun `a phone that slept right after Today was left checks at once`() =
        runTest {
            val phone = FakeContacts(clock) { testScheduler.currentTime }
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, closedNotices, phone.follow(), clock, saved)
            val open = launch { viewModel.state.collect {} }
            runCurrent()
            open.cancel()
            advanceTimeBy(500)
            phone.slept = Duration.ofHours(3)
            sessions.opens = CompletableDeferred()
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertIs<Contact.Checking>(viewModel.ready().contact)
        }

    /** Left with [state] at one time and opened at another, with the phone in different time zones. */
    private fun reopened(
        left: String,
        opened: String,
        meanwhile: TestScope.() -> Unit,
        check: TestScope.(TodayViewModel) -> Unit,
    ) {
        val phones = TimeZone.getDefault()
        try {
            for (zone in listOf("Europe/Oslo", "Pacific/Honolulu", "Pacific/Auckland")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                meals.neverAnswers = false
                meals.stored.value = emptyMap()
                clock.now = Instant.parse(left)
                runTest {
                    val viewModel =
                        TodayViewModel(
                            sessions,
                            dogs,
                            meals,
                            events,
                            members,
                            closedNotices,
                            contacts(),
                            clock,
                            SavedStateHandle(),
                        )
                    val open = launch { viewModel.state.collect {} }
                    runCurrent()
                    assertEquals(today, viewModel.day().date)
                    open.cancel()
                    advanceTimeBy(1.minutes)
                    clock.now = Instant.parse(opened)
                    meanwhile()
                    backgroundScope.launch { viewModel.state.collect {} }
                    runCurrent()
                    check(viewModel)
                }
            }
        } finally {
            TimeZone.setDefault(phones)
        }
    }

    private val tomorrow = today.plusDays(1)

    @Test
    fun `Today opened in the morning shows and logs the new day, also when the server never answers`() =
        reopened("2026-12-28T21:00:00Z", "2026-12-29T06:10:00Z", { meals.neverAnswers = true }) { viewModel ->
            val day = viewModel.day()
            assertEquals(tomorrow, day.date)
            assertEquals(setOf(tomorrow), day.meals.map { it.meal.key.date }.toSet())
            assertEquals(
                day.meals
                    .first()
                    .meal.key,
                day.next,
            )
            assertIs<Contact.Checking>(viewModel.ready().contact)
            viewModel.given("Ada", day.meals.first())
            runCurrent()
            assertEquals(
                listOf(MealKey(tomorrow, "slot0")),
                meals.stored.value.keys
                    .map { it.second },
            )
        }

    @Test
    fun `Today opened in the morning shows the new day while the household is being opened`() =
        reopened("2026-12-28T21:00:00Z", "2026-12-29T06:10:00Z", { sessions.opens = CompletableDeferred() }) {
            assertEquals(tomorrow, it.day().date)
            sessions.opens.complete(Unit)
            runCurrent()
            assertEquals(tomorrow, it.day().date)
            assertEquals(Contact.UpToDate, it.ready().contact)
        }

    @Test
    fun `Today left at night and opened in the morning no longer offers yesterday's meals`() =
        reopened("2026-12-28T00:30:00Z", "2026-12-28T06:10:00Z", { meals.neverAnswers = true }) { viewModel ->
            assertEquals(today, viewModel.day().date)
            assertFalse(viewModel.day().isNight)
        }

    @Test
    fun `a tap on a page from a day that is over logs and opens nothing, but moves the page`() {
        val taps =
            listOf<Pair<String, TodayViewModel.(ShownMeal) -> Unit>>(
                "2026-12-29T06:10:00Z" to { given("Ada", it) },
                "2026-12-29T06:10:00Z" to { open("Ada", it, null) },
                "2026-12-28T23:00:10Z" to { given("Ada", it) },
            )
        for ((time, tap) in taps) {
            clock.now = Instant.parse("2026-12-28T17:00:00Z")
            meals.neverAnswers = false
            runTest {
                val viewModel = open()
                val old = viewModel.day().meals.first()
                clock.now = Instant.parse(time)
                meals.neverAnswers = true
                viewModel.tap(old)
                runCurrent()
                assertEquals(emptyMap(), meals.stored.value)
                assertNull(viewModel.mealForm.value)
                assertEquals(tomorrow, viewModel.day().date)
            }
        }
    }

    @Test
    fun `a meal from a day that is over can't be given from the new page either`() =
        runTest {
            val viewModel = open()
            val old = viewModel.day().meals.first()
            clock.now = Instant.parse("2026-12-29T06:10:00Z")
            advanceTimeBy(31_000)
            assertEquals(tomorrow, viewModel.day().date)
            viewModel.given("Ada", old)
            runCurrent()
            assertEquals(emptyMap(), meals.stored.value)
        }

    @Test
    fun `a change on its way is still known after the page has moved to the new day`() =
        runTest {
            val low = Weight("low", 3_200, clock.now, clock.now)
            dogs.edit("Ada") { it.copy(weights = it.weights + low) }
            val viewModel = open()
            dogs.note = CompletableDeferred()
            viewModel.answer("Ada", assertNotNull(viewModel.day().record.weightQuestion), use = true)
            runCurrent()
            val before = viewModel.day()
            assertTrue(before.expected != before.record)
            clock.now = Instant.parse("2026-12-29T06:10:00Z")
            advanceTimeBy(31_000)
            assertEquals(tomorrow, viewModel.day().date)
            assertEquals(before.expected, viewModel.day().expected)
            assertEquals(before.under, viewModel.day().under)
        }

    @Test
    fun `an open page moves to the new day at midnight without reading the meals again`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T22:59:50Z")
            val viewModel = open()
            assertEquals(today, viewModel.day().date)
            meals.neverAnswers = true
            clock.now = Instant.parse("2026-12-28T23:00:20Z")
            advanceTimeBy(31_000)
            assertEquals(tomorrow, viewModel.day().date)
            assertTrue(viewModel.day().isNight)
            val dinner = viewModel.day().yesterday.last()
            assertEquals(MealKey(today, "slot2"), dinner.meal.key)
            viewModel.given("Ada", dinner)
            runCurrent()
            assertEquals(
                listOf(dinner.meal.key),
                meals.stored.value.keys
                    .map { it.second },
            )
        }

    @Test
    fun `a form that was open over midnight still saves the meal it was opened for`() =
        runTest {
            val viewModel = open()
            val dinner = viewModel.day().meals.last()
            viewModel.open("Ada", dinner, null)
            meals.neverAnswers = true
            clock.now = Instant.parse("2026-12-29T06:10:00Z")
            advanceTimeBy(31_000)
            assertEquals(tomorrow, viewModel.day().date)
            val draft = assertNotNull(viewModel.mealForm.value).meal.toDraft()
            viewModel.save(draft)
            runCurrent()
            assertNull(viewModel.mealForm.value)
            assertEquals(
                listOf(dinner.meal.key),
                meals.stored.value.keys
                    .map { it.second },
            )
        }

    @Test
    fun `turning the phone does not start Today again`() =
        runTest {
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, closedNotices, contacts(), clock, saved)
            val open = launch { viewModel.state.collect {} }
            runCurrent()
            open.cancel()
            advanceTimeBy(2_000)
            sessions.opens = CompletableDeferred()
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertEquals(Contact.UpToDate, viewModel.ready().contact)
        }

    @Test
    fun `a dog that is still being read is not up to date`() =
        runTest {
            dogs.records.value = emptyList()
            val viewModel = open()
            assertTrue(viewModel.ready().current)
            meals.neverAnswers = true
            dogs.records.value = listOf(fedPuppy("Ada", today))
            runCurrent()
            assertNull(viewModel.ready().shown)
            assertFalse(viewModel.ready().current)
        }

    @Test
    fun `a log does not wait for the server`() =
        runTest {
            meals.server = CompletableDeferred()
            val viewModel = open()
            viewModel.given("Ada", viewModel.day().meals.first())
            runCurrent()
            assertIs<MealStatus.Logged>(
                viewModel
                    .day()
                    .meals
                    .first()
                    .meal.status,
            )
        }

    private fun TodayViewModel.breakfast() = day().meals.first()

    private fun TodayViewModel.draft() = assertNotNull(mealForm.value).meal.toDraft()

    private fun entries() =
        meals.stored.value.values
            .flatMap { it.entries }

    @Test
    fun `a meal is logged at another time, by someone else and with other amounts`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", viewModel.breakfast())
            val draft = viewModel.draft().copy(time = LocalTime.of(7, 10), doneBy = "bo", grams = mapOf("dry" to "30"))
            viewModel.save(draft)
            runCurrent()
            val entry = entries().single()
            assertEquals("ann" to "bo", entry.by to entry.doneBy)
            assertEquals(Instant.parse("2026-12-28T06:10:00Z"), entry.at)
            assertEquals(listOf(30), entry.foods.map { it.grams })
            assertNull(viewModel.mealForm.value)
        }

    @Test
    fun `somebody who logs while the form is open is told about before anything is stored`() =
        runTest {
            val viewModel = open()
            viewModel.open("Ada", viewModel.breakfast())
            val draft = viewModel.draft()
            meals.put("Ada", viewModel.breakfast().meal.key, entryBy("bo"))
            runCurrent()
            viewModel.save(draft)
            runCurrent()
            assertNotNull(viewModel.mealForm.value)
            assertEquals(listOf("bo"), entries().map { it.by })
            viewModel.save(draft)
            runCurrent()
            assertNull(viewModel.mealForm.value)
            assertEquals(setOf("bo", "ann"), entries().map { it.by }.toSet())
            assertIs<MealStatus.LoggedBySeveral>(viewModel.breakfast().meal.status)
        }

    @Test
    fun `a log that somebody else corrected or undid while it was being corrected is not replaced without a word`() =
        runTest {
            val viewModel = open()
            val key = viewModel.breakfast().meal.key
            for (undone in listOf(false, true)) {
                val shown = entryBy("bo")
                meals.put("Ada", key, shown)
                runCurrent()
                viewModel.open("Ada", viewModel.breakfast(), shown)
                val draft = viewModel.draft().copy(doneBy = "ann")
                val theirs = shown.copy(at = shown.at.minusSeconds(600), deleted = undone, eatenPercent = 50)
                meals.put("Ada", key, theirs)
                runCurrent()
                viewModel.save(draft)
                runCurrent()
                assertTrue(assertNotNull(viewModel.mealForm.value).isWarned)
                assertEquals(theirs, entries().single())
                viewModel.save(draft)
                runCurrent()
                assertNull(viewModel.mealForm.value)
                assertEquals(theirs.copy(doneBy = "ann", deleted = false), entries().single())
            }
        }

    @Test
    fun `how much was eaten can be noted while the log is being corrected`() =
        runTest {
            val viewModel = open()
            val shown = entryBy("bo")
            meals.put("Ada", viewModel.breakfast().meal.key, shown)
            runCurrent()
            viewModel.open("Ada", viewModel.breakfast(), shown)
            viewModel.eaten("Ada", viewModel.breakfast(), shown, 50)
            runCurrent()
            viewModel.save(viewModel.draft().copy(doneBy = "ann"))
            runCurrent()
            assertEquals(shown.copy(doneBy = "ann", eatenPercent = 50), entries().single())
        }

    @Test
    fun `an open form comes back after a restart, and still tells about a log that arrived meanwhile`() =
        runTest {
            val first = open()
            first.open("Ada", first.breakfast())
            val form = first.mealForm.value
            meals.put("Ada", first.breakfast().meal.key, entryBy("bo"))
            val second = open()
            assertEquals(form, second.mealForm.value)
            second.save(second.draft())
            runCurrent()
            assertEquals(listOf("bo"), entries().map { it.by })
        }

    @Test
    fun `nothing is saved before the day has been read again`() =
        runTest {
            val first = open()
            first.open("Ada", first.breakfast())
            sessions.fails = NoConnectionException()
            val second = open()
            second.save(second.draft())
            runCurrent()
            assertNotNull(second.mealForm.value)
            assertEquals(emptyList(), entries())
        }

    @Test
    fun `an answer to whether it was the same meal counts until somebody else logs`() =
        runTest {
            val viewModel = open()
            val key = viewModel.breakfast().meal.key
            for (uid in listOf("ann", "bo")) meals.put("Ada", key, entryBy(uid))
            runCurrent()
            viewModel.answer("Ada", viewModel.breakfast(), Resolution.Answer.SAME)
            runCurrent()
            assertIs<MealStatus.Logged>(viewModel.breakfast().meal.status)
            viewModel.answer("Ada", viewModel.breakfast(), null)
            runCurrent()
            assertIs<MealStatus.LoggedBySeveral>(viewModel.breakfast().meal.status)
            viewModel.answer("Ada", viewModel.breakfast(), Resolution.Answer.TWICE)
            runCurrent()
            assertIs<MealStatus.GivenTwice>(viewModel.breakfast().meal.status)
            meals.put("Ada", key, entryBy("cy"))
            runCurrent()
            assertIs<MealStatus.LoggedBySeveral>(viewModel.breakfast().meal.status)
        }

    @Test
    fun `an undone log can be brought back, and how much was eaten is noted on it`() =
        runTest {
            val viewModel = open()
            viewModel.given("Ada", viewModel.breakfast())
            runCurrent()
            val entry = entries().single()
            viewModel.undo("Ada", viewModel.breakfast(), entry)
            runCurrent()
            viewModel.restore("Ada", viewModel.breakfast(), entries().single())
            runCurrent()
            viewModel.eaten("Ada", viewModel.breakfast(), entries().single(), 50)
            runCurrent()
            assertEquals(entry.copy(eatenPercent = 50), entries().single())
        }

    @Test
    fun `at night a tap asks which day is meant when yesterday's meal is missing too`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T23:30:00Z")
            val viewModel = open()
            val dinner = viewModel.day().meals.last()
            viewModel.given("Ada", dinner)
            runCurrent()
            assertEquals(emptyList(), entries())
            val question = assertNotNull(open().question.value)
            assertEquals(today, question.yesterday.meal.key.date)
            viewModel.chooseDay(question.yesterday)
            runCurrent()
            assertEquals(setOf("Ada" to MealKey(today, dinner.meal.key.slotId)), meals.stored.value.keys)
            assertNull(viewModel.question.value)
            viewModel.given("Ada", dinner)
            runCurrent()
            assertEquals(2, meals.stored.value.size)
        }

    @Test
    fun `an answer about which day is stored with the time of the tap`() =
        runTest {
            val tapped = Instant.parse("2026-12-28T23:30:00Z")
            clock.now = tapped
            val viewModel = open()
            val dinner = viewModel.day().meals.last()
            viewModel.given("Ada", dinner)
            clock.now = Instant.parse("2026-12-29T07:00:00Z")
            viewModel.chooseDay(assertNotNull(viewModel.question.value).yesterday)
            runCurrent()
            assertEquals(
                MealKey(today, dinner.meal.key.slotId),
                meals.stored.value.keys
                    .single()
                    .second,
            )
            assertEquals(tapped, entries().single().at)
            assertEquals(clock.now, entries().single().loggedAt)
        }

    @Test
    fun `the question about which day is dropped after the next midnight`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T23:30:00Z")
            val viewModel = open()
            viewModel.given("Ada", viewModel.day().meals.last())
            val question = assertNotNull(viewModel.question.value)
            clock.now = Instant.parse("2026-12-29T23:30:00Z")
            viewModel.chooseDay(question.today)
            runCurrent()
            assertEquals(emptyList(), entries())
            assertNull(viewModel.question.value)
        }

    @Test
    fun `a double log that arrives the next morning is asked about`() =
        runTest {
            val viewModel = open()
            val dinner =
                viewModel
                    .day()
                    .record
                    .mealsOn(today.minusDays(1), emptyList())
                    .last()
            val entry = dinner.givenAsPlanned("ann", clock.now.minusSeconds(86_400))
            meals.put("Ada", dinner.meal.key, entry)
            meals.put("Ada", dinner.meal.key, entry.copy(by = "bo", key = "bo", doneBy = "bo"))
            runCurrent()
            val asked = viewModel.day().unanswered.single()
            assertEquals(dinner.meal.key, asked.meal.key)
            viewModel.answer("Ada", asked, Resolution.Answer.SAME)
            runCurrent()
            assertEquals(emptyList(), viewModel.day().unanswered)
            clock.now = clock.now.plusSeconds(86_400)
            advanceTimeBy(1.minutes)
            assertEquals(listOf(dinner.meal.key), viewModel.day().answered.map { it.meal.key })
        }

    @Test
    fun `yesterday's meals can be given until four`() =
        runTest {
            clock.now = Instant.parse("2026-12-29T02:59:50Z")
            val viewModel = open()
            assertTrue(viewModel.day().isNight)
            clock.now = Instant.parse("2026-12-29T03:00:00Z")
            advanceTimeBy(1.minutes)
            assertFalse(viewModel.day().isNight)
            assertEquals(3, viewModel.day().yesterday.size)
        }

    @Test
    fun `a changed amount is told about on every phone, undone, and closed on this one`() =
        runTest {
            val viewModel = open()
            val before = viewModel.breakfast().planned
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            val change = assertIs<PlanChange.BySetting>(viewModel.day().changes.single())
            clock.now += Duration.ofMinutes(1)
            viewModel.undo("Ada", change)
            runCurrent()
            assertEquals(before, viewModel.breakfast().planned)
            val undone =
                viewModel
                    .day()
                    .changes
                    .single()
            assertNotNull(assertIs<PlanChange.BySetting>(undone).setting.deletedAt)
            viewModel.close(undone)
            runCurrent()
            assertEquals(emptyList(), viewModel.day().changes)
        }

    @Test
    fun `a notice closes on a full phone too`() =
        runTest {
            val full =
                object : DataStore<Preferences> {
                    override val data = MutableStateFlow(emptyPreferences())

                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                        throw IOException("No space left")
                }
            val notices = SavedClosedNotices(full)
            val viewModel =
                TodayViewModel(sessions, dogs, meals, events, members, notices, contacts(), clock, saved)
            backgroundScope.launch { viewModel.state.collect {} }
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            viewModel.close(viewModel.day().changes.single())
            runCurrent()
            assertEquals(emptyList(), viewModel.day().changes)
        }

    /** What was in force yesterday can be taken back tomorrow for other grams than those that the notice says. */
    @Test
    fun `an undo tapped right after midnight is not made from yesterday's page, which moves instead`() =
        runTest {
            clock.now = Instant.parse("2026-12-28T22:59:50Z")
            val viewModel = open()
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            val change = viewModel.day().changes.single()
            val before = dogs.records.value
            clock.now = Instant.parse("2026-12-28T23:00:05Z")
            assertEquals(today, viewModel.day().date)
            viewModel.undo("Ada", change)
            runCurrent()
            assertEquals(before, dogs.records.value)
            assertFalse(viewModel.refused.value)
            assertEquals(tomorrow, viewModel.day().date)
            viewModel.undo("Ada", change)
            runCurrent()
            assertNotNull(
                dogs.records.value
                    .single()
                    .settings
                    .last()
                    .deletedAt,
            )
        }

    @Test
    fun `an amount that was saved again keeps the first notice, and can't be undone from it`() =
        runTest {
            val viewModel = open()
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            val first = assertIs<PlanChange.BySetting>(viewModel.day().changes.single())
            clock.now += Duration.ofMinutes(1)
            dogs.addSetting(bo, "Ada", Amount.Calculated(-10))
            runCurrent()
            assertEquals(
                first.id,
                viewModel
                    .day()
                    .changes
                    .single()
                    .id,
            )
            val planned = viewModel.breakfast().planned
            viewModel.undo("Ada", first)
            runCurrent()
            assertEquals(planned, viewModel.breakfast().planned)
            assertTrue(
                dogs.records.value
                    .single()
                    .settings
                    .none { it.deletedAt != null },
            )
        }

    @Test
    fun `a weight that changed the grams is undone from the notice`() =
        runTest {
            val viewModel = open()
            val before = viewModel.breakfast().planned
            dogs.changeWeight { Weight("new", 3_900, clock.now, clock.now) }
            runCurrent()
            assertTrue(viewModel.breakfast().planned != before)
            viewModel.undo("Ada", viewModel.day().changes.single())
            runCurrent()
            assertEquals(before, viewModel.breakfast().planned)
        }

    private suspend fun FakeDogs.changeWeight(change: (DogRecord) -> Weight) {
        val record = records.value.single()
        change(session.copy(uid = "bo"), "Ada", assertNotNull(record.changeWeight(change(record))))
    }

    @Test
    fun `a weight that the other person refused is told about, and undone from the notice`() =
        runTest {
            dogs.changeWeight { Weight("new", 3_900, clock.now, clock.now) }
            clock.now += Duration.ofDays(3)
            val viewModel = open()
            val before = viewModel.breakfast().planned
            assertEquals(emptyList(), viewModel.day().changes)
            dogs.changeWeight { record -> record.weights.first { it.id == "new" }.decided(false) }
            runCurrent()
            val change = assertIs<PlanChange.ByWeight>(viewModel.day().changes.single())
            assertEquals("bo", change.by)
            assertEquals(WeightEvent.REFUSED, change.event)
            assertTrue(viewModel.breakfast().planned != before)
            viewModel.undo("Ada", change)
            runCurrent()
            assertEquals(before, viewModel.breakfast().planned)
        }

    @Test
    fun `a no to a weight that waited is told about, also when the other person said it, and undo asks again`() =
        runTest {
            dogs.changeWeight { Weight("low", 3_200, clock.now, clock.now) }
            val viewModel = open()
            val before = viewModel.breakfast().planned
            val question = assertNotNull(viewModel.day().record.weightQuestion)
            for (saysNo in listOf<suspend () -> Unit>(
                { viewModel.answer("Ada", question, use = false) },
                { dogs.changeWeight { record -> record.weights.last().decided(false) } },
            )) {
                saysNo()
                runCurrent()
                assertNull(viewModel.day().record.weightQuestion)
                val told = assertIs<PlanChange.WeightNotUsed>(viewModel.day().changes.single())
                assertEquals(question, told.question)
                assertEquals(before, viewModel.breakfast().planned)
                viewModel.undo("Ada", told)
                runCurrent()
                assertEquals(question, viewModel.day().record.weightQuestion)
                assertEquals(emptyList(), viewModel.day().changes)
                assertEquals(before, viewModel.breakfast().planned)
                clock.now += Duration.ofMinutes(1)
            }
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `a notice about a no that was closed stays closed, and the next no is told about`() =
        runTest {
            dogs.changeWeight { Weight("low", 3_200, clock.now, clock.now) }
            val viewModel = open()
            val question = assertNotNull(viewModel.day().record.weightQuestion)
            viewModel.answer("Ada", question, use = false)
            runCurrent()
            val told = viewModel.day().changes.single()
            viewModel.close(told)
            runCurrent()
            assertEquals(emptyList(), viewModel.day().changes)
            clock.now += Duration.ofMinutes(1)
            viewModel.undo("Ada", told)
            runCurrent()
            viewModel.answer("Ada", question, use = false)
            runCurrent()
            assertIs<PlanChange.WeightNotUsed>(viewModel.day().changes.single())
        }

    private fun leaveATenthForThreeDays(viewModel: TodayViewModel) {
        val record = viewModel.day().record
        for (day in 1L..3L) {
            for (shown in record.mealsOn(today.minusDays(day), emptyList())) {
                val entry = shown.givenAsPlanned("bo", clock.now.minusSeconds(day * 86_400))
                meals.put("Ada", shown.meal.key, entry.copy(eatenPercent = 90))
            }
        }
    }

    @Test
    fun `less food is proposed after days with leftovers, and only a yes changes the amount`() =
        runTest {
            val viewModel = open()
            leaveATenthForThreeDays(viewModel)
            runCurrent()
            val planned = viewModel.breakfast().planned
            val appetite = assertNotNull(viewModel.day().appetite)
            assertEquals(Amount.Calculated(-10), appetite.proposed)
            assertEquals(Amount.Calculated(0), viewModel.day().record.amount)
            viewModel.answer("Ada", appetite, accept = true)
            runCurrent()
            assertEquals(Amount.Calculated(-10), viewModel.day().record.amount)
            assertNull(viewModel.day().appetite)
            viewModel.undo("Ada", viewModel.day().changes.single())
            runCurrent()
            assertEquals(planned, viewModel.breakfast().planned)
            assertNull(viewModel.day().appetite)
        }

    @Test
    fun `keeping the amount changes no food and does not ask about the same days again`() =
        runTest {
            val viewModel = open()
            leaveATenthForThreeDays(viewModel)
            runCurrent()
            val planned = viewModel.breakfast().planned
            viewModel.answer("Ada", assertNotNull(viewModel.day().appetite), accept = false)
            runCurrent()
            assertEquals(planned, viewModel.breakfast().planned)
            assertNull(viewModel.day().appetite)
            assertEquals(emptyList(), viewModel.day().changes)
        }

    @Test
    fun `a yes to a proposal is not saved when somebody else has changed the amount since`() =
        runTest {
            val viewModel = open()
            leaveATenthForThreeDays(viewModel)
            runCurrent()
            val appetite = assertNotNull(viewModel.day().appetite)
            dogs.addSetting(bo, "Ada", Amount.Calculated(5))
            runCurrent()
            viewModel.answer("Ada", appetite, accept = true)
            runCurrent()
            assertEquals(Amount.Calculated(5), viewModel.day().record.amount)
            assertTrue(viewModel.refused.value)
        }

    @Test
    fun `the food follows the adult dog only when somebody has confirmed it`() =
        runTest {
            dogs.edit("Ada") { it.copy(dog = it.dog.copy(birthDate = today.minusYears(1))) }
            val first = open()
            assertEquals(LifeStage.Puppy, first.day().record.lifeStage)
            first.openAdultForm("Ada")
            val viewModel = open()
            val form = assertNotNull(viewModel.adultForm.value)
            viewModel.save(form.before.adultDraft('.'))
            runCurrent()
            assertEquals(LifeStage.Puppy, viewModel.day().record.lifeStage)
            viewModel.save(form.before.adultDraft('.').copy(activity = Activity.LOW))
            runCurrent()
            assertEquals(LifeStage.Adult(8_000, Activity.LOW), viewModel.day().record.lifeStage)
            assertNull(viewModel.adultForm.value)
        }

    @Test
    fun `a target that somebody else confirmed first is not replaced without a word`() =
        runTest {
            dogs.edit("Ada") { it.copy(dog = it.dog.copy(birthDate = today.minusYears(1))) }
            val viewModel = open()
            viewModel.openAdultForm("Ada")
            val theirs = LifeStage.Adult(7_500, Activity.MODERATE)
            dogs.addSetting(bo, "Ada", theirs)
            runCurrent()
            viewModel.save(AdultDraft("8", Activity.LOW))
            runCurrent()
            assertEquals(theirs, viewModel.day().record.lifeStage)
            assertTrue(assertNotNull(viewModel.adultForm.value).isWarned)
            viewModel.save(AdultDraft("8", Activity.LOW))
            runCurrent()
            assertEquals(LifeStage.Adult(8_000, Activity.LOW), viewModel.day().record.lifeStage)
        }
}
