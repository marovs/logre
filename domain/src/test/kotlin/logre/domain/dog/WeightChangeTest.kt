package logre.domain.dog

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.oslo
import logre.domain.record
import logre.domain.weight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeightChangeTest {
    private fun DogRecord.change(changed: Weight) = assertNotNull(changeWeight(changed))

    private fun DogRecord.after(change: WeightChange): DogRecord {
        val changed = weights.filter { it.id != change.after.id } + change.after
        return copy(weights = changed.map { if (it.id == change.confirm?.id) it.decided(true) else it })
    }

    private val old = weight(3_377, dayOld(57), id = "old")
    private val used = weight(6_820, dayOld(124), id = "used")
    private val two = record(listOf(old, used), adult8kg)

    @Test
    fun `correcting the older of two weights keeps the newer one and asks about it`() {
        val change = two.change(old.copy(grams = 2_984))
        assertEquals(used, change.confirm)
        assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, change.ask)
        assertEquals("used", change.usedAfter?.id)
        val after = two.after(change)
        assertEquals("used", after.review?.inUse?.id)
        assertNull(after.review?.question)

        val no = after.change(after.weights.first { it.id == "used" }.decided(false))
        assertNull(no.confirm)
        assertEquals(6_820, no.usedBefore?.grams)
        assertEquals(2_984, no.usedAfter?.grams)
    }

    @Test
    fun `deleting, refusing and restoring the older weight keep the newer one too`() {
        val first = weight(3_400, dayOld(56), id = "first")
        val now = weight(5_200, dayOld(70), id = "now")
        val dog = record(listOf(first, now), adult8kg)
        for (changed in listOf(first.copy(deleted = true), first.decided(false))) {
            val change = dog.change(changed)
            assertEquals(now, change.confirm)
            assertEquals(WeightOutcome.HELD_UNEXPECTED_FIRST, change.ask)
        }

        val low = weight(2_000, dayOld(56), id = "low", deleted = true)
        val withDeleted =
            record(listOf(low, weight(3_400, dayOld(57)), weight(6_000, dayOld(110), id = "now")), adult8kg)
        val restored = withDeleted.change(low.copy(deleted = false))
        assertEquals("now", restored.confirm?.id)
        assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, restored.ask)
        assertEquals("now", restored.usedAfter?.id)
    }

    @Test
    fun `restoring an approved lower weight is the person's own choice`() {
        val approved = weight(4_000, dayOld(77), use = true, deleted = true, id = "approved")
        val dog = record(listOf(weight(3_400, dayOld(56)), weight(4_700, dayOld(70)), approved), adult8kg)
        val change = dog.change(approved.copy(deleted = false))
        assertNull(change.confirm)
        assertEquals(4_700, change.usedBefore?.grams)
        assertEquals(4_000, change.usedAfter?.grams)
    }

    @Test
    fun `logging a new weight needs no confirmation of another`() {
        val change = two.change(weight(6_900, dayOld(131)))
        assertNull(change.before)
        assertNull(change.confirm)
        assertEquals(6_900, change.usedAfter?.grams)
        val backdated = two.change(weight(5_000, dayOld(100), created = dayOld(131)))
        assertNull(backdated.confirm)
        assertEquals(used, backdated.usedAfter)
    }

    @Test
    fun `nothing can be changed while the settings are missing`() =
        assertNull(two.copy(settings = emptyList()).changeWeight(old.copy(deleted = true)))

    @Test
    fun `a decision about a weight corrected on another phone does not count`() {
        val shown = weight(3_900, dayOld(70), id = "a")
        val corrected = shown.copy(grams = 4_100)
        assertNull(corrected.decided(true, shown.grams).use)
        assertEquals(true, shown.decided(true, shown.grams).use)
    }

    @Test
    fun `a correction leaves what the person did not change`() {
        val shown = weight(3_900, dayOld(70), id = "a")
        val newer = shown.copy(grams = 4_100)
        assertEquals(4_100, newer.corrected(shown, 3_900, dayOld(69)).grams)
        assertEquals(dayOld(69), newer.corrected(shown, 3_900, dayOld(69)).measuredAt)
        assertEquals(4_000, newer.corrected(shown, 4_000, shown.measuredAt).grams)
    }

    @Test
    fun `a correction replaces only what both have changed`() {
        val shown = weight(3_900, dayOld(70), id = "a")
        val zone = ZoneOffset.UTC
        val day = shown.day(zone)
        val refused = shown.copy(decision = WeightDecision(false, 3_900))

        fun Weight.isReplaced(
            kilos: String,
            date: LocalDate = day,
        ) = isReplacedBy(WeightDraft(kilos, date), shown, emptySet(), zone)
        assertTrue(shown.copy(grams = 4_100).isReplaced("4"))
        assertTrue(shown.copy(grams = 4_100).isReplaced(""))
        assertTrue(refused.isReplaced("4"))
        assertTrue(shown.copy(measuredAt = dayOld(68)).isReplaced("3.9", day.minusDays(1)))
        assertFalse(shown.copy(grams = 4_100).isReplaced("4.1"))
        assertFalse(shown.copy(grams = 4_100).isReplaced("3.9", day.minusDays(1)))
        assertFalse(refused.isReplaced("3.9", day.minusDays(1)))
        assertFalse(shown.copy(measuredAt = dayOld(68)).isReplaced("4"))
        assertFalse(shown.copy(deleted = true).isReplaced("4"))
    }

    @Test
    fun `asks about the newest weight without an answer, and not about history`() {
        val first = weight(3_400, dayOld(56))
        val typo = weight(34_500, dayOld(63))
        val normal = weight(3_800, dayOld(70))
        val loss = weight(3_500, dayOld(77))
        val slight = weight(3_790, dayOld(78))

        fun question(vararg weights: Weight) =
            record(weights.toList(), adult8kg)
                .review
                ?.question
                ?.weight
        assertEquals(typo, question(first, typo))
        assertNull(question(first, typo, normal))
        assertEquals(loss, question(first, typo, normal, loss, slight))
        assertNull(question())
    }

    @Test
    fun `a weight is dated now today and at noon on earlier days`() {
        val now = dayOld(60, hour = 8)
        assertEquals(now, measuredAt(born.plusDays(60), now, oslo))
        assertEquals(dayOld(59), measuredAt(born.plusDays(59), now, oslo))
        assertEquals(dayOld(59, 7), measuredAt(born.plusDays(59), now, oslo, before = dayOld(59, 7)))
        assertEquals(dayOld(58), measuredAt(born.plusDays(58), now, oslo, before = dayOld(59, 7)))
    }

    @Test
    fun `the household decides which day it is`() {
        val lateEvening = Instant.parse("2026-03-01T23:30:00Z")
        assertEquals(lateEvening, measuredAt(born.plusDays(60), lateEvening, oslo))
    }
}
