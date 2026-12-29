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
        assertEquals(puppy.foodOn(monday), changing.copy(settings = changing.settings.replacing(undone)).foodOn(monday))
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
}
