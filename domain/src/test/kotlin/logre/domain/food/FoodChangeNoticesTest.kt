package logre.domain.food

import logre.domain.born
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.Setting
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.oslo
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodChangeNoticesTest {
    private val monday: LocalDate = born.plusDays(92)
    private val puppy = fedPuppy().let { it.copy(foods = it.foods + food("new", 4_000)) }

    private fun at(
        day: Long,
        hour: Int = 12,
    ): Instant =
        monday
            .plusDays(day)
            .atTime(hour, 0)
            .atZone(oslo)
            .toInstant()

    private fun DogRecord.saves(
        mix: FoodMix?,
        day: Long,
        by: String = "ann",
        hour: Int = 12,
    ) = copy(
        settings =
            settings +
                Setting("$by $day $hour", assertNotNull(mix), at(day, hour), at(day, hour), updatedBy = by),
    )

    private fun DogRecord.starts(
        on: Long,
        savedOn: Long = 0,
        days: Int = 7,
    ) = saves(
        FoodChangeDraft("dry", "new", monday.plusDays(on), "$days").check(this, monday.plusDays(savedOn)),
        savedOn,
    )

    private fun DogRecord.told(
        day: Long,
        hour: Int = 18,
    ) = recentChanges(monday.plusDays(day), at(day, hour))

    @Test
    fun `a change is told about once, and its steps never`() {
        val changing = puppy.starts(on = 0)
        val ids = (0L..9L).flatMap { day -> changing.told(day).map { it.id } }
        assertEquals(1, ids.distinct().size)
        assertTrue((2L..9L).all { changing.told(it).isEmpty() })
        val change = assertIs<PlanChange.BySetting>(changing.told(1).single())
        assertEquals("ann", change.by)
        assertEquals(puppy.foodOn(monday).foods, change.before)
        assertEquals(changing.foodOn(monday.plusDays(1)).foods, change.after)
        val undone = assertNotNull(changing.undo(change, monday.plusDays(1), at(1, 18)))
        val tuesday = monday.plusDays(1)
        assertEquals(
            puppy.foodOn(tuesday),
            changing.copy(settings = changing.settings.replacing(undone)).foodOn(tuesday),
        )
    }

    @Test
    fun `a change that begins later is told about when it is saved, under the same name when it begins`() {
        val later = puppy.starts(on = 5)
        val ahead = assertIs<PlanChange.SharesAhead>(later.told(0).single())
        assertNotNull(later.undo(ahead, monday, at(0, 18)))
        assertEquals(listOf(ahead.id), later.undoable(monday, at(0, 18)).changes.map { it.id })
        assertTrue((2L..12L).all { later.told(it).isEmpty() })
        val tomorrow = puppy.starts(on = 1)
        assertEquals(tomorrow.told(0).single().id, tomorrow.told(1).single().id)
        assertIs<PlanChange.BySetting>(tomorrow.told(1).single())
    }

    @Test
    fun `a pause, another pace and a stop are each told about, by who did it`() {
        val changing = puppy.starts(on = 0)
        val third = monday.plusDays(3)
        val paused = changing.saves(changing.pausedChange(third), 3, "bo")
        assertEquals(listOf("bo"), paused.told(3).map { it.by })
        assertEquals(paused.told(3).map { it.id }, paused.told(4).map { it.id })
        val slower = changing.saves(ChangeDaysDraft("12").check(changing, third), 3, "bo")
        assertEquals(listOf("bo"), slower.told(3).map { it.by })
        val stopped = changing.saves(StopChangeDraft(StopAt.OLD_FOOD).check(changing, third), 3, "bo")
        assertEquals(puppy.foodOn(third), stopped.foodOn(third))
        assertEquals("bo", assertIs<PlanChange.BySetting>(stopped.told(3).single()).by)
    }

    @Test
    fun `of two changes made offline the newest applies whole, and the other stays in the history`() {
        val other = puppy.copy(foods = puppy.foods + food("other", 3_500))
        val byAnn = FoodChangeDraft("dry", "new", monday, "4").check(other, monday)
        val byBo = FoodChangeDraft("wet", "other", monday, "10").check(other, monday)
        val synced = other.saves(byBo, 0, "bo", hour = 11).saves(byAnn, 0, "ann", hour = 10)
        assertEquals(byBo, synced.foodMix)
        assertEquals(
            setOf("dry", "wet", "other"),
            synced
                .foodOn(monday)
                .foods
                ?.map { it.foodId }
                ?.toSet(),
        )
        assertEquals(2, synced.settings.count { it.value == byAnn || it.value == byBo })
        assertTrue(synced.told(0).any { it.by == "bo" })
    }

    @Test
    fun `the same change saved on two phones is told about once, with the first name`() {
        val mix = FoodChangeDraft("dry", "new", monday.plusDays(1), "7").check(puppy, monday)
        val twice = puppy.saves(mix, 0, "ann", hour = 9).saves(mix, 0, "bo", hour = 11)
        val change = assertIs<PlanChange.SharesAhead>(twice.told(0).single())
        assertEquals("ann", change.by)
        assertNull(twice.undo(change, monday, at(0, 18)))
        assertEquals(listOf("ann"), twice.told(1).map { it.by })
    }

    @Test
    fun `what the dog got before several changes is what it got that day, not today's step`() {
        val changing = puppy.starts(on = 0)
        val third = monday.plusDays(3)
        val stopped =
            changing
                .saves(changing.pausedChange(third), 3, "bo", hour = 9)
                .saves(FoodMix(listOf(FoodPart("wet", 100))), 4, "ann", hour = 9)
        val before = stopped.foodsBefore(stopped.told(4), monday.plusDays(4), at(4, 18))
        if (stopped.told(4).size > 1) assertEquals(changing.foodOn(third).foods, before)
        val today = monday.plusDays(4)
        assertTrue(before == null || before != changing.foodOn(today).foods)
    }

    @Test
    fun `the first shares of a dog, and a dog without grams, give no notice about what comes`() {
        val new = puppy.copy(settings = puppy.settings.filterNot { it.value is FoodMix })
        assertEquals(emptyList(), new.saves(puppy.foodMix, 0).told(0))
        val waiting = puppy.starts(on = 5).copy(weights = emptyList())
        assertEquals(emptyList(), waiting.told(0))
    }

    private fun DogRecord.ended(by: String) =
        changeEndedBy(settings.last { it.updatedBy == by })?.let {
            it.fromId to
                it.toId
        }

    @Test
    fun `whatever puts an end to a food change says so, also without knowing about it`() {
        val changing = puppy.starts(on = 0)
        val second = monday.plusDays(1)
        val ended = "dry" to "new"
        val stopped = changing.saves(StopChangeDraft(StopAt.OLD_FOOD).check(changing, second), 1, "bo")
        val byHand = changing.saves(FoodMix(listOf(FoodPart("dry", 60), FoodPart("wet", 40))), 1, "bo")
        val waiting = puppy.starts(on = 5)
        val cancelled = waiting.saves(waiting.cancelledChange(monday), 0, "bo", hour = 13)
        val other = changing.copy(foods = changing.foods + food("other", 3_500))
        val another =
            other.saves(
                FoodChangeDraft("dry", "other", second, "4").check(puppy.copy(foods = other.foods), second),
                1,
                "bo",
            )
        for (dog in listOf(stopped, byHand, cancelled, another)) assertEquals(ended, dog.ended(by = "bo"))
        assertNull(changing.ended(by = "ann"))
        assertNull(changing.saves(changing.pausedChange(second), 1, "bo").ended(by = "bo"))
        assertNull(changing.saves(ChangeDaysDraft("9").check(changing, second), 1, "bo").ended(by = "bo"))
        assertNull(changing.saves(FoodMix(listOf(FoodPart("wet", 100))), 9, "bo").ended(by = "bo"))
    }

    @Test
    fun `a new plan that gives the same food today never says that the food has changed`() {
        val foods = listOf(food("wet", 900, FoodKind.WET), food("dry", 3_800), food("new", 4_000))
        for (parts in listOf(listOf("wet" to 30, "dry" to 70), listOf("dry" to 70, "wet" to 30))) {
            val mix = FoodMix(parts.map { (id, percent) -> FoodPart(id, percent) })
            val dog = puppy.copy(foods = foods).saves(mix, -20)
            val running = dog.saves(FoodChangeDraft("dry", "new", monday, "4").check(dog, monday), 0)
            val second = monday.plusDays(1)
            val waiting = dog.saves(FoodChangeDraft("dry", "new", monday.plusDays(5), "4").check(dog, monday), 0)
            val changed =
                mapOf(
                    running.saves(running.pausedChange(second), 1, "bo") to 1L,
                    running.saves(ChangeDaysDraft("9").check(running, second), 1, "bo") to 1L,
                    waiting.saves(ChangeDaysDraft("9").check(waiting, monday), 0, "bo", hour = 13) to 0L,
                )
            for ((new, day) in changed) {
                val before = new.copy(settings = new.settings.dropLast(1))
                assertEquals(before.foodOn(monday.plusDays(day)), new.foodOn(monday.plusDays(day)))
                assertIs<PlanChange.SharesAhead>(new.told(day).single { it.by == "bo" })
            }
            assertEquals(mix, waiting.cancelledChange(monday))
            assertEquals(mix, dog.toFoodMixDraft(monday).check(dog, monday))
        }
    }

    @Test
    fun `what only changed the coming days is not taken back once that would change today`() {
        val changing = puppy.starts(on = 0, days = 4)
        val second = monday.plusDays(1)
        val slower = changing.saves(ChangeDaysDraft("9").check(changing, second), 1, "bo")
        val ahead = PlanChange.SharesAhead(slower.settings.last())
        assertNotNull(slower.undo(ahead, second, at(1, 18)))
        assertNull(slower.undo(ahead, second.plusDays(1), at(2, 9)))
    }

    @Test
    fun `a food change is brought back only until its next step, and a start can be taken back for two days`() {
        val changing = puppy.starts(on = 0, days = 4)
        val second = monday.plusDays(1)

        fun DogRecord.canUndo(day: Long) = undoable(monday.plusDays(day), at(day, 11)).changes.isNotEmpty()
        val undoneStart = changing.settings.last().copy(deletedAt = at(1, 9), updatedAt = at(1, 9))
        val jumps =
            mapOf(
                "old" to changing.saves(StopChangeDraft(StopAt.OLD_FOOD).check(changing, second), 1, hour = 9),
                "new" to changing.saves(StopChangeDraft(StopAt.NEW_FOOD).check(changing, second), 1, hour = 9),
                "pause" to changing.saves(changing.pausedChange(second), 1, hour = 9),
                "undone start" to changing.copy(settings = changing.settings.dropLast(1) + undoneStart),
            )
        for ((what, dog) in jumps) {
            assertTrue(dog.canUndo(1), what)
            assertFalse(dog.canUndo(2), what)
            assertTrue(dog.told(2, hour = 8).isNotEmpty(), what)
        }
        assertTrue(changing.canUndo(1))
    }
}
