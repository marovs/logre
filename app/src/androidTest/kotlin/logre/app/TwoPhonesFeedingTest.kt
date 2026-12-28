package logre.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.domain.Amount
import logre.domain.DogRecord
import logre.domain.FoodMix
import logre.domain.FoodPart
import logre.domain.Meal
import logre.domain.MealSlots
import logre.domain.MealStatus
import logre.domain.ShownMeal
import logre.domain.givenAsPlanned
import logre.domain.mealSlotsWaitUntilTomorrow
import logre.domain.mealsOn
import logre.domain.savedMealSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

/** The conflicts are numbered as in docs/data-model.md. */
@RunWith(AndroidJUnit4::class)
class TwoPhonesFeedingTest {
    @get:Rule
    val phones = Phones()

    private val clock = Clock.systemUTC()

    private inner class Side(
        val phone: Phone,
        val session: Session,
    ) {
        val today: LocalDate = clock.today(session)
        val dogs = FirestoreDogRepository(phone.firestore, clock)
        val meals = FirestoreMealRepository(phone.firestore, clock)

        private fun day() =
            combine(
                dogs.observeRecord(session, Samples.puppy(today, session.timeZone).dog),
                meals.observe(session, "Test", today),
            ) { record, meals ->
                Observed(
                    value = record.value to meals.value,
                    sent = record.sent && meals.sent,
                    current = record.current && meals.current,
                    incomplete = record.incomplete || meals.incomplete,
                )
            }

        suspend fun seen(until: (DogRecord, List<Meal>) -> Boolean): Pair<DogRecord, List<Meal>> =
            day().first { until(it.value.first, it.value.second) }.value

        suspend fun synced(until: (DogRecord, List<Meal>) -> Boolean): Pair<DogRecord, List<Meal>> =
            day().first { it.sent && it.current && until(it.value.first, it.value.second) }.value

        suspend fun fed(): DogRecord =
            synced { record, _ -> record.foods.size == 2 && record.foodMix != null && record.weights.size == 1 }.first

        suspend fun dinner(record: DogRecord): ShownMeal =
            record.mealsOn(today, seen { _, _ -> true }.second).last { it.slot != null }

        suspend fun give(shown: ShownMeal) =
            meals.log(session, "Test", shown.meal.key, shown.givenAsPlanned(session.uid, clock.instant()))

        suspend fun offline() = phone.firestore.disableNetwork().await()

        suspend fun online() = phone.firestore.enableNetwork().await()
    }

