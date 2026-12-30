package logre.app.food

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.SetClock
import logre.app.SlowDisk
import logre.app.Tapping
import logre.app.data.AppClock
import logre.app.data.FirestoreSessions
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.plain
import logre.app.data.today
import logre.app.dog.DogState
import logre.app.dog.DogViewModel
import logre.app.newSettings
import logre.app.puppyWithQuestions
import logre.app.waitUntilConfirmed
import logre.app.waitingFor
import logre.app.withLowerWeight
import logre.domain.dog.Amount
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.MealSlots
import logre.domain.dog.changeWeight
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.FoodDraft
import logre.domain.food.FoodKind
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft
import logre.domain.food.toFoodMixDraft
import logre.domain.unsaved.UnsavedLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Each form is opened and saved again before the phone has noted the first change. */
@RunWith(AndroidJUnit4::class)
class SavedTwiceTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val disk = SlowDisk()
    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private lateinit var phone: Phone
    private lateinit var session: Session
    private lateinit var viewModel: FoodViewModel

    @Before
    fun setUp() =
        waitingFor("a phone") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
        }

    @After
    fun tearDown() = scope.cancel()

    private fun open(
        record: DogRecord = puppy(),
        clock: Clock = this.clock,
    ) {
        waitingFor("the dog") {
            phone.store(session, record)
            val sessions =
                object : Sessions {
                    override suspend fun open() = session
                }
            withContext(Dispatchers.Main) {
                viewModel =
                    phones.closeAfterTest(
                        FoodViewModel(sessions, phone.dogs(clock), phone.follower(clock), clock, SavedStateHandle()),
                    )
            }
            scope.launch { viewModel.state.collect {} }
            ready { it.sent && it.record?.foods?.size == record.foods.size }
        }
    }

    private fun puppy() = Samples.puppy(clock.today(session), session.timeZone)

    private suspend fun ready(until: (FoodState.Ready) -> Boolean) =
        viewModel.state.filterIsInstance<FoodState.Ready>().first(until)

    /** Saves [change] of what the form shows. */
    private fun save(
        kind: FoodForm.Kind,
        foodId: String? = null,
        change: FoodViewModel.(FoodForm) -> Unit,
    ) = runBlocking(Dispatchers.Main) {
        val food = ready { true }.record?.foods?.find { it.id == foodId }
        viewModel.open("Test", kind, food)
        viewModel.change(checkNotNull(viewModel.form.value))
        assertEquals(null, viewModel.form.value)
    }

    private fun twice(
        first: () -> Unit,
        second: () -> Unit,
    ): DogRecord {
        disk.hold()
        first()
        waitingFor("the first change to be on its way") { ready { !it.sent } }
        second()
        disk.release()
        return phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog))
    }

    private fun MealSlotsDraft.with(vararg percents: Int) =
        MealSlotsDraft(slots.zip(percents.toList()) { slot, percent -> slot.copy(percent = percent.toString()) })

    @Test
    fun mealsKeepTheFirstChange() {
        open()
        val stored =
            twice(
                { save(FoodForm.Kind.MEALS) { save(shownMeals(it).with(45, 30, 25)) } },
                {
                    save(FoodForm.Kind.MEALS) {
                        val breakfast =
                            shownMeals(it)
                                .slots
                                .first()
                                .percent
                                .toInt()
                        save(shownMeals(it).with(breakfast, 100 - 24 - breakfast, 24))
                    }
                },
            )
        assertEquals(listOf(45, 31, 24), stored.savedMealSlots?.slots?.map { it.percent })
    }

    private fun shownMeals(form: FoodForm) = checkNotNull(form.before.savedMealSlots).toDraft()

    @Test
    fun sharesKeepTheFirstChange() {
        val puppy = puppy()
        open(puppy.copy(foods = puppy.foods + Samples.wet.copy(id = "third", name = "Third test")))
        val stored =
            twice(
                {
                    save(FoodForm.Kind.SHARES) {
                        save(it.before.toFoodMixDraft(it.openedOn).copy(shares = mapOf("dry" to "50", "wet" to "50")))
                    }
                },
                {
                    save(FoodForm.Kind.SHARES) {
                        val shown = it.before.toFoodMixDraft(it.openedOn).shares
                        val wet = shown.getValue("wet").toInt()
                        save(
                            it.before.toFoodMixDraft(it.openedOn).copy(
                                shares =
                                    shown + ("dry" to "${90 - wet}") + ("third" to "10"),
                            ),
                        )
                    }
                },
            )
        assertEquals(
            mapOf("dry" to 40, "wet" to 50, "third" to 10),
            stored.foodMix?.parts?.associate {
                it.foodId to
                    it.percent
            },
        )
    }

    @Test
    fun theFirstFoodKeepsItsShareWhenAnotherIsAdded() {
        val puppy = puppy()
        open(
            puppy.copy(
                foods = emptyList(),
                settings = puppy.settings.filterNot { it.value is FoodMix || it.value is MealSlots },
            ),
        )
        val stored =
            twice(
                { save(FoodForm.Kind.FOOD) { save(FoodDraft("First", FoodKind.DRY, "3800")) } },
                { save(FoodForm.Kind.FOOD) { save(FoodDraft("Second", FoodKind.DRY, "3900")) } },
            )
        val names = stored.foods.associate { it.id to it.name }
        assertEquals(setOf("First", "Second"), names.values.toSet())
        assertEquals(listOf("First" to 100), stored.foodMix?.parts?.map { names[it.foodId] to it.percent })
    }

    @Test
    fun theLastAmountAppliesAlsoWhenItIsTheOldOne() {
        open()
        val stored =
            twice(
                { save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "10")) } },
                { save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.AS_CALCULATED)) } },
            )
        assertEquals(Amount.Calculated(0), stored.amount)
    }

    @Test
    fun aFoodKeepsBothChangesAndCanBeChangedBack() {
        open()
        val stored =
            twice(
                {
                    save(FoodForm.Kind.FOOD, "dry") {
                        save(checkNotNull(it.food).toDraft('.').copy(name = "Renamed", energy = "3900"))
                    }
                },
                { save(FoodForm.Kind.FOOD, "dry") { save(checkNotNull(it.food).toDraft('.').copy(energy = "3800")) } },
            )
        val dry = stored.foods.first { it.id == "dry" }
        assertEquals("Renamed" to 3_800, dry.name to dry.kcalPerKg)
    }

    @Test
    fun whatIsBuiltOnAChangeThatCouldNotBeNotedIsNotStoredEither() {
        open()
        disk.hold()
        save(FoodForm.Kind.FOOD) { save(FoodDraft("Third test", FoodKind.DRY, "3900")) }
        waitingFor("the first change to be on its way") { ready { it.expected?.foods?.size == 3 } }
        save(FoodForm.Kind.SHARES) {
            val new = it.before.foods.first { food -> food.name == "Third test" }
            save(FoodMixDraft(mapOf("dry" to "50", new.id to "50")))
        }
        waitingFor("the second change to be on its way") {
            ready {
                it.expected
                    ?.foodMix
                    ?.parts
                    ?.size == 2 &&
                    it.expected.foodMix != it.record?.foodMix
            }
        }
        disk.fail()
        val stored = waitingFor("both to fail") { ready { it.sent && it.expected == it.record } }
        assertEquals(2, stored.record?.foods?.size)
        assertEquals(Samples.dryAndWet, stored.record?.foodMix)
        assertEquals(stored.record, stored.expected)
        assertEquals(true, viewModel.refused.value)
        save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "10")) }
        assertEquals(
            Amount.Calculated(-10),
            phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog)).amount,
        )
    }

    @Test
    fun aChangeThatTheServerRefusesIsStillToldAboutWhenAnotherWasBuiltOnIt() {
        val ahead = SetClock(clock.instant())
        open(clock = ahead)
        val now = ahead.now
        ahead.now = now.plus(Duration.ofDays(3))
        disk.hold()
        save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "10")) }
        waitingFor("the first change to be on its way") { ready { !it.sent } }
        ahead.now = now
        save(FoodForm.Kind.MEALS) { save(shownMeals(it).with(45, 30, 25)) }
        disk.release()
        val stored = phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog))
        assertEquals(Amount.Calculated(0), stored.amount)
        assertEquals(listOf(45, 30, 25), stored.savedMealSlots?.slots?.map { it.percent })
        assertEquals(
            listOf(UnsavedLog.State.LOST),
            waitingFor("the list") { phone.saved.now() }?.logs?.map { it.state },
        )
        waitingFor("the form to show what is stored") { ready { it.sent && it.expected == it.record } }
    }

    @Test
    fun somebodyElsesChangeIsToldAboutAlsoWhileMineIsOnItsWay() {
        open()
        val other = waitingFor("another phone") { phones.start() }
        val theirs = session.copy(uid = other.uid)
        Admin.setMember(session.householdId, other.uid, "active")
        disk.hold()
        save(FoodForm.Kind.AMOUNT) { save(AmountDraft(AmountKind.LESS, "10")) }
        waitingFor("my change to be on its way") { ready { it.expected?.amount == Amount.Calculated(-10) } }
        runBlocking(Dispatchers.Main) { viewModel.open("Test", FoodForm.Kind.AMOUNT) }
        waitingFor("their change") {
            other.dogs(clock).addSetting(theirs, "Test", Amount.Calculated(7))
            ready { it.record?.amount == Amount.Calculated(7) }
        }
        disk.release()
        val stored = phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog))
        assertEquals(Amount.Calculated(7), stored.amount)
        val form = checkNotNull(viewModel.form.value)
        assertEquals(
            ChangedBy.SOMEBODY_ELSE,
            form.changedBy(
                checkNotNull(
                    waitingFor("the dog") {
                        ready { it.sent }
                    }.expected,
                ),
                form.openedOn,
            ),
        )
    }

    private fun openFood(until: (FoodState.Ready) -> Boolean = { true }): FoodDraft {
        waitingFor("the food to open") { ready(until) }
        return runBlocking(Dispatchers.Main) {
            viewModel.open("Test", FoodForm.Kind.FOOD, ready { true }.record?.foods?.first { it.id == "dry" })
            checkNotNull(viewModel.form.value?.food).toDraft('.')
        }
    }

    private fun saveAnyway(draft: FoodDraft) =
        runBlocking(Dispatchers.Main) {
            viewModel.save(draft)
            assertEquals(true, viewModel.form.value?.isWarned)
            viewModel.save(draft)
            assertEquals(null, viewModel.form.value)
        }

    private fun openedChangedBy() =
        checkNotNull(viewModel.form.value).let { form ->
            form.changedBy(checkNotNull(waitingFor("the dog") { ready { true } }.expected), form.openedOn)
        }

    private fun DogRecord.dry() = foods.first { it.id == "dry" }

    private fun storedNow() = phone.stored(session, phone.dogs(clock).observeRecord(session, puppy().dog))

    @Test
    fun aChangeMadeOfflineBeforeMineIsKeptWhenItArrivesAfter() {
        open()
        val other = waitingFor("another phone") { phones.start() }
        val theirs = session.copy(uid = other.uid)
        Admin.setMember(session.householdId, other.uid, "active")
        val theirDogs = other.dogs(SetClock(clock.instant().minusSeconds(3_600)))
        val dry =
            waitingFor("their dog") {
                val read = theirDogs.observeRecord(theirs, puppy().dog).first { it.current && it.value.foods.size == 2 }
                other.firestore.disableNetwork().await()
                read.value.dry()
            }
        val saving = scope.launch { theirDogs.saveFood(theirs, "Test", dry, dry.copy(kcalPerKg = 4_200)) }
        waitingFor("their change to be noted") { other.saved.observe().first { it?.logs.orEmpty().isNotEmpty() } }
        save(FoodForm.Kind.FOOD, "dry") { save(checkNotNull(it.food).toDraft('.').copy(name = "First")) }
        assertEquals("First", storedNow().dry().name)
        val draft = openFood { it.sent && it.record?.dry()?.name == "First" }
        waitingFor("their change to arrive") {
            other.firestore.enableNetwork().await()
            saving.join()
            ready { it.record?.dry()?.kcalPerKg == 4_200 }
        }
        assertEquals(ChangedBy.SOMEBODY_ELSE, openedChangedBy())
        saveAnyway(draft.copy(name = "Second"))
        assertEquals("Second" to 4_200, storedNow().dry().run { name to kcalPerKg })
    }

    @Test
    fun aChangeThatCouldNotBeNotedIsStoredByTheFormThatStillShowsIt() {
        open()
        disk.hold()
        save(FoodForm.Kind.FOOD, "dry") {
            save(checkNotNull(it.food).toDraft('.').copy(name = "First", energy = "4200"))
        }
        val draft = openFood { it.expected?.dry()?.name == "First" }
        disk.fail()
        waitingFor("the note to fail") { ready { it.sent && it.expected == it.record } }
        assertEquals(ChangedBy.NOBODY, openedChangedBy())
        saveAnyway(draft.copy(energy = "4100"))
        assertEquals("First" to 4_100, storedNow().dry().run { name to kcalPerKg })
    }

    @Test
    fun aNotedChangeThatTheServerRefusesIsStoredByTheFormThatStillShowsIt() {
        open()
        waitingFor("no network") { phone.firestore.disableNetwork().await() }
        val dry = Samples.dry
        val document = phone.firestore.document("households/${session.householdId}/dogs/Test/foods/dry")
        val change =
            mapOf(
                "name" to "First",
                "notInTheRules" to true,
                "updatedBy" to session.uid,
                "updatedAt" to Timestamp(clock.instant()),
            )
        val refused =
            scope.async {
                try {
                    phone.writes.write(session) { change(document, change) }
                    false
                } catch (_: RefusedException) {
                    true
                }
            }
        val draft = openFood { it.record?.dry()?.name == "First" && it.under.isNotEmpty() }
        waitingFor("the refusal") {
            phone.firestore.enableNetwork().await()
            assertEquals(true, refused.await())
            ready { it.sent && it.record?.dry()?.name == dry.name }
        }
        assertEquals(ChangedBy.NOBODY, openedChangedBy())
        saveAnyway(draft.copy(energy = "4100"))
        assertEquals("First" to 4_100, storedNow().dry().run { name to kcalPerKg })
    }

    /** Everything stored about the dog, without the random IDs. */
    private suspend fun documents(dogId: String): List<Any?> {
        val dog = phone.firestore.document("households/${session.householdId}/dogs/$dogId")
        val parts =
            listOf("weights", "settings", "foods").map { part ->
                dog
                    .collection(part)
                    .get(Source.SERVER)
                    .await()
                    .documents
                    .map { it.plain().orEmpty().toSortedMap() }
            }
        return listOf(dog.get(Source.SERVER).await().plain()) +
            parts.map { all -> all.sortedBy { "${it["createdAt"]} $it" } }
    }

    private fun tapTwice(
        dogId: String,
        seed: Int,
        start: Instant,
        isFast: Boolean,
    ): Pair<List<String>, List<Any?>> {
        val time = SetClock(start)
        val plain = puppyWithQuestions(start, session.timeZone).run { copy(dog = dog.copy(id = dogId)) }
        val puppy = if (seed % 2 == 1) plain.withLowerWeight(start) else plain
        val sessions =
            object : Sessions {
                override suspend fun open() = session
            }
        waitingFor("the dog to be stored") {
            phone.store(session, puppy.copy(weights = puppy.weights.take(1)))
            var record = puppy.copy(weights = puppy.weights.take(1))
            for (weight in puppy.weights.drop(1)) {
                val change = checkNotNull(record.changeWeight(weight))
                phone.dogs(SetClock(weight.createdAt)).change(session, dogId, change)
                record = record.copy(weights = record.weights + weight)
            }
        }
        val saved = { SavedStateHandle(mapOf("dog" to dogId)) }
        val dogs = onMain { DogViewModel(sessions, phone.dogs(time), phone.follower(time), time, saved()) }
        val food = onMain { FoodViewModel(sessions, phone.dogs(time), phone.follower(time), time, saved()) }
        for (viewModel in listOf(dogs, food)) phones.closeAfterTest(viewModel)
        val watching = listOf(scope.launch { dogs.state.collect {} }, scope.launch { food.state.collect {} })

        fun settled() {
            phone.writes.waitUntilConfirmed(session)
            waitingFor("both view models to have everything") {
                dogs.state.first {
                    it is DogState.Ready &&
                        it.sent &&
                        it.shown
                            ?.weights
                            .orEmpty()
                            .size >= puppy.weights.size &&
                        it.shown == it.expected
                }
                food.state.first {
                    it is FoodState.Ready &&
                        it.sent &&
                        it.record?.foods?.size == 2 &&
                        it.record == it.expected
                }
            }
        }
        settled()
        val person = onMain { Tapping(dogs, food, time, seed) }
        if (isFast) disk.hold()
        val taps =
            List(2) {
                time.now = time.now.plusSeconds(1)
                onMain { person.tap() }.also {
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    if (!isFast) settled()
                }
            }
        disk.release()
        settled()
        watching.forEach { it.cancel() }
        return taps to waitingFor("the documents") { documents(dogId) }
    }

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    @Test
    fun theSameDocumentsAreStoredWithAndWithoutTimeBetweenTheTaps() {
        val start = clock.instant().minusSeconds(3_600)
        val answeredAt = mutableListOf<Int>()

        fun compare(seed: Int) {
            val slow = tapTwice("slow$seed", seed, start, isFast = false)
            val fast = tapTwice("fast$seed", seed, start, isFast = true)
            assertEquals("Seed $seed", slow, fast)
            answeredAt += slow.first.indices.filter { slow.first[it] == Tapping.ANSWER }
        }

        fun hasEnough() = answeredAt.size >= 6 && answeredAt.toSet() == setOf(0, 1)
        (1..20).forEach(::compare)
        val asked = (21..1_000 step 2).filter { Tapping.mayAnswer(it, taps = 2) }.take(20).iterator()
        while (!hasEnough() && asked.hasNext()) compare(asked.next())
        assertTrue("Answers about a weight, by tap: $answeredAt", hasEnough())
    }
}
