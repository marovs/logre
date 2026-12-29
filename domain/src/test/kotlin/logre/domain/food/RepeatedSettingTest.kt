package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.setting
import logre.domain.threeMeals
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepeatedSettingTest {
    private val today: LocalDate = born.plusDays(92)
    private val now = dayOld(92)
    private val puppy = fedPuppy()

    private fun hoursAgo(hours: Long): Instant = now - Duration.ofHours(hours)

    private fun DogRecord.saves(
        value: SettingValue,
        hours: Long,
        by: String,
    ) = copy(settings = settings + setting(value, hoursAgo(hours)).copy(updatedBy = by))

    private fun DogRecord.toggles(
        value: SettingValue,
        saved: Long,
        hours: Long,
        by: String,
    ): DogRecord {
        val old = settings.single { it.value == value && it.createdAt == hoursAgo(saved) }
        return copy(
            settings =
                settings.replacing(
                    old.undone(hoursAgo(hours)).copy(updatedAt = hoursAgo(hours), updatedBy = by),
                ),
        )
    }

    private fun DogRecord.food() = foodOn(today).foods

    private fun DogRecord.told() = recentChanges(today, now)

    private fun DogRecord.only() = assertIs<PlanChange.BySetting>(told().single())

    private fun DogRecord.line() = foodsBefore(told(), today, now)

    private val less = Amount.Calculated(-10)

    /** Every kind that decides the food, with a value that gives this puppy other amounts. */
    private val values =
        listOf(
            AdultWeight(9_000, 10_000),
            LifeStage.Adult(8_000, Activity.LOW),
            less,
            Amount.Pinned(400),
            FoodMix(listOf(FoodPart("dry", 100))),
            TreatShare(10),
        )

    @Test
    fun `saving the same again keeps the notice, with the name and the food of the change that counted`() {
        for (value in values) {
            for (second in listOf("ann", "bo")) {
                val once = puppy.saves(value, 5, "ann")
                val twice = once.saves(value, 2, second)
                assertNotEquals(puppy.food(), once.food())
                assertEquals(once.food(), twice.food())
                val change = twice.only()
                assertEquals(once.only().id, change.id)
                assertEquals("ann", change.by)
                assertEquals(puppy.food(), change.before)
                assertEquals(once.food(), change.after)
                assertTrue(once.only().isFoodChanged && change.isFoodChanged)
                assertNotNull(once.undo(once.only(), today, now))
                assertNull(twice.undo(change, today, now))
                assertNull(twice.undo(once.only(), today, now))
            }
        }
    }

    @Test
    fun `saving what was in force already is no change`() {
        for (value in values) {
            val old = puppy.saves(value, 100, "ann")
            assertEquals(emptyList(), old.told())
            assertEquals(emptyList(), old.saves(value, 2, "bo").told())
        }
    }

    @Test
    fun `another value that gives the same food doesn't hide the notice either`() {
        val change = puppy.saves(AdultWeight(9_000, 10_000), 5, "ann").saves(AdultWeight(8_900, 10_100), 2, "bo").only()
        assertEquals("ann", change.by)
        assertEquals(puppy.food(), change.before)
    }

    @Test
    fun `a value that was changed and changed back is told about once, by who changed it back`() {
        for (value in values) {
            val old = puppy.settings.lastOrNull { it.value.kind == value.kind }?.value
            val back = old ?: if (value is TreatShare) TreatShare(0) else Amount.Calculated(0)
            val there = puppy.saves(value, 9, "ann")
            val home = there.saves(back, 6, "bo")
            assertEquals("bo", home.only().by)
            assertEquals(there.food(), home.only().before)
            val again = home.saves(value, 3, "ann")
            assertEquals(there.food(), again.food())
            assertEquals(listOf(hoursAgo(3)), again.told().map { it.at })
            assertEquals(puppy.food(), again.only().before)
        }
    }

    @Test
    fun `a setting that was taken back and restored is told about with the food from before it was restored`() {
        for (value in values) {
            val undone = puppy.saves(value, 9, "ann").toggles(value, saved = 9, hours = 6, by = "bo")
            assertEquals("bo", undone.only().by)
            assertEquals(puppy.food(), undone.only().after)
            val restored = undone.toggles(value, saved = 9, hours = 3, by = "ann")
            assertEquals("ann", restored.only().by)
            assertEquals(puppy.food(), restored.only().before)
            assertNotNull(restored.undo(restored.only(), today, now))
        }
    }

    @Test
    fun `when the first of two equal settings is taken back, the second still tells about the food`() {
        val both = puppy.saves(less, 9, "ann").saves(less, 6, "bo")
        val left = both.toggles(less, saved = 9, hours = 3, by = "ann")
        assertEquals(both.food(), left.food())
        assertEquals("bo", left.only().by)
        assertEquals(puppy.food(), left.only().before)
    }

    @Test
    fun `two kinds changed at the same time are both told about, also when both are saved again`() {
        val both = puppy.saves(less, 5, "ann").saves(TreatShare(10), 5, "ann")
        val again = both.saves(less, 2, "bo").saves(TreatShare(10), 2, "bo")
        for (record in listOf(both, again)) {
            assertEquals(listOf("ann", "ann"), record.told().map { it.by })
            if (record ==
                again
            ) {
                assertEquals(setOf(puppy.food()), record.told().map { (it as PlanChange.BySetting).before }.toSet())
            }
            assertEquals(puppy.food(), record.line())
        }
    }

    @Test
    fun `keeping the adult weight after a new weight leaves both notices`() {
        val range = AdultWeight(9_000, 10_000)
        val weighed = puppy.saves(range, 9, "ann").does(weight(3_900, hoursAgo(5)), hoursAgo(5))
        val kept = weighed.saves(range, 2, "bo")
        assertEquals(weighed.told().map { it.id }, kept.told().map { it.id })
        assertEquals(listOf("ann", "ann"), kept.told().map { it.by })
        val change = kept.told().filterIsInstance<PlanChange.BySetting>().single()
        assertEquals(puppy.food(), change.before)
        assertEquals(kept.food(), change.after)
        assertEquals(puppy.food(), kept.line())
    }

    @Test
    fun `an amount fixed at what a new weight just gave doesn't hide the weight`() {
        val weighed = puppy.does(weight(3_900, hoursAgo(5)), hoursAgo(5))
        val kcal = assertIs<DayPlan.Calculated>(weighed.plan(today)).dailyKcal.roundToInt()
        val pinned = weighed.saves(Amount.Pinned(kcal), 2, "bo")
        assertEquals(weighed.food(), pinned.food())
        val change = assertIs<PlanChange.ByWeight>(pinned.told().single())
        assertEquals("ann", change.by)
        assertEquals(puppy.food(), change.before)
        assertNull(pinned.undo(change))
    }

    @Test
    fun `an amount fixed at what another setting just gave doesn't hide that setting`() {
        val ranged = puppy.saves(AdultWeight(9_000, 10_000), 5, "ann")
        val kcal = assertIs<DayPlan.Calculated>(ranged.plan(today)).dailyKcal.roundToInt()
        val pinned = ranged.saves(Amount.Pinned(kcal), 2, "bo")
        assertEquals(ranged.food(), pinned.food())
        assertEquals("ann", pinned.only().by)
        assertEquals(puppy.food(), pinned.only().before)
        assertNull(pinned.undo(pinned.only(), today, now))
    }

    @Test
    fun `a value that was replaced isn't told about, but the line says what the dog got before it`() {
        val twice = puppy.saves(less, 5, "ann").saves(Amount.Calculated(-20), 2, "bo")
        assertEquals("bo", twice.only().by)
        assertEquals(puppy.food(), twice.line())
    }

    @Test
    fun `getting the plan going again is told about, but not the first settings of a new dog`() {
        val stopped = puppy.saves(FoodMix(listOf(FoodPart("gone", 100))), 5, "ann")
        val going = stopped.saves(FoodMix(listOf(FoodPart("dry", 100))), 2, "bo")
        assertEquals("bo", going.only().by)
        assertNull(going.only().before)
        assertNull(going.undo(going.only(), today, now))
        assertEquals(puppy.food(), going.line())
        val new = puppy.copy(settings = puppy.settings.map { setting(it.value, hoursAgo(5)) })
        assertNotNull(new.food())
        assertEquals(emptyList(), new.told())
    }

    @Test
    fun `when it isn't stored what the food was, the notice says so`() {
        val low = AdultWeight(3_000, 3_300)
        val ranged = puppy.saves(low, 5, "ann")
        assertNull(ranged.food())
        val deleted = ranged.does(ranged.weights.single().copy(deleted = true), hoursAgo(2), by = "bo")
        val change = assertIs<PlanChange.SettingChanged>(deleted.told().single())
        assertEquals(low, change.setting.value)
        assertEquals("ann", change.by)
        assertNull(deleted.line())
    }

    private val twoMeals = MealSlots(threeMeals.slots.take(2).map { it.copy(percent = 50) })

    @Test
    fun `new meals saved twice are announced with the first name, and undone only while that gives the old meals`() {
        val once = puppy.saves(twoMeals, 3, "ann")
        val first = assertIs<PlanChange.MealsTomorrow>(once.told().single())
        assertEquals("ann", first.by)
        assertNotNull(once.undo(first, now))
        val twice = once.saves(twoMeals, 1, "bo")
        val change = assertIs<PlanChange.MealsTomorrow>(twice.told().single())
        assertEquals("ann", change.by)
        assertNull(twice.undo(change, now))
        assertTrue(puppy.saves(threeMeals, 1, "bo").told().isEmpty())
    }

    private fun DogRecord.kcal() = assertIs<DayPlan.Calculated>(plan(today)).dailyKcal.roundToInt()

    private fun DogRecord.edits(
        id: String,
        hours: Long,
        change: (Food) -> Food,
    ) = copy(
        foods =
            foods.map {
                if (it.id ==
                    id
                ) {
                    change(it).copy(updatedAt = hoursAgo(hours), updatedBy = "bo")
                } else {
                    it
                }
            },
    )

    @Test
    fun `nothing is told about when an amount was fixed at what the dog got all along`() {
        val fixed = Amount.Pinned(puppy.kcal())
        val once = puppy.saves(fixed, 9, "ann")
        val deleted = once.does(once.weights.single().copy(deleted = true), hoursAgo(6))
        val twice = deleted.saves(fixed, 2, "bo")
        for (record in listOf(once, deleted, twice)) {
            assertEquals(puppy.food(), record.food())
            assertEquals(emptyList(), record.told())
        }
    }

    @Test
    fun `an amount fixed twice at what the dog got before isn't told about when only the mix was away for a while`() {
        val fixed = Amount.Pinned(puppy.kcal())
        val away = puppy.saves(fixed, 9, "ann").saves(FoodMix(listOf(FoodPart("dry", 100))), 8, "bo")
        val back = away.saves(puppy.foodMix!!, 7, "bo")
        val record = back.does(back.weights.single().copy(deleted = true), hoursAgo(6)).saves(fixed, 2, "bo")
        assertEquals(puppy.food(), record.food())
        val told = record.told().filterIsInstance<PlanChange.BySetting>()
        assertTrue(told.none { it.before == record.food() }, "$told")
    }

    @Test
    fun `changing a food that isn't in the mix hides nothing`() {
        val start = puppy.copy(foods = puppy.foods + food("other", 3_000))
        val weighed = start.does(weight(4_200, hoursAgo(9)), hoursAgo(9))
        val edits =
            listOf<
                (
                    Food,
                ) -> Food,
            >({ it.copy(name = "New") }, { it.copy(kcalPerKg = 3_100) }, { it.copy(deleted = true) })
        for (edit in edits) {
            val pinned = weighed.edits("other", 6, edit).saves(Amount.Pinned(weighed.kcal()), 2, "bo")
            assertEquals(weighed.food(), pinned.food())
            val change = assertIs<PlanChange.ByWeight>(pinned.told().single())
            assertEquals(start.food(), change.before)
        }
    }

    @Test
    fun `the line is left out when a food in the mix was corrected before the first change it could start from`() {
        val corrected = puppy.edits("dry", 9) { it.copy(kcalPerKg = 3_600) }
        val later = corrected.saves(TreatShare(10), 5, "ann").saves(less, 2, "bo")
        assertEquals(3, later.told().size)
        assertNull(later.line())
        assertEquals(corrected.food(), later.foodsBefore(later.told().take(2), today, now))
    }

    @Test
    fun `a repeated setting says nothing about the food before when that isn't stored`() {
        val range = AdultWeight(9_000, 10_000)
        val ranged = puppy.saves(range, 9, "ann")
        val corrected = ranged.does(ranged.weights.single().copy(grams = 3_900), hoursAgo(5))
        val kept = corrected.saves(range, 2, "bo")
        val change = kept.told().single { it.at == hoursAgo(9) }
        assertIs<PlanChange.SettingChanged>(change)
        assertEquals("ann", change.by)
    }
}