    private fun test(block: suspend CoroutineScope.(Side, Side) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).open()
                Admin.setMember(session.householdId, bo.uid, "active")
                ann.firestore.store(session, Samples.puppy(clock.today(session), session.timeZone))
                block(Side(ann, session), Side(bo, session.copy(uid = bo.uid)))
            }
        }

    @Test
    fun everythingAboutTheFoodIsStoredAndReadBackOnTheOtherPhone() =
        test { ann, bo ->
            val puppy = Samples.puppy(ann.today, ann.session.timeZone)
            val seen = bo.fed()
            assertEquals(puppy.plan(ann.today), seen.plan(ann.today))
            assertEquals(Samples.threeMeals, seen.savedMealSlots)
        }

    @Test
    fun conflict1_differentAmountsLoggedOfflineBothSurviveWithTheirPlans() =
        test { ann, bo ->
            ann.fed()
            bo.fed()
            ann.offline()
            bo.offline()
            val change = async { bo.dogs.addSetting(bo.session, "Test", Amount.Calculated(-10)) }
            val anns = ann.dinner(ann.seen { record, _ -> record.foods.size == 2 }.first)
            val bos = bo.dinner(bo.seen { record, _ -> record.amount == Amount.Calculated(-10) }.first)
            assertNotEquals(anns.planned?.foods, bos.planned?.foods)
            val logs = listOf(async { ann.give(anns) }, async { bo.give(bos) })
            ann.seen { _, meals -> meals.isNotEmpty() }
            bo.seen { _, meals -> meals.isNotEmpty() }
            ann.online()
            bo.online()
            logs.awaitAll()
            change.await()
            for (side in listOf(ann, bo)) {
                val dinner = side.synced { _, meals -> meals.any { it.entries.size == 2 } }.second.single()
                assertTrue(dinner.status is MealStatus.LoggedBySeveral)
                val byPerson = dinner.entries.associateBy { it.by }
                for ((uid, shown) in mapOf(ann.session.uid to anns, bo.session.uid to bos)) {
                    val entry = byPerson.getValue(uid)
                    assertEquals(shown.planned?.foods, entry.foods)
                    assertEquals(shown.planned, entry.planned)
                }
            }
        }

    @Test
    fun conflict4_theNewestFoodMixAppliesAndTheOtherStaysInTheHistory() =
        test { ann, bo ->
            ann.fed()
            bo.fed()

            fun mix(dry: Int) = FoodMix(listOf(FoodPart("dry", dry), FoodPart("wet", 100 - dry)))
            ann.offline()
            bo.offline()
            val first = async { ann.dogs.addSetting(ann.session, "Test", mix(60)) }
            ann.seen { record, _ -> record.foodMix == mix(60) }
            val second = async { bo.dogs.addSetting(bo.session, "Test", mix(50)) }
            bo.seen { record, _ -> record.foodMix == mix(50) }
            bo.online()
            second.await()
            ann.online()
            first.await()
            for (side in listOf(ann, bo)) {
                val (record, _) = side.synced { record, _ -> record.settings.count { it.value is FoodMix } == 3 }
                assertEquals(mix(50), record.foodMix)
                val newest = record.settings.filter { it.value is FoodMix }.maxBy { it.effectiveFrom }
                assertEquals(bo.session.uid, newest.updatedBy)
            }
        }

    @Test
    fun conflict7_aMealFromTheOldScheduleStillShowsAndANewScheduleStartsTomorrow() =
        test { ann, bo ->
            val record = bo.fed()
            ann.fed()
            bo.offline()
            val new =
                MealSlots(
                    Samples.threeMeals.slots
                        .take(2)
                        .map { it.copy(percent = 50) },
                )
            ann.dogs.addSetting(ann.session, "Test", new)
            val dinner = bo.dinner(record)
            val log = async { bo.give(dinner) }
            bo.seen { _, meals -> meals.isNotEmpty() }
            bo.online()
            log.await()
            for (side in listOf(ann, bo)) {
                val (seen, meals) = side.synced { it, meals -> it.savedMealSlots == new && meals.isNotEmpty() }
                assertTrue(seen.mealSlotsWaitUntilTomorrow(side.today))
                assertEquals(listOf("a", "b", "c"), seen.mealsOn(side.today, meals).map { it.meal.key.slotId })
                val tomorrow = side.today.plusDays(1)
                val late = meals.map { it.copy(key = it.key.copy(date = tomorrow)) }
                val shown = seen.mealsOn(tomorrow, late)
                assertEquals(listOf("a", "b", "c"), shown.map { it.meal.key.slotId })
                assertNull(shown.last().slot)
                assertEquals(dinner.name, shown.last().name)
            }
        }

    @Test
    fun undoingALogChangesOnlyThatEntry() =
        test { ann, bo ->
            val dinner = ann.dinner(ann.fed())
            ann.give(dinner)
            bo.give(dinner)
            val meal = ann.synced { _, meals -> meals.any { it.entries.size == 2 } }.second.single()
            val anns = meal.entries.first { it.by == ann.session.uid }
            ann.meals.correct(ann.session, "Test", meal.key, anns, anns.copy(deleted = true))
            val after = bo.synced { _, meals -> meals.any { meal -> meal.entries.any { it.deleted } } }.second.single()
            assertEquals(anns.copy(deleted = true), after.entries.first { it.by == ann.session.uid })
            assertEquals(bo.session.uid, (after.status as MealStatus.Logged).entry.by)
        }
}
