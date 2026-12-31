package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.newSettings
import logre.app.today.eventsFrom
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealSlots
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.answer
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.weightQuestion
import logre.domain.event.Event
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import logre.domain.event.treatsOf
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.WeightEvent
import logre.domain.food.cameLateAt
import logre.domain.food.check
import logre.domain.food.mealSlotsWaitUntilTomorrow
import logre.domain.food.pausedChange
import logre.domain.food.recentChanges
import logre.domain.food.savedMealSlots
import logre.domain.food.served
import logre.domain.food.undo
import logre.domain.food.undone
import logre.domain.meal.Meal
import logre.domain.meal.MealStatus
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import logre.domain.meal.answered
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

/** The conflicts are numbered as in docs/data-model.md. */
@RunWith(AndroidJUnit4::class)
class TwoPhonesFeedingTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()

    private inner class Side(
        val phone: Phone,
        val session: Session,
    ) {
        val today: LocalDate = clock.today(session)
        val dogs = phone.dogs(clock)
        val meals = phone.meals(clock)
        private val events = phone.events(clock)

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

        suspend fun treat(
            id: String,
            details: Treat,
        ) = events.add(session, "Test", Samples.treat(id, clock.instant(), details, by = session.uid))

        suspend fun treats(until: (List<Event>) -> Boolean): List<Event> =
            events
                .observe(session, "Test", session.eventsFrom(today))
                .mapNotNull { it.value }
                .first(until)

        suspend fun offline() = phone.firestore.disableNetwork().await()

        suspend fun online() = phone.firestore.enableNetwork().await()
    }

    private fun test(block: suspend CoroutineScope.(Side, Side) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Test")
                Admin.setMember(session.householdId, bo.uid, "active")
                ann.store(session, Samples.puppy(clock.today(session), session.timeZone))
                block(Side(ann, session), Side(bo, session.copy(uid = bo.uid)))
            }
        }

    @Test
    fun everythingAboutTheFoodIsStoredAndReadBackOnTheOtherPhone() =
        test { ann, bo ->
            val puppy = Samples.puppy(ann.today, ann.session.timeZone)
            val byAnn =
                puppy.copy(
                    weights = puppy.weights.map { it.copy(changedBy = ann.session.uid, usedBefore = emptyList()) },
                )
            val seen = bo.fed()
            assertEquals(byAnn.plan(ann.today), seen.plan(ann.today))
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

    /** Bo's phone was away for three days. Ann had Today open before what it had waiting arrived. */
    @Test
    fun whatAnotherPhoneChangedDaysAgoIsToldAboutWhenItArrivesAndAfterARestart() =
        test { ann, bo ->
            val dog = ann.fed().dog

            suspend fun Phone.today(until: (DogRecord) -> Boolean) =
                dogs().observeRecord(ann.session, dog, tells = true).first { it.current && until(it.value) }.value

            fun DogRecord.told() = recentChanges(ann.today, clock.instant()).filter { it.by == bo.session.uid }
            assertEquals(emptyList<PlanChange>(), ann.phone.today { it.foodMix != null }.told())
            val daysAgo = bo.phone.dogs(Clock.offset(clock, Duration.ofDays(-3)))
            daysAgo.addSetting(bo.session, "Test", Amount.Pinned(200))
            val late = ann.phone.today { it.amount == Amount.Pinned(200) }
            val change = late.told().single() as PlanChange.BySetting
            assertTrue(change.at < clock.instant() - Duration.ofDays(2))
            assertTrue(checkNotNull(late.cameLateAt(change)) > clock.instant() - Duration.ofMinutes(5))
            assertNotEquals(change.before, change.after)
            val restarted = phones.restart(ann.phone).today { it.amount == Amount.Pinned(200) }
            assertEquals(change.id, restarted.told().single().id)
        }

    private fun DogRecord.meals(date: LocalDate) = (plan(date) as DayPlan.Calculated).meals

    /** One phone pauses while the other sets another pace. The newest applies as a whole, never a blend of the two. */
    @Test
    fun conflict4_aFoodChangeThatBothPhonesChangeOfflineEndsAsOneOfThem() =
        test { ann, bo ->
            fun mix(change: FoodChange) = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))
            val started = mix(FoodChange.Running("wet", ann.today.minusDays(1), 5))
            ann.fed()
            ann.dogs.addSetting(ann.session, "Test", started)
            val (seen, _) = bo.synced { record, _ -> record.foodMix == started }
            val paused = checkNotNull(seen.pausedChange(ann.today))
            val slower = checkNotNull(ChangeDaysDraft("9").check(seen, ann.today))
            ann.offline()
            bo.offline()
            val first = async { ann.dogs.addSetting(ann.session, "Test", paused) }
            ann.seen { record, _ -> record.foodMix == paused }
            val second = async { bo.dogs.addSetting(bo.session, "Test", slower) }
            bo.seen { record, _ -> record.foodMix == slower }
            bo.online()
            second.await()
            ann.online()
            first.await()
            for (side in listOf(ann, bo)) {
                val (record, _) = side.synced { record, _ -> record.settings.count { it.value is FoodMix } == 4 }
                assertEquals(slower, record.foodMix)
                assertEquals(seen.meals(ann.today), record.meals(ann.today))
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

    private suspend fun bothGive(
        ann: Side,
        bo: Side,
    ): Meal {
        val dinner = ann.dinner(ann.fed())
        ann.give(dinner)
        bo.give(dinner)
        return ann.synced { _, meals -> meals.any { it.entries.size == 2 } }.second.single()
    }

    private suspend fun Side.answer(
        meal: Meal,
        answer: Resolution.Answer,
    ) {
        val question = meal.status as MealStatus.LoggedBySeveral
        meals.answer(session, "Test", meal.key, question.answered(answer, session.uid, clock.instant()))
    }

    @Test
    fun conflict6_aLogThatTheAnswerDidNotCoverBringsTheQuestionBack() =
        test { ann, bo ->
            val meal = bothGive(ann, bo)
            bo.synced { _, meals -> meals.any { it.entries.size == 2 } }
            bo.offline()
            val again =
                async {
                    val late = clock.instant().plusSeconds(1)
                    val shown = ShownMeal(meal, Samples.threeMeals.slots.last(), planned = null)
                    bo.meals.log(bo.session, "Test", meal.key, shown.givenAsPlanned(bo.session.uid, late))
                }
            bo.seen { _, meals -> meals.single().entries.any { it.by == bo.session.uid && it.planned == null } }
            ann.answer(meal, Resolution.Answer.SAME)
            assertTrue(
                ann
                    .synced {
                        _,
                        meals,
                        ->
                        meals.single().resolution != null
                    }.second
                    .single()
                    .status is MealStatus.Logged,
            )
            bo.online()
            again.await()
            for (side in listOf(ann, bo)) {
                val both =
                    side.synced { _, meals ->
                        meals.single().resolution != null && meals.single().entries.any { it.planned == null }
                    }
                assertTrue(both.second.single().status is MealStatus.LoggedBySeveral)
            }
        }

    @Test
    fun anAnswerIsSeenOnTheOtherPhoneAndCanBeTakenBack() =
        test { ann, bo ->
            val meal = bothGive(ann, bo)
            ann.answer(meal, Resolution.Answer.TWICE)
            val answered = bo.synced { _, meals -> meals.any { it.resolution != null } }.second.single()
            assertTrue(answered.status is MealStatus.GivenTwice)
            bo.meals.answer(bo.session, "Test", meal.key, null)
            val open = ann.synced { _, meals -> meals.any { it.resolution == null } }.second.single()
            assertTrue(open.status is MealStatus.LoggedBySeveral)
        }

    @Test
    fun aCorrectionAndANoteOnTheSameLogBothSurvive() =
        test { ann, bo ->
            val dinner = ann.dinner(ann.fed())
            ann.give(dinner)
            val meal = bo.synced { _, meals -> meals.isNotEmpty() }.second.single()
            val entry = meal.entries.single()
            bo.offline()
            val note =
                async { bo.meals.correct(bo.session, "Test", meal.key, entry, entry.copy(eatenPercent = 50)) }
            bo.seen { _, meals ->
                meals
                    .single()
                    .entries
                    .single()
                    .eatenPercent == 50
            }
            val fewer = entry.foods.map { it.copy(grams = 10) }
            ann.meals.correct(ann.session, "Test", meal.key, entry, entry.copy(foods = fewer, doneBy = bo.session.uid))
            bo.online()
            note.await()
            for (side in listOf(ann, bo)) {
                val after =
                    side.synced { _, meals ->
                        meals
                            .single()
                            .entries
                            .single()
                            .run { eatenPercent != null && foods == fewer }
                    }
                val expected = entry.copy(foods = fewer, doneBy = bo.session.uid, eatenPercent = 50)
                assertEquals(
                    expected,
                    after.second
                        .single()
                        .entries
                        .single(),
                )
            }
        }

    @Test
    fun aChangedAmountIsToldAboutOnTheOtherPhoneAndUndoneFromThere() =
        test { ann, bo ->
            val before = bo.fed().plan(bo.today)
            ann.fed()
            ann.dogs.addSetting(ann.session, "Test", Amount.Calculated(-10))
            val changed = bo.synced { record, _ -> record.amount != Amount.Calculated(0) }.first
            val change = changed.recentChanges(bo.today, clock.instant()).filterIsInstance<PlanChange.BySetting>()
            val setting = change.single { it.setting.value is Amount }.setting
            assertEquals(ann.session.uid, setting.updatedBy)
            bo.dogs.change(bo.session, "Test", setting, setting.undone(clock.instant()))
            val undone = ann.synced { record, _ -> record.settings.any { it.deletedAt != null } }.first
            assertEquals(before, undone.plan(ann.today))
            val deleted = undone.settings.single { it.deletedAt != null }
            ann.dogs.change(ann.session, "Test", deleted, deleted.undone(clock.instant()))
            assertEquals(Amount.Calculated(-10), bo.synced { it, _ -> it.amount != Amount.Calculated(0) }.first.amount)
        }

    private suspend fun Side.change(
        record: DogRecord,
        weight: Weight,
    ) = dogs.change(session, "Test", checkNotNull(record.changeWeight(weight)))

    private fun DogRecord.told(side: Side) = recentChanges(side.today, clock.instant())

    private fun DogRecord.byWeight(side: Side) = told(side).filterIsInstance<PlanChange.ByWeight>()

    @Test
    fun aRefusedWeightIsToldAboutOnAPhoneThatWasOfflineAndUndoneFromThere() =
        test { ann, bo ->
            ann.change(ann.fed(), Weight("new", 3_900, clock.instant(), clock.instant()))
            val before = bo.synced { record, _ -> record.weights.size == 2 }.first
            ann.synced { record, _ -> record.weights.size == 2 }
            ann.offline()
            bo.change(before, before.weights.first { it.id == "new" }.decided(false))
            val bos = bo.synced { record, _ -> record.weights.any { it.use == false } }.first
            assertEquals(bo.session.uid, bos.byWeight(bo).first().by)
            ann.online()
            val anns = ann.synced { record, _ -> record.weights.any { it.use == false } }.first
            assertEquals(bos.told(bo), anns.told(ann))
            val change = anns.byWeight(ann).first()
            assertEquals(WeightEvent.REFUSED, change.event)
            assertEquals(3_900, change.usedBefore.grams)
            val plan = before.plan(ann.today) as DayPlan.Calculated
            assertEquals(before.served(plan.foods), change.before)
            ann.dogs.change(ann.session, "Test", checkNotNull(anns.undo(change)))
            val undone = bo.synced { record, _ -> record.weights.none { it.use == false } }.first
            assertEquals(plan.foods, (undone.plan(bo.today) as DayPlan.Calculated).foods)
            assertEquals(ann.session.uid, undone.byWeight(bo).first().by)
        }

    @Test
    fun aTreatLoggedOfflineGivesTheSameGramsOnBothPhonesWhenTheyMeet() =
        test { ann, bo ->
            val before = ann.fed().plan(ann.today) as DayPlan.Calculated
            bo.fed()
            ann.offline()
            val own = Treat("Dry test", 46, TreatFood("dry", 12))
            val logged = async { ann.treat("anns", own) }
            ann.treats { it.size == 1 }
            assertEquals(before, ann.seen { record, _ -> record.foods.size == 2 }.first.plan(ann.today))
            bo.dogs.addSetting(bo.session, "Test", TreatShare(10))
            bo.treat("bos", Treat("Chew", 45))
            ann.online()
            logged.await()

            val seen =
                listOf(ann, bo).map { side ->
                    val plan = side.synced { record, _ -> record.treatShare == TreatShare(10) }.first.plan(side.today)
                    val treats = side.treats { it.size == 2 }
                    plan as DayPlan.Calculated to treats.treatsOf(side.today, side.session.timeZone, plan)
                }
            val (plan, treats) = seen[0]
            assertEquals(plan.meals, seen[1].first.meals)
            assertEquals(treats, seen[1].second)
            assertEquals(91, treats.kcal)
            assertEquals(before.dailyKcal, plan.dailyKcal, 1e-9)
            for ((old, new) in before.foods.zip(plan.foods)) assertEquals(old.grams * 0.9, new.grams.toDouble(), 1.0)
        }

    @Test
    fun aNoToAWaitingWeightIsToldAboutOnBothPhonesAndAskedAgainFromTheOther() =
        test { ann, bo ->
            ann.change(ann.fed(), Weight("low", 3_200, clock.instant(), clock.instant()))
            val asked = bo.synced { record, _ -> record.weightQuestion != null }.first
            val question = checkNotNull(asked.weightQuestion)
            bo.dogs.change(bo.session, "Test", checkNotNull(asked.answer(question, use = false, stored = asked)))
            val anns = ann.synced { record, _ -> record.weights.any { it.use == false } }.first
            val bos = bo.synced { record, _ -> record.weights.any { it.use == false } }.first
            val told = anns.told(ann).filterIsInstance<PlanChange.WeightNotUsed>().single()
            assertEquals(bos.told(bo), anns.told(ann))
            assertEquals(bo.session.uid, told.by)
            assertEquals(question, told.question)
            ann.dogs.change(ann.session, "Test", checkNotNull(anns.undo(told)))
            val again = bo.synced { record, _ -> record.weightQuestion != null }.first
            assertEquals(question, again.weightQuestion)
            val (before, after) = listOf(asked, again).map { it.plan(bo.today) as DayPlan.Calculated }
            assertEquals(before.meals, after.meals)
            assertEquals(emptyList<PlanChange>(), again.told(bo).filterIsInstance<PlanChange.WeightNotUsed>())
        }

    @Test
    fun aYesThatOnlyKeepsTheFoodIsStoredWithoutANotice() =
        test { ann, bo ->
            ann.change(ann.fed(), Weight("new", 4_200, clock.instant(), clock.instant()))
            val before = bo.synced { record, _ -> record.weights.size == 2 }.first
            val told = before.told(bo)
            bo.change(before, before.weights.first { it.id == "first" }.copy(grams = 2_400))
            val after = ann.synced { record, _ -> record.weights.any { it.grams == 2_400 } }.first
            assertEquals(true, after.weights.first { it.id == "new" }.use)
            val change = after.told(ann).single() as PlanChange.ByWeight
            assertEquals((told.single() as PlanChange.ByWeight).usedBefore, change.usedBefore)
            assertEquals(WeightEvent.NEW, change.event)
        }
}
