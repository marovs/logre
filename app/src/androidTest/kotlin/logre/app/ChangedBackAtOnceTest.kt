package logre.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logre.app.data.AppClock
import logre.app.data.ClosedNotices
import logre.app.data.FirestoreMemberRepository
import logre.app.data.FirestoreSessions
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.today
import logre.app.dog.BodyViewModel
import logre.app.dog.DogPage
import logre.app.dog.DogViewModel
import logre.app.food.FoodForm
import logre.app.food.FoodViewModel
import logre.app.today.TodayViewModel
import logre.domain.dog.Amount
import logre.domain.dog.BodyCheck
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.day
import logre.domain.dog.kilosText
import logre.domain.dog.toDraft
import logre.domain.event.Event
import logre.domain.event.toDraft
import logre.domain.event.toSpanDraft
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.Food
import logre.domain.food.FoodChangeDraft
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.OngoingChange
import logre.domain.food.PlanChange
import logre.domain.food.TreatShareDraft
import logre.domain.food.changeOn
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft
import logre.domain.food.toFoodMixDraft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A change that is taken back in the first moment when a page says that something is on its way. */
@RunWith(AndroidJUnit4::class)
class ChangedBackAtOnceTest {
    @get:Rule
    val phones = Phones()

    private val clock = SetClock(AppClock().instant().minusSeconds(3_600))
    private val disk = SlowDisk()
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var dog: DogViewModel
    private lateinit var food: FoodViewModel
    private lateinit var body: BodyViewModel
    private lateinit var today: TodayViewModel

    private data class Shown(
        val record: DogRecord,
        val events: List<Event>,
        val checks: List<BodyCheck>,
    )

    private val dogPage get() = dog.state.mapNotNull { it.ready }
    private val foodPage get() = food.state.mapNotNull { it.ready }
    private val bodyPage get() = body.state.mapNotNull { it.ready }
    private val todayPage get() = today.state.mapNotNull { it.ready }

