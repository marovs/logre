package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.dog.with
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.meal.served
import logre.domain.setting
import logre.domain.threeMeals
import logre.domain.weighing
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanChangeTest {
    private val puppy = fedPuppy()
    private val today: LocalDate = born.plusDays(92)
    private val now = dayOld(92)
    private val hourAgo: Instant = now - Duration.ofHours(1)

    private fun DogRecord.foodsOf() = served(assertIs<DayPlan.Calculated>(plan(today)).foods)

    private fun DogRecord.plus(setting: Setting) = copy(settings = settings + setting)

    private fun DogRecord.plus(weight: Weight) = copy(weights = weights + weight)

    private fun DogRecord.changes(at: Instant = now) = recentChanges(today, at)

    @Test
    fun `a new weight that changed the grams is told about, and undoing it gives the old grams`() {
        val record = puppy.does(weight(3_900, hourAgo), hourAgo)
        val change = assertIs<PlanChange.ByWeight>(record.changes().single())
        assertEquals(WeightEvent.NEW, change.event)
        assertEquals(puppy.foodsOf(), change.before)
        assertEquals(record.foodsOf(), change.after)
        assertNotEquals(change.before, change.after)
        assertEquals(change.before, record.with(assertNotNull(record.undo(change))).foodsOf())
    }

    @Test
    fun `a weight that is held, or gives the same grams, is not a change`() {
        assertEquals(emptyList(), puppy.changes())
        assertEquals(emptyList(), puppy.does(weight(3_300, hourAgo), hourAgo).changes())
        assertEquals(emptyList(), puppy.does(weight(3_470, hourAgo), hourAgo).changes())
    }

    @Test
    fun `a setting is told about for two days, with who made it`() {
        val less = setting(Amount.Calculated(-10), hourAgo).copy(updatedBy = "bo")
        val record = puppy.plus(less)
        val change = assertIs<PlanChange.BySetting>(record.changes().single())
        assertEquals("bo", change.by)
        assertEquals(puppy.foodsOf(), change.before)
        assertEquals(1, record.changes(hourAgo + Duration.ofHours(47)).size)
        assertEquals(0, record.changes(hourAgo + Duration.ofHours(48)).size)
    }

    @Test
    fun `an undone setting is told about too, and can be brought back`() {
        val less = setting(Amount.Calculated(-10), dayOld(70), deletedAt = hourAgo)
        val change = assertIs<PlanChange.BySetting>(puppy.plus(less).changes().single())
        assertEquals(puppy.foodsOf(), change.after)
        assertEquals(puppy.plus(less.undone(now)).foodsOf(), change.before)
        assertNull(change.setting.undone(now).deletedAt)
    }

    @Test
    fun `the first food and the first weight change nothing that was there`() {
        val new = puppy.copy(settings = puppy.settings.map { it.copy(effectiveFrom = hourAgo, updatedAt = hourAgo) })
        assertEquals(emptyList(), new.changes())
    }

    @Test
    fun `only the change that counts is told about`() {
        val record =
            puppy
                .plus(setting(Amount.Calculated(-10), hourAgo - Duration.ofHours(2)))
                .plus(setting(Amount.Calculated(-20), hourAgo))
        val change = assertIs<PlanChange.BySetting>(record.changes().single())
        assertEquals(Amount.Calculated(-20), change.setting.value)
    }

    @Test
    fun `two changes at once are told about one by one`() {
        val record = puppy.plus(setting(Amount.Calculated(-10), hourAgo)).does(weight(3_900, hourAgo), hourAgo)
        assertEquals(2, record.changes().size)
    }

    @Test
    fun `what the dog got before several changes is what it really got`() {
        val record =
            puppy
                .plus(setting(Amount.Calculated(-10), hourAgo))
                .does(weight(3_900, hourAgo), hourAgo + Duration.ofMinutes(5))
        val changes = record.changes()
        assertTrue(changes.filterIsInstance<PlanChange.BySetting>().single().before != puppy.foodsOf())
        assertEquals(puppy.foodsOf(), record.foodsBefore(changes, today, now))
        assertNull(record.foodsBefore(changes.take(1), today, now))
    }

    @Test
    fun `undone settings and deleted weights are put back when looking at what it was before`() {
        val old = setting(Amount.Calculated(-10), dayOld(70))
        val before = puppy.plus(old).plus(weight(3_900, dayOld(88), id = "new"))
        val undone = before.settings.map { if (it == old) it.copy(deletedAt = hourAgo, updatedAt = hourAgo) else it }
        val after = before.copy(settings = undone).does(before.weighing("new").copy(deleted = true), hourAgo)
        assertEquals(2, after.changes().size)
        assertEquals(before.foodsOf(), after.foodsBefore(after.changes(), today, now))
    }

    @Test
    fun `nothing is claimed about before when a food was corrected or nobody noted what was in use`() {
        val two = puppy.plus(setting(Amount.Calculated(-10), hourAgo)).does(weight(3_900, hourAgo), hourAgo)
        assertNotNull(two.foodsBefore(two.changes(), today, now))
        val food = two.copy(foods = two.foods.map { it.copy(updatedAt = hourAgo) })
        assertNull(food.foodsBefore(food.changes(), today, now))
        val unknown = two.plus(weight(3_000, dayOld(60)).copy(changedAt = hourAgo))
        assertNull(unknown.foodsBefore(unknown.changes(), today, now))
    }

    @Test
    fun `nothing is claimed about before when an old weight and the adult weight have both changed`() {
        val range = puppy.plus(setting(AdultWeight(8_000, 9_000), hourAgo - Duration.ofHours(1)))
        val corrected = range.does(range.weights.single().copy(grams = 3_900), hourAgo)
        assertEquals(2, corrected.changes().size)
        assertNull(corrected.foodsBefore(corrected.changes(), today, now))
        val logged = range.does(weight(3_900, hourAgo), hourAgo)
        assertEquals(puppy.foodsOf(), logged.foodsBefore(logged.changes(), today, now))
    }

    @Test
    fun `a change that stops the plan still says what it was`() {
        val record = puppy.plus(setting(FoodMix(listOf(FoodPart("gone", 100))), hourAgo))
        val change = assertIs<PlanChange.BySetting>(record.changes().single())
        assertNull(change.after)
        assertEquals(puppy.foodsOf(), change.before)
    }

    @Test
    fun `new meals are announced the day before they start`() {
        val two = MealSlots(threeMeals.slots.take(2).map { it.copy(percent = 50) })
        val record = puppy.plus(setting(two, hourAgo))
        assertEquals(two, assertIs<PlanChange.MealsTomorrow>(record.changes().single()).meals)
        assertEquals(emptyList(), record.recentChanges(today.plusDays(1), now + Duration.ofHours(20)))
    }

    @Test
    fun `a corrected food is mentioned only while it is used`() {
        fun corrected(id: String) =
            puppy.copy(
                foods =
                    (puppy.foods + food("other", 3_000)).map { if (it.id == id) it.copy(updatedAt = hourAgo) else it },
            )
        assertEquals("dry", assertIs<PlanChange.FoodCorrected>(corrected("dry").changes().single()).food.id)
        assertEquals(emptyList(), corrected("other").changes())
    }
}
