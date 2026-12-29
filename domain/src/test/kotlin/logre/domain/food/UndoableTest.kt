package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.decided
import logre.domain.dog.with
import logre.domain.fedPuppy
import logre.domain.setting
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class UndoableTest {
    private val puppy = fedPuppy()
    private val today: LocalDate = born.plusDays(92)
    private val now = dayOld(92)
    private val hourAgo: Instant = now - Duration.ofHours(1)

    private fun DogRecord.plus(setting: Setting) = copy(settings = settings + setting)

    private fun DogRecord.foods() = served(assertIs<DayPlan.Calculated>(plan(today)).foods)

    private fun DogRecord.undoneOnly(): PlanChange = undoable(today, now).changes.single()

    @Test
    fun `an amount and the shares can be taken back, and brought back, and give the food that is promised`() {
        for (value in listOf(Amount.Calculated(-10), FoodMix(listOf(FoodPart("dry", 50), FoodPart("wet", 50))))) {
            val new = setting(value, hourAgo)
            val changed = puppy.plus(new)
            val change = assertIs<PlanChange.BySetting>(changed.undoneOnly())
            val undone = assertNotNull(changed.undo(change, today, now)).copy(updatedAt = now)
            val taken = puppy.plus(undone)
            assertNotEquals(puppy.foods(), changed.foods())
            assertEquals(puppy.foods(), change.before)
            assertEquals(change.before, taken.foods())
            val back = assertIs<PlanChange.BySetting>(taken.undoable(today, now + Duration.ofHours(1)).changes.single())
            assertEquals(changed.foods(), back.before)
        }
    }

    @Test
    fun `new meals can be taken back until they start`() {
        val saved = assertNotNull(puppy.savedMealSlots).slots
        val meals = MealSlots(listOf(saved[0].copy(percent = 50), saved[1].copy(percent = 20)) + saved.drop(2))
        val record = puppy.plus(setting(meals, hourAgo))
        val change = assertIs<PlanChange.MealsTomorrow>(record.undoneOnly())
        val undone = assertNotNull(record.undo(change, now))
        assertEquals(puppy.savedMealSlots, puppy.plus(undone).savedMealSlots)
        assertEquals(emptyList(), record.undoable(today.plusDays(1), now + Duration.ofHours(24)).changes)
    }

    @Test
    fun `a new or refused weight can be taken back, and a corrected one can't`() {
        val new = weight(3_900, hourAgo)
        val record = puppy.does(new, hourAgo)
        val change = assertIs<PlanChange.ByWeight>(record.undoneOnly())
        assertEquals(puppy.foods(), record.with(assertNotNull(record.undo(change))).foods())
        val logged = record.weights.single { it.id == new.id }
        val refused = record.does(logged.decided(false), now)
        val refusal = refused.undoable(today, now).changes.filterIsInstance<PlanChange.ByWeight>()
        assertEquals(listOf(WeightEvent.REFUSED), refusal.map { it.event })
        val corrected = record.does(logged.copy(grams = 3_800), now)
        assertEquals(emptyList(), corrected.undoable(today, now).changes)
    }

    @Test
    fun `a new weight that changed no amounts can be taken back until somebody touches it`() {
        val late = weight(3_400, dayOld(84), id = "late").copy(createdAt = hourAgo)
        val record = puppy.does(late, hourAgo)
        assertEquals(emptyList(), record.recentChanges(today, now))
        val change = assertIs<PlanChange.ByWeight>(record.undoneOnly())
        val taken = record.with(assertNotNull(record.undo(change)))
        assertEquals(puppy.foods(), taken.foods())
        val logged = record.weights.single { it.id == late.id }
        for (touched in listOf(logged.copy(grams = 3_410), logged.decided(true), logged.decided(false))) {
            val changed = record.does(touched, now).undoable(today, now).changes
            assertEquals(emptyList(), changed.filter { it is PlanChange.ByWeight && it.event == WeightEvent.NEW })
        }
        val restored =
            record
                .does(
                    logged.copy(deleted = true),
                    now,
                ).run { does(weights.last().copy(deleted = false), now) }
        assertEquals(emptyList(), restored.undoable(today, now).changes)
        assertEquals(emptyList(), record.undoable(today, hourAgo + Duration.ofHours(48)).changes)
    }

    @Test
    fun `the only weight can't be taken back`() {
        val unfed = puppy.copy(settings = puppy.settings.filterNot { it.value is FoodMix })
        val first = unfed.copy(weights = emptyList()).does(weight(3_470, hourAgo), hourAgo)
        assertEquals(emptyList(), first.undoable(today, now).changes)
        assertEquals(
            1,
            unfed
                .does(weight(3_600, hourAgo), hourAgo)
                .undoable(today, now)
                .changes.size,
        )
    }

    @Test
    fun `nothing is offered after two days, or when it wouldn't give what it promises`() {
        val less = setting(Amount.Calculated(-10), hourAgo)
        assertEquals(
            1,
            puppy
                .plus(less)
                .undoable(today, hourAgo + Duration.ofHours(47))
                .changes.size,
        )
        assertEquals(
            0,
            puppy
                .plus(less)
                .undoable(today, hourAgo + Duration.ofHours(48))
                .changes.size,
        )
        val again = setting(Amount.Calculated(-10), now)
        val twice = puppy.plus(less).plus(again.copy(id = "again"))
        assertEquals(emptyList(), twice.undoable(today, now).changes)
    }

    @Test
    fun `weights and foods that were deleted stay where they were for two days`() {
        val weight = puppy.weights.first()
        val dry = puppy.foods.first()
        val record =
            puppy.copy(
                weights = puppy.weights - weight + weight.copy(deleted = true, changedAt = hourAgo),
                foods = puppy.foods - dry + dry.copy(deleted = true, updatedAt = hourAgo),
            )
        assertEquals(setOf(weight.id, dry.id), record.undoable(today, hourAgo + Duration.ofHours(47)).deletedIds)
        assertEquals(emptySet(), record.undoable(today, hourAgo + Duration.ofHours(48)).deletedIds)
        assertEquals(emptySet(), puppy.undoable(today, now).deletedIds)
    }
}