    @Before
    fun setUp() {
        waitingFor("a dog with something of everything") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            val puppy = Samples.puppy(clock.today(session), session.timeZone)
            phone.store(session, puppy.copy(foods = puppy.foods + Samples.wet.copy(id = "third", name = "Third test")))
            phone.events(clock).add(session, "Test", Samples.trip("trip", clock.now.minusSeconds(60)))
            phone.events(clock).add(session, "Test", Samples.nap("nap", clock.now.minusSeconds(60)))
            phone.bodyChecks(clock).add(session, "Test", BodyCheck("check", 5, clock.now, createdAt = clock.now))
        }
        onMain {
            dog = DogViewModel(sessions, phone.dogs(clock), phone.follower(clock), clock, SavedStateHandle())
            food = FoodViewModel(sessions, phone.dogs(clock), phone.follower(clock), clock, SavedStateHandle())
            body =
                BodyViewModel(
                    sessions,
                    phone.dogs(clock),
                    phone.bodyChecks(clock),
                    phone.follower(clock),
                    clock,
                    SavedStateHandle(),
                )
            today =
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
            listOf<ViewModel>(dog, food, body, today).forEach { phones.closeAfterTest(it) }
            for (state in listOf(dog.state, food.state, body.state, today.state)) scope.launch { state.collect {} }
        }
        settled()
    }

    @After
    fun tearDown() = scope.cancel()

    private val sessions =
        object : Sessions {
            override suspend fun open() = session
        }

    private val noNotices =
        object : ClosedNotices {
            override fun observe(): Flow<Set<String>> = MutableStateFlow(emptySet())

            override suspend fun close(id: String) = Unit
        }

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    /** What the pages show once they have everything. */
    private fun settled(): Shown {
        phone.writes.waitUntilConfirmed(session)
        return waitingFor("the pages") {
            val today =
                todayPage.first { page ->
                    val shown = page.shown
                    page.sent && page.current && shown != null && shown.events.isRead && shown.record == shown.expected
                }
            val record = checkNotNull(today.shown).record
            dogPage.first { it.sent && it.shown == record && it.expected == record }
            foodPage.first { it.sent && it.record == record && it.expected == record }
            val body = bodyPage.first { it.sent && it.checks != null && it.record == record }
            Shown(record, checkNotNull(today.shown).events.stored, body.expected.orEmpty())
        }
    }

    private enum class Moment { WHEN_STORED, WHEN_ON_ITS_WAY, AT_ONCE }

    /** [what] is as it was once [second] has taken [first] back, whenever that happens. */
    private fun assertTakenBack(
        isOnItsWay: suspend () -> Unit,
        what: (Shown) -> Any?,
        first: (Shown) -> Unit,
        second: (Shown) -> Unit,
        prepare: (Moment) -> Unit = {},
    ) {
        val lost =
            Moment.entries.filter { moment ->
                tap { prepare(moment) }
                val before = settled()
                if (moment == Moment.WHEN_STORED) {
                    tap { first(before) }
                    assertNotEquals(what(before), what(settled()))
                    tap { second(before) }
                } else {
                    disk.hold()
                    tapTwice(moment, isOnItsWay, { first(before) }, { second(before) })
                    disk.release()
                }
                what(before) != what(settled())
            }
        assertEquals(emptyList<Moment>(), lost)
    }

    private fun tap(block: () -> Unit) =
        onMain {
            clock.now = clock.now.plusSeconds(1)
            block()
        }

    private fun tapTwice(
        moment: Moment,
        isOnItsWay: suspend () -> Unit,
        first: () -> Unit,
        second: () -> Unit,
    ) {
        val later =
            scope.async(start = CoroutineStart.LAZY) {
                isOnItsWay()
                clock.now = clock.now.plusSeconds(1)
                second()
            }
        if (moment == Moment.WHEN_ON_ITS_WAY) onMain { later.start() }
        onMain {
            clock.now = clock.now.plusSeconds(1)
            first()
            if (moment == Moment.AT_ONCE) {
                clock.now = clock.now.plusSeconds(1)
                second()
            }
        }
        if (moment == Moment.WHEN_ON_ITS_WAY) waitingFor("the second tap") { later.await() } else later.cancel()
    }

    private suspend fun dogIsOnItsWay() {
        dogPage.first { !it.sent }
    }

    private suspend fun foodIsOnItsWay() {
        foodPage.first { !it.sent }
    }

    private fun save(
        kind: FoodForm.Kind,
        food: Food? = null,
        save: FoodViewModel.() -> Unit,
    ) {
        this.food.open("Test", kind, food)
        this.food.save()
        assertEquals(null, this.food.form.value)
    }

    @Test
    fun anAmount() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.amount },
            { save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "10")) } },
            { save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.AS_CALCULATED)) } },
        )

    @Test
    fun treats() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.treatShare },
            { save(FoodForm.Kind.TREATS) { save(TreatShareDraft("8")) } },
            { save(FoodForm.Kind.TREATS) { save(TreatShareDraft("${it.record.treatShare.percent}")) } },
        )

    @Test
    fun shares() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.foodMix?.parts },
            { save(FoodForm.Kind.SHARES) { save(FoodMixDraft(mapOf("dry" to "35", "wet" to "65"))) } },
            { save(FoodForm.Kind.SHARES) { save(it.record.toFoodMixDraft(clock.today(session))) } },
        )

    @Test
    fun meals() {
        fun draft(
            shown: Shown,
            more: Int,
        ): MealSlotsDraft {
            val slots = checkNotNull(shown.record.savedMealSlots).toDraft().slots
            val (first, second) = slots.map { it.percent.toInt() }
            val moved = listOf(slots[0].copy(percent = "${first + more}"), slots[1].copy(percent = "${second - more}"))
            return MealSlotsDraft(moved + slots.drop(2))
        }
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.savedMealSlots?.slots },
            { save(FoodForm.Kind.MEALS) { save(draft(it, 5)) } },
            { save(FoodForm.Kind.MEALS) { save(draft(it, 0)) } },
        )
    }

    private fun Shown.food(id: String) = record.foods.first { it.id == id }

    @Test
    fun theEnergyOfAFood() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.food("dry").kcalPerKg },
            { save(FoodForm.Kind.FOOD, it.food("dry")) { save(it.food("dry").toDraft('.').copy(energy = "3333")) } },
            { save(FoodForm.Kind.FOOD, it.food("dry")) { save(it.food("dry").toDraft('.')) } },
        )

    @Test
    fun aDeletedFood() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.food("third").deleted },
            { food.setDeleted("Test", it.food("third"), deleted = true) },
            { food.setDeleted("Test", it.food("third").copy(deleted = true), deleted = false) },
        )

    @Test
    fun anUndoneAmount() =
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.amount },
            {
                val changes = checkNotNull(food.state.value.ready).undoable.changes
                food.undo("Test", changes.first { it is PlanChange.BySetting })
            },
            { shown -> save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "${-shown.lessPercent()}")) } },
        ) { moment ->
            save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "${5 + moment.ordinal}")) }
        }

    private fun Shown.lessPercent() = (record.amount as Amount.Calculated).percent

    @Test
    fun aPausedFoodChange() {
        val day = clock.today(session)
        onMain { save(FoodForm.Kind.START_CHANGE) { save(FoodChangeDraft("dry", "wet", day, "5")) } }
        assertTakenBack(
            ::foodIsOnItsWay,
            {
                it.record.foodMix
                    ?.changeOn(day)
                    ?.step is OngoingChange.Step.Paused
            },
            { food.pauseChange("Test", checkNotNull(it.record.foodMix)) },
            { save(FoodForm.Kind.CHANGE_DAYS) { save(ChangeDaysDraft("4")) } },
        )
    }

    @Test
    fun aFoodChangeThatHasNotBegun() {
        val day = clock.today(session)
        assertTakenBack(
            ::foodIsOnItsWay,
            { it.record.foodMix?.parts },
            { save(FoodForm.Kind.START_CHANGE) { save(FoodChangeDraft("dry", "wet", day.plusDays(2), "5")) } },
            {
                food.cancelChange(
                    "Test",
                    checkNotNull(
                        food.state.value.ready
                            ?.expected
                            ?.foodMix,
                    ),
                )
            },
        )
    }

    private fun editDog(low: String) {
        dog.startEditing("Test", reviewsAdultWeight = false)
        dog.save(checkNotNull(dog.form.value?.before).toDraft('.').copy(low = low), null)
        assertEquals(null, dog.form.value)
    }

    @Test
    fun theAdultWeight() =
        assertTakenBack(::dogIsOnItsWay, { it.record.adultWeight }, { editDog("6.1") }, { editDog("7") })

    private fun Shown.weight() = record.weights.first { it.id == "first" }

    /** The form closes at once, so nobody is told that the person's own change is news. */
    private fun correct(
        weight: Weight,
        grams: Int,
    ) {
        dog.startCorrecting("Test", weight.id)
        dog.save(WeightDraft(kilosText(grams, '.'), weight.day(session.timeZone)))
        assertEquals(null, dog.weightForm.value)
    }

    @Test
    fun aCorrectedWeight() =
        assertTakenBack(
            ::dogIsOnItsWay,
            { it.weight().grams },
            { correct(it.weight(), 3_550) },
            { correct(it.weight(), it.weight().grams) },
        )

    @Test
    fun theFormForAWeightThatIsOpenedAtOnceSaysNothingOfTheChangeBefore() {
        disk.hold()
        val weight = settled().weight()
        onMain {
            correct(weight, 3_550)
            dog.startCorrecting("Test", weight.id)
        }
        waitingFor("the change to be on its way") { dogPage.first { page -> !page.sent && page.grams() == 3_550 } }
        onMain { dog.save(WeightDraft("3.6", weight.day(session.timeZone))) }
        assertEquals(null, onMain { dog.weightForm.value })
        disk.release()
        assertEquals(3_600, settled().weight().grams)
    }

    private fun DogPage.grams() = expected?.weights?.first { it.id == "first" }?.grams

    @Test
    fun aDeletedWeight() =
        assertTakenBack(
            ::dogIsOnItsWay,
            { it.weight().deleted },
            { dog.setDeleted("Test", it.weight(), deleted = true) },
            { dog.setDeleted("Test", checkNotNull(dog.notice.value?.saved), deleted = false) },
        )

    @Test
    fun aWeightThatIsNotUsed() =
        assertTakenBack(
            ::dogIsOnItsWay,
            { it.weight().use != false },
            { dog.decide("Test", it.weight(), use = false) },
            { dog.decide("Test", it.weight(), use = true) },
        )

    @Test
    fun anUndoneWeight() {
        fun Shown.newest() = record.weights.maxBy { it.createdAt }
        assertTakenBack(
            ::dogIsOnItsWay,
            { it.newest().deleted },
            {
                val changes = checkNotNull(dog.state.value.ready).undoable.changes
                dog.undo("Test", changes.filterIsInstance<PlanChange.ByWeight>().first())
            },
            { dog.setDeleted("Test", it.newest(), deleted = false) },
        ) { moment -> dog.log("Test", "$moment", WeightDraft("3.${6 + moment.ordinal}", clock.today(session))) }
    }

    @Test
    fun aTrip() =
        assertTakenBack(
            { todayPage.first { !it.sent } },
            { shown -> shown.events.first { it.id == "trip" }.deleted },
            { shown -> today.trips.undo("Test", shown.events.first { it.id == "trip" }) },
            { shown -> today.trips.restore("Test", shown.events.first { it.id == "trip" }) },
        )

    @Test
    fun theNoteOfATrip() {
        fun note(
            shown: Shown,
            note: String,
        ) {
            today.trips.correct("Test", shown.events.first { it.id == "trip" })
            today.trips.save(checkNotNull(today.trips.form.value).event.toDraft().copy(note = note))
            assertEquals(null, today.trips.form.value)
        }
        assertTakenBack(
            { todayPage.first { !it.sent } },
            { shown -> shown.events.first { it.id == "trip" }.note },
            { note(it, "Rain") },
            { note(it, "") },
        )
    }

    @Test
    fun theEndOfANap() {
        fun nap(shown: Shown) = shown.events.first { it.id == "nap" }
        assertTakenBack(
            { todayPage.first { !it.sent } },
            { nap(it).endedAt != null },
            { shown ->
                today.naps.open("Test")
                today.naps.end(nap(shown))
                assertEquals(null, today.naps.form.value)
            },
            { shown ->
                today.naps.correct("Test", nap(shown))
                val form = checkNotNull(today.naps.form.value)
                today.naps.save(form.event.toSpanDraft(null).copy(hasEnd = false))
                assertEquals(null, today.naps.form.value)
            },
        )
    }

    @Test
    fun aBodyCheck() =
        assertTakenBack(
            { bodyPage.first { !it.sent } },
            { it.checks.single().deleted },
            { body.setDeleted("Test", it.checks.single(), deleted = true) },
            { body.setDeleted("Test", it.checks.single(), deleted = false) },
        )
}
