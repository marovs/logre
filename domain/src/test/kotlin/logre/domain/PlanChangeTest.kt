package logre.domain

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
        val new = weight(3_900, hourAgo)
        val record = puppy.plus(new)
        val change = assertIs<PlanChange.ByWeight>(record.changes().single())
        assertTrue(change.isNew)
        assertEquals(puppy.foodsOf(), change.before)
        assertEquals(record.foodsOf(), change.after)
        assertNotEquals(change.before, change.after)
        val undone = record.copy(weights = record.weights.map { if (it == new) it.copy(deleted = true) else it })
        assertEquals(change.before, undone.foodsOf())
    }

    @Test
    fun `a weight that is held, or gives the same grams, is not a change`() {
        assertEquals(emptyList(), puppy.changes())
        assertEquals(emptyList(), puppy.plus(weight(3_300, hourAgo)).changes())
        assertEquals(emptyList(), puppy.plus(weight(3_470, hourAgo)).changes())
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
        val record = puppy.plus(setting(Amount.Calculated(-10), hourAgo)).plus(weight(3_900, hourAgo))
        assertEquals(2, record.changes().size)
    }

    @Test
    fun `what the dog got before several changes is what it really got`() {
        val record =
            puppy
                .plus(setting(Amount.Calculated(-10), hourAgo))
                .plus(weight(3_900, hourAgo + Duration.ofMinutes(5)))
        val changes = record.changes()
        assertTrue(changes.filterIsInstance<PlanChange.BySetting>().single().before != puppy.foodsOf())
        assertEquals(puppy.foodsOf(), record.foodsBefore(changes, today))
        assertNull(record.foodsBefore(changes.take(1), today))
    }

    @Test
    fun `undone settings and deleted weights are put back when looking at what it was before`() {
        val old = setting(Amount.Calculated(-10), dayOld(70))
        val before = puppy.plus(old).plus(weight(3_900, dayOld(91)))
        val after =
            before.copy(
                settings =
                    before.settings.map {
                        if (it.id ==
                            old.id
                        ) {
                            old.copy(deletedAt = hourAgo, updatedAt = hourAgo)
                        } else {
                            it
                        }
                    },
                weights =
                    before.weights.map {
                        if (it.grams ==
                            3_900
                        ) {
                            it.copy(deleted = true, changedAt = hourAgo)
                        } else {
                            it
                        }
                    },
            )
        assertEquals(before.foodsOf(), after.foodsBefore(after.changes(), today))
    }

    @Test
    fun `nothing is claimed about before when a weight or a food has been corrected since`() {
        val less = puppy.plus(setting(Amount.Calculated(-10), hourAgo))
        val corrected = less.copy(weights = less.weights.map { it.copy(grams = 3_900, changedAt = hourAgo) })
        val other = less.plus(weight(3_900, hourAgo))
        assertNull(corrected.plus(setting(TreatShare(5), hourAgo)).run { foodsBefore(changes(), today) })
        val food = other.copy(foods = other.foods.map { it.copy(updatedAt = hourAgo) })
        assertNull(food.foodsBefore(food.changes(), today))
    }

    @Test
    fun `a yes that only keeps the food as it was is no change`() {
        val first = weight(3_400, dayOld(70), use = true)
        val kept = weight(3_900, dayOld(84))
        val record = puppy.copy(weights = listOf(first, kept))
        val change = assertNotNull(record.changeWeight(first.copy(grams = 2_000, changedAt = hourAgo)))
        val confirmed = assertNotNull(change.confirm).decided(true).copy(changedAt = hourAgo, decidedAt = hourAgo)
        val corrected = record.copy(weights = listOf(change.after, confirmed))
        assertEquals(record.foodsOf(), corrected.foodsOf())
        assertEquals(emptyList(), corrected.changes())
    }

    @Test
    fun `restoring a weight with an old yes is a change, also together with another weight`() {
        val first = weight(3_700, dayOld(70), use = true)
        val approved = weight(3_900, dayOld(84), use = true).copy(decidedAt = dayOld(84), changedAt = hourAgo)
        val restored = puppy.copy(weights = listOf(first, approved))
        assertEquals(1, restored.changes().size)
        val other = weight(3_000, dayOld(60)).copy(changedAt = hourAgo)
        assertEquals(
            1,
            restored
                .plus(other)
                .changes()
                .filter { it.id.startsWith(approved.id) }
                .size,
        )
    }

    @Test
    fun `a yes to a refused weight is a change`() {
        val first = weight(3_700, dayOld(70), use = true)
        val yes = weight(3_900, dayOld(84), use = true).copy(decidedAt = hourAgo, changedAt = hourAgo)
        assertEquals(1, puppy.copy(weights = listOf(first, yes)).changes().size)
    }

    @Test
    fun `a yes to a weight that was waiting is a change`() {
        val lower = weight(3_300, dayOld(90)).decided(true).copy(changedAt = hourAgo)
        assertEquals(1, puppy.plus(lower).changes().size)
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
