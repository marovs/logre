package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.UsedBefore
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.fedPuppy
import logre.domain.setting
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

class WeightNoticeTest {
    private val today: LocalDate = born.plusDays(92)
    private val now = dayOld(92)

    private fun hoursAgo(hours: Long): Instant = now - Duration.ofHours(hours)

    private fun puppy(vararg weights: Weight) = fedPuppy().copy(weights = weights.toList())

    /** The weight of 3.9 kg decides the food, and 3.7 kg came before it. */
    private val used = puppy(weight(3_700, dayOld(84), id = "a"), weight(3_900, dayOld(90), id = "b"))

    private fun DogRecord.grams() = assertIs<DayPlan.Calculated>(plan(today)).foods.map { it.grams }

    private fun List<ServedFood>?.grams() = this?.map { it.grams }

    private fun DogRecord.told(at: Instant = now) = recentChanges(today, at)

    private fun DogRecord.only() = assertIs<PlanChange.ByWeight>(told().single())

    private fun assertTold(
        before: DogRecord,
        after: DogRecord,
        event: WeightEvent,
    ): PlanChange.ByWeight {
        assertNotEquals(before.grams(), after.grams())
        val change = after.only()
        assertEquals(event, change.event)
        assertEquals("ann", change.by)
        assertEquals(before.grams(), change.before.grams())
        assertEquals(after.grams(), change.after.grams())
        return change
    }

    private fun assertUndone(
        before: DogRecord,
        after: DogRecord,
    ) {
        val undone = after.with(assertNotNull(after.undo(after.only())).stored("bo", now))
        assertEquals(before.grams(), undone.grams())
        assertEquals(before.review?.inUse?.id, undone.review?.inUse?.id)
    }

