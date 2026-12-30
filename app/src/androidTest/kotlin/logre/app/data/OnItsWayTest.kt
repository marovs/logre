package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.SlowDisk
import logre.app.newSettings
import logre.app.waitUntilConfirmed
import logre.app.waitingFor
import logre.domain.dog.Amount
import logre.domain.dog.BodyCheck
import logre.domain.dog.Dog
import logre.domain.dog.DogChange
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.event.Event
import logre.domain.meal.Meal
import logre.domain.meal.MealKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration

/** What the repositories tell while the phone is slow to note a write, put together as the pages do it. */
@RunWith(AndroidJUnit4::class)
class OnItsWayTest {
    @get:Rule
    val phones = Phones()

    private data class Page(
        val list: Observed<List<Dog>>,
        val record: Observed<DogRecord>,
        val events: Observed<List<Event>?>,
        val checks: Observed<List<BodyCheck>?>,
        val meals: Observed<List<Meal>>,
    ) {
        private val all get() = listOf(list, record, events, checks, meals)
        val sent get() = all.all { it.sent }
        val isRead get() = all.all { it.current } && record.value.foods.size == 2

        fun event(id: String) = events.expected?.find { it.id == id }
    }

    private val clock = AppClock()
    private val now = clock.instant()
    private val disk = SlowDisk()
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private val today get() = clock.today(session)
    private val dogs get() = phone.dogs(clock)
    private val events get() = phone.events(clock)
    private val checks get() = phone.bodyChecks(clock)
    private lateinit var phone: Phone
    private lateinit var session: Session

    private val trip = Samples.trip("trip", now.minusSeconds(60))
    private val oldTrip = Samples.trip("old", now.minus(Duration.ofDays(5)))
    private val check = BodyCheck("check", score = 5, checkedAt = now, createdAt = now)

    @Before
    fun setUp() {
        waitingFor("a dog with something of everything") {
            phone = phones.start(disk)
            session = FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")
            phone.store(session, puppy())
            for (event in listOf(trip, oldTrip)) events.add(session, "Test", event)
            events.correct(session, "Test", oldTrip, oldTrip.copy(deletedAt = now))
            checks.add(session, "Test", check)
        }
        phone.writes.waitUntilConfirmed(session)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun puppy() = Samples.puppy(today, session.timeZone)

    private fun pages(): Flow<Page> =
        combine(
            dogs.observeDogs(session),
            dogs.observeRecord(session, puppy().dog),
            events.observe(session, "Test", now.minus(Duration.ofDays(1))),
            checks.observe(session, "Test"),
            phone.meals(clock).observe(session, "Test", today),
            ::Page,
        )

    /** [isKnown] is whether the page has what [write] stores. */
    private fun assertKnownWhenOnItsWay(
        isKnown: (Page) -> Boolean,
        write: suspend (Page) -> Unit,
    ) {
        val latest = MutableStateFlow<Page?>(null)
        val heard = mutableListOf<Page>()
        scope.launch {
            pages().collect {
                heard += it
                latest.value = it
            }
        }

        fun page(
            what: String,
            until: (Page) -> Boolean,
        ) = checkNotNull(waitingFor(what) { latest.first { it != null && until(it) } })
        val before = page("the page") { it.isRead && it.sent }
        assertFalse(isKnown(before))
        disk.hold()
        runBlocking(Dispatchers.Main) {
            heard.clear()
            scope.launch { write(before) }
        }
        val held = page("the write to be on its way") { !it.sent && isKnown(it) }
        assertEquals(before.record.value, held.record.value)
        assertEquals(before.events.value, held.events.value)
        assertEquals(before.checks.value, held.checks.value)
        disk.release()
        page("the write to be stored") { it.isRead && it.sent }
        val early = runBlocking(Dispatchers.Main) { heard.takeWhile { !isKnown(it) }.filter { !it.sent } }
        assertEquals("Pages that heard that something was on its way, but not what", 0, early.size)
    }

    @Test
    fun aSetting() =
        assertKnownWhenOnItsWay({ it.record.expected.amount == Amount.Calculated(-10) }) {
            dogs.addSetting(session, "Test", Amount.Calculated(-10))
        }

    @Test
    fun aWeight() =
        assertKnownWhenOnItsWay({ page ->
            page.record.expected.weights
                .any { it.grams == 3_600 }
        }) { page ->
            val weight =
                page.record.value.weights
                    .single()
            dogs.change(session, "Test", checkNotNull(page.record.value.changeWeight(weight.copy(grams = 3_600))))
        }

    @Test
    fun aFood() =
        assertKnownWhenOnItsWay({ page ->
            page.record.expected.foods
                .any { it.kcalPerKg == 3_900 }
        }) { page ->
            val dry =
                page.record.value.foods
                    .first { it.id == "dry" }
            dogs.saveFood(session, "Test", dry, dry.copy(kcalPerKg = 3_900))
        }

    @Test
    fun theDogAndASettingTogether() =
        assertKnownWhenOnItsWay({
            it.record.expected.dog.name == "Renamed" && it.record.expected.amount == Amount.Calculated(-10)
        }) { page ->
            val dog = page.record.value.dog
            dogs.change(session, DogChange(dog, dog.copy(name = "Renamed"), listOf(Amount.Calculated(-10)), null, null))
        }

    @Test
    fun anotherDog() =
        assertKnownWhenOnItsWay({ page -> page.list.expected.any { it.id == "Second" } }) {
            val second = Samples.puppy(today, session.timeZone, "Second")
            dogs.add(session, second.dog, listOf(LifeStage.Puppy), Weight("w", 3_470, now, now))
        }

    @Test
    fun aTrip() =
        assertKnownWhenOnItsWay({ it.event("trip")?.deleted == true }) {
            events.correct(session, "Test", trip, trip.copy(deletedAt = now))
        }

    @Test
    fun aTripThatIsOnlyReadBecauseItWasDeleted() =
        assertKnownWhenOnItsWay({ it.event("old")?.deleted == false }) {
            events.correct(session, "Test", oldTrip.copy(deletedAt = now), oldTrip)
        }

    @Test
    fun aBodyCheck() =
        assertKnownWhenOnItsWay({ page ->
            page.checks.expected
                ?.single()
                ?.deleted == true
        }) {
            checks.setDeleted(session, "Test", check, deleted = true)
        }

    /** Nothing is worked out from a meal, so there is nothing else to hear. */
    @Test
    fun aMealIsOnItsWayAtOnce() {
        val latest = MutableStateFlow<Page?>(null)
        scope.launch { pages().collect { latest.value = it } }
        waitingFor("the page") { latest.first { it != null && it.isRead && it.sent } }
        disk.hold()
        scope.launch {
            phone.meals(clock).log(session, "Test", MealKey(today, "a"), Samples.given(session.uid, 100, now))
        }
        val held = checkNotNull(waitingFor("the meal to be on its way") { latest.first { it?.sent == false } })
        assertEquals(emptyList<Meal>(), held.meals.value)
        disk.release()
        waitingFor("the meal to be stored") { latest.first { it != null && it.sent && it.meals.value.size == 1 } }
    }
}