    @Test
    fun `a refused weight is told about with old and new grams, and can be undone`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(1))
        assertEquals(listOf(96, 174), used.grams())
        assertEquals(listOf(94, 170), refused.grams())
        assertTold(used, refused, WeightEvent.REFUSED)
        assertUndone(used, refused)
    }

    @Test
    fun `a corrected weight is told about with old and new grams, but can't be undone`() {
        val corrected = used.does(used.weighing("b").copy(grams = 3_600), hoursAgo(1))
        assertEquals(listOf(94, 170), corrected.grams())
        val change = assertTold(used, corrected, WeightEvent.CORRECTED_OR_RESTORED)
        assertNull(corrected.undo(change))
    }

    @Test
    fun `a deleted weight is told about, and so is restoring it`() {
        val deleted = used.does(used.weighing("b").copy(deleted = true), hoursAgo(2))
        assertTold(used, deleted, WeightEvent.DELETED)
        assertUndone(used, deleted)
        val restored = deleted.does(deleted.weighing("b").copy(deleted = false), hoursAgo(1))
        assertEquals(used.grams(), restored.grams())
        val change = restored.only()
        assertEquals(WeightEvent.CORRECTED_OR_RESTORED, change.event)
        assertEquals(deleted.grams(), change.before.grams())
    }

    @Test
    fun `case 1, no to a weight that waits changes no food, and says that it isn't used`() {
        val waiting = puppy(weight(3_700, dayOld(84), id = "a"), weight(3_300, dayOld(90), id = "b"))
        val refused = waiting.does(waiting.weighing("b").decided(false), hoursAgo(1))
        assertEquals(waiting.grams(), refused.grams())
        assertIs<PlanChange.WeightNotUsed>(refused.told().single())
    }

    @Test
    fun `case 2, no after a yes is told about, and undoing it gives the yes back`() {
        val waiting = puppy(weight(3_700, dayOld(84), id = "a"), weight(3_300, dayOld(90), id = "b"))
        val yes = waiting.does(waiting.weighing("b").decided(true), hoursAgo(72))
        val no = yes.does(yes.weighing("b").decided(false), hoursAgo(1))
        assertEquals(listOf(89, 162), yes.grams())
        assertTold(yes, no, WeightEvent.REFUSED)
        assertUndone(yes, no)
    }

    private val old = puppy(weight(3_400, dayOld(70), id = "a"), weight(3_900, dayOld(84), id = "b"))
    private val kept = old.does(old.weighing("a").copy(grams = 2_000), hoursAgo(3))

    @Test
    fun `case 3, no to a weight that the app kept in use is told about and can be undone`() {
        assertEquals(true, kept.weighing("b").use)
        assertEquals(old.grams(), kept.grams())
        assertEquals(emptyList(), kept.told())
        val refused = kept.does(kept.weighing("b").decided(false), hoursAgo(1))
        assertEquals(listOf(68, 124), refused.grams())
        assertTold(kept, refused, WeightEvent.REFUSED)
        assertUndone(kept, refused)
    }

    @Test
    fun `a yes that keeps the food is no change, also when the other weight is corrected once more`() {
        val again = kept.does(kept.weighing("a").copy(grams = 2_100), hoursAgo(1))
        assertEquals(old.grams(), again.grams())
        assertEquals(emptyList(), again.told())
    }

    @Test
    fun `case 4, correcting an old weight changes nothing`() {
        val history = puppy(weight(3_800, dayOld(84), id = "a"), weight(4_100, dayOld(90), id = "b"))
        val corrected = history.does(history.weighing("a").copy(grams = 3_900), hoursAgo(1))
        assertEquals(history.grams(), corrected.grams())
        assertEquals(emptyList(), corrected.told())
    }

    @Test
    fun `case 5, correcting a typo that kept a newer weight out is told about`() {
        val typo = puppy(weight(4_500, dayOld(84), id = "a"), weight(4_100, dayOld(90), id = "b"))
        val corrected = typo.does(typo.weighing("a").copy(grams = 3_900), hoursAgo(1))
        assertEquals(listOf(101, 183), typo.grams())
        assertEquals(listOf(98, 178), corrected.grams())
        assertTold(typo, corrected, WeightEvent.CORRECTED_OR_RESTORED)
    }

    @Test
    fun `a later change that moves nothing leaves the first notice as it was`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(3))
        val moved = refused.weighing("b").copy(measuredAt = dayOld(89))
        val later = refused.does(moved, hoursAgo(1), by = "bo")
        assertEquals("bo", later.weighing("b").changedBy)
        val change = later.only()
        assertEquals(refused.only().id, change.id)
        assertEquals("ann", change.by)
        assertEquals(WeightEvent.REFUSED, change.event)
        assertEquals(used.grams(), change.before.grams())
        assertNull(later.undo(change))
    }

    @Test
    fun `two changes of one weight that both move the food are both told about, by whoever made them`() {
        val first = used.does(used.weighing("b").copy(grams = 3_600), hoursAgo(3))
        val second = first.does(first.weighing("b").copy(grams = 3_800), hoursAgo(1), by = "bo")
        val (newest, oldest) = second.told().map { assertIs<PlanChange.ByWeight>(it) }
        assertEquals(listOf("bo", "ann"), listOf(newest.by, oldest.by))
        assertEquals(first.grams(), newest.before.grams())
        assertEquals(used.grams(), oldest.before.grams())
        assertEquals(used.grams(), second.foodsBefore(second.told(), today, now).grams())
    }

    @Test
    fun `two weights logged within two days are both told about`() {
        val start = puppy(weight(3_700, dayOld(84), id = "a"))
        val first = start.does(weight(3_900, hoursAgo(30), id = "b"), hoursAgo(30))
        val second = first.does(weight(4_000, hoursAgo(1), id = "c"), hoursAgo(1), by = "bo")
        val told = second.told().map { assertIs<PlanChange.ByWeight>(it) }
        assertEquals(listOf(first.grams(), start.grams()), told.map { it.before.grams() })
        assertEquals(listOf("bo", "ann"), told.map { it.by })
    }

    @Test
    fun `a notice lasts for two days, and older ones are not carried along`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(1))
        assertEquals(1, refused.told(hoursAgo(1) + Duration.ofHours(47)).size)
        assertEquals(0, refused.told(hoursAgo(1) + Duration.ofHours(48)).size)
        val later = refused.does(refused.weighing("b").decided(true), hoursAgo(1) + Duration.ofHours(49), by = "bo")
        assertEquals(listOf("bo"), later.weighing("b").usedBefore?.map { it.by })
        val often = (1L..8L).fold(used) { all, n -> all.does(all.weighing("b").decided(n % 2 == 0L), hoursAgo(9 - n)) }
        assertEquals(5, often.weighing("b").usedBefore?.size)
    }

    @Test
    fun `undo is offered after a newer weight only when it puts back the weight that was used`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(3))

        fun undoAfter(grams: Int): WeightChange? {
            val newer = refused.does(weight(grams, hoursAgo(1), id = "c"), hoursAgo(1), by = "bo")
            val change = newer.told().filterIsInstance<PlanChange.ByWeight>().single { it.weight.id == "b" }
            return newer.undo(change)?.also { assertEquals(used.grams(), newer.with(it).grams()) }
        }
        assertNotNull(undoAfter(3_750))
        assertNull(undoAfter(4_000))
    }

    @Test
    fun `a setting in between is not blamed on the weight`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(3))
        val less = refused.copy(settings = refused.settings + setting(Amount.Calculated(-10), hoursAgo(1)))
        val usedNow = used.copy(settings = less.settings)
        val change = less.told().filterIsInstance<PlanChange.ByWeight>().single()
        assertEquals(usedNow.grams(), change.before.grams())
        assertEquals(used.grams(), less.foodsBefore(less.told(), today, now).grams())
        assertEquals(usedNow.grams(), less.with(assertNotNull(less.undo(change))).grams())
    }

    @Test
    fun `nothing is undone when somebody has changed the weight since`() {
        val refused = used.does(used.weighing("b").decided(false), hoursAgo(3))
        val change = refused.only()
        val yes = refused.does(refused.weighing("b").decided(true), hoursAgo(1), by = "bo")
        assertNull(yes.undo(change))
    }

    @Test
    fun `no weight in use is a fact, and a missing note is not`() {
        val none = puppy(weight(3_700, dayOld(84), id = "a", deleted = true))
        val first = none.does(weight(3_900, hoursAgo(1), id = "b"), hoursAgo(1))
        val change = first.only()
        assertNull(change.usedBefore.grams)
        assertNull(change.before)
        assertEquals(first.grams(), change.after.grams())

        val missing = used.copy(weights = used.weights.map { it.copy(changedAt = hoursAgo(1), changedBy = "ann") })
        assertEquals(listOf("a", "b"), missing.told().map { assertIs<PlanChange.WeightChanged>(it).weight.id })
    }

    @Test
    fun `a refusal of an old figure on another phone doesn't call the corrected weight wrong`() {
        val corrected = used.does(used.weighing("b").copy(grams = 4_100), hoursAgo(3))
        val late = used.does(used.weighing("b").decided(false), hoursAgo(1), by = "bo").weighing("b")
        val merged = late.copy(grams = 4_100)
        val both = corrected.copy(weights = listOf(corrected.weighing("a"), merged))
        assertEquals(corrected.grams(), both.grams())
        assertEquals(WeightEvent.CORRECTED_OR_RESTORED, both.only().event)
        assertNull(both.undo(both.only()))
    }

    @Test
    fun `two documents in one change give one notice`() {
        val move = UsedBefore(3_400, "ann", hoursAgo(1))
        val two =
            used.copy(
                weights =
                    listOf(
                        used.weighing("a").copy(usedBefore = listOf(move), changedAt = move.at),
                        used.weighing("b").decided(true).copy(
                            usedBefore = listOf(move),
                            changedAt = move.at,
                            decidedAt = move.at,
                        ),
                    ),
            )
        assertEquals("a", two.only().weight.id)
    }

    @Test
    fun `undo never stores a yes on a mistyped weight that nobody approved`() {
        val held =
            puppy(weight(4_000, dayOld(80), id = "used"))
                .does(weight(3_000, dayOld(89), id = "typo"), dayOld(89))
                .does(weight(4_300, dayOld(88), hoursAgo(70), id = "late"), hoursAgo(70))
                .does(weight(4_200, hoursAgo(60), id = "new"), hoursAgo(60))
        val refused = held.does(held.weighing("typo").decided(false), hoursAgo(2))
        assertEquals(listOf(99, 179), held.grams())
        assertEquals(listOf(100, 181), refused.grams())
        assertNull(refused.undo(refused.only()))
    }

    @Test
    fun `undo stores no yes when another weight of the same size may be the one that was used`() {
        val start =
            puppy(weight(3_800, dayOld(80), id = "a"))
                .does(weight(3_300, dayOld(87), id = "b"), hoursAgo(80))
                .let { it.does(it.weighing("b").decided(true), hoursAgo(79)) }
                .does(weight(3_300, dayOld(88), id = "c"), hoursAgo(78))
        assertEquals("c", start.review?.inUse?.id)
        val refused = start.does(start.weighing("b").decided(false), hoursAgo(3))
        val deleted = refused.does(refused.weighing("c").copy(deleted = true), hoursAgo(1))
        val change = deleted.told().map { assertIs<PlanChange.ByWeight>(it) }.single { it.weight.id == "b" }
        assertEquals(3_300, change.usedBefore.grams)
        assertNull(deleted.undo(change))
    }

    @Test
    fun `after many changes of one weight, the first still says what the food was before all of them`() {
        val many =
            listOf(3_600, 4_000, 4_100, 4_050, 4_150, 4_200, 4_250).foldIndexed(used) { n, all, grams ->
                all.does(all.weighing("b").copy(grams = grams), hoursAgo(10L - n))
            }
        val noted = many.weighing("b").usedBefore.orEmpty()
        assertEquals(5, noted.size)
        assertEquals(3_900, noted.first().grams)
        assertEquals(4_200, noted.last().grams)
        assertEquals(used.grams(), many.foodsBefore(many.told(), today, now).grams())
    }

    private val PlanChange.ByWeight.isMistake get() = weight.id == "b" && event == WeightEvent.NEW

    @Test
    fun `a mistake that was deleted is not told about again when the right weight is logged`() {
        val start = puppy(weight(3_700, dayOld(84), id = "a"))
        val typo = start.does(weight(4_200, hoursAgo(3), id = "b"), hoursAgo(3))
        val deleted = typo.does(typo.weighing("b").copy(deleted = true), hoursAgo(2))
        val right = deleted.does(weight(3_900, hoursAgo(1), id = "c"), hoursAgo(1))
        val told = right.told().map { assertIs<PlanChange.ByWeight>(it) }
        assertEquals(listOf(WeightEvent.NEW, WeightEvent.DELETED), told.map { it.event })
        assertEquals(listOf("c", "b"), told.map { it.weight.id })
        assertEquals(0, told.count { it.isMistake })
        assertEquals(listOf(94, 170), start.grams())
        assertEquals(listOf(96, 174), right.grams())
        assertEquals(start.grams(), right.foodsBefore(right.told(), today, now).grams())
    }

    private val oneBefore = puppy(weight(3_700, dayOld(84), id = "a"))
    private val typoIn = oneBefore.does(weight(4_200, hoursAgo(9), id = "b"), hoursAgo(9))

    @Test
    fun `a mistake that is deleted after the right weight was logged is not told about as a new weight`() {
        val both = typoIn.does(weight(3_900, hoursAgo(8), id = "c"), hoursAgo(8))
        assertEquals(typoIn.grams(), both.grams())
        val right = both.does(both.weighing("b").copy(deleted = true), hoursAgo(7), by = "bo")
        assertEquals(listOf(96, 174), right.grams())
        val change = right.only()
        assertEquals(WeightEvent.DELETED, change.event)
        assertEquals("bo", change.by)
        assertEquals(typoIn.grams(), change.before.grams())
        assertEquals(oneBefore.grams(), right.foodsBefore(right.told(), today, now).grams())
    }

    @Test
    fun `when the same weight was logged twice and the first is deleted, the food is still told about`() {
        val twice = typoIn.does(weight(4_200, hoursAgo(8), id = "c"), hoursAgo(8), by = "bo")
        val once = twice.does(twice.weighing("b").copy(deleted = true), hoursAgo(7), by = "bo")
        val change = once.only()
        assertEquals(oneBefore.grams(), change.before.grams())
        assertEquals(once.grams(), change.after.grams())
        assertNull(once.foodsBefore(once.told(), today, now))
    }

    @Test
    fun `a mistake that was only deleted gets no line about the food before`() {
        val deleted = typoIn.does(typoIn.weighing("b").copy(deleted = true), hoursAgo(7))
        assertEquals(WeightEvent.DELETED, deleted.only().event)
        assertNull(deleted.foodsBefore(deleted.told(), today, now))
    }

    @Test
    fun `what the food was before leaves out the changes that a person has closed, and what came before them`() {
        val right =
            typoIn
                .does(weight(3_900, hoursAgo(8), id = "c"), hoursAgo(8))
                .let { it.does(it.weighing("b").copy(deleted = true), hoursAgo(7)) }
        val closed = right.only().id
        val fourth = right.does(weight(4_000, hoursAgo(6), id = "d"), hoursAgo(6))
        val last = fourth.does(weight(4_100, hoursAgo(5), id = "e"), hoursAgo(5))
        val open = last.told().filter { it.id != closed }
        assertEquals(2, open.size)
        assertEquals(right.grams(), last.foodsBefore(open, today, now).grams())
        assertEquals(oneBefore.grams(), last.foodsBefore(last.told(), today, now).grams())
    }

    @Test
    fun `a no that got a yes is not told about again after a newer weight`() {
        val no = used.does(used.weighing("b").decided(false), hoursAgo(20))
        val yes = no.does(no.weighing("b").decided(true), hoursAgo(19), by = "bo")
        assertEquals(listOf("bo"), yes.told().map { it.by })
        val newer = yes.does(weight(4_000, hoursAgo(1), id = "c"), hoursAgo(1), by = "bo")
        assertEquals(listOf("bo", "bo"), newer.told().map { it.by })
    }

    @Test
    fun `what was in use before never decides the food`() {
        val waiting = weight(3_300, dayOld(91), id = "c")
        for (record in listOf(used, kept, used.copy(weights = used.weights + waiting))) {
            val notes =
                listOf(
                    null,
                    emptyList(),
                    listOf(UsedBefore(3_700, "ann", hoursAgo(1))),
                    listOf(
                        UsedBefore(120_000, "bo", hoursAgo(1)),
                        UsedBefore(50, null, now),
                        UsedBefore(null, "x", now),
                    ),
                )
            for (note in notes) {
                val noted = record.copy(weights = record.weights.map { it.copy(usedBefore = note) })
                assertEquals(record.grams(), noted.grams())
                assertEquals(record.review?.inUse?.id, noted.review?.inUse?.id)
                assertEquals(record.review?.weights?.map { it.outcome }, noted.review?.weights?.map { it.outcome })
                val change = noted.weighing("b").decided(false)
                assertEquals(
                    record.changeWeight(record.weighing("b").decided(false))?.usedAfter?.id,
                    noted.changeWeight(change)?.usedAfter?.id,
                )
            }
        }
    }
}
