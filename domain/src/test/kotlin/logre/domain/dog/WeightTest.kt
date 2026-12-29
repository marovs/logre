package logre.domain.dog

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.oslo
import logre.domain.weight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WeightTest {
    private val first = weight(2_270, dayOld(56))
    private val adult = LifeStage.Adult(8_000, Activity.MODERATE)

    private fun review(
        vararg weights: Weight,
        range: AdultWeight = adult8kg,
        stage: LifeStage = LifeStage.Puppy,
    ) = reviewWeights(weights.toList(), born, range, stage, oslo)

    private fun outcomes(
        vararg weights: Weight,
        range: AdultWeight = adult8kg,
        stage: LifeStage = LifeStage.Puppy,
    ) = review(*weights, range = range, stage = stage).weights.map { it.outcome }

    @Test
    fun `without weights nothing is in use`() {
        assertNull(review().inUse)
        assertNull(review(first.copy(deleted = true)).inUse)
    }

    @Test
    fun `the first weight must be near the growth area`() {
        fun first(
            grams: Int,
            day: Int,
            range: AdultWeight,
        ) = outcomes(weight(grams, dayOld(day)), range = range).single()

        assertEquals(WeightOutcome.HELD_UNEXPECTED_FIRST, first(1_074, 56, adult8kg))
        assertEquals(WeightOutcome.ACCEPTED, first(1_075, 56, adult8kg))
        assertEquals(WeightOutcome.ACCEPTED, first(3_474, 56, adult8kg))
        assertEquals(WeightOutcome.HELD_UNEXPECTED_FIRST, first(3_475, 56, adult8kg))

        val range = AdultWeight(7_000, 9_000)
        assertEquals(WeightOutcome.HELD_UNEXPECTED_FIRST, first(1_986, 84, range))
        assertEquals(WeightOutcome.ACCEPTED, first(1_987, 84, range))
        assertEquals(WeightOutcome.ACCEPTED, first(5_253, 84, range))
        assertEquals(WeightOutcome.HELD_UNEXPECTED_FIRST, first(5_254, 84, range))
    }

    @Test
    fun `after a held first weight the next one is checked as the first`() {
        val typo = weight(22_700, dayOld(56))
        val next = weight(2_400, dayOld(57))
        assertEquals(next, review(typo, next).inUse)
    }

    @Test
    fun `a normal gain is used`() {
        val next = weight(3_817, dayOld(63))
        assertEquals(next, review(first, next).inUse)
    }

    @Test
    fun `an unusual gain is held`() {
        val next = weight(3_818, dayOld(63))
        assertEquals(first, review(first, next).inUse)
        assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, outcomes(first, next).last())
        assertEquals(WeightOutcome.HELD_UNUSUAL_GAIN, outcomes(first, next, stage = adult).last())
    }

    @Test
    fun `slow growth is used, because holding it would feed too little`() {
        val slow = weight(4_300, dayOld(182))
        assertEquals(slow, review(first.copy(grams = 2_300), slow).inUse)
    }

    @Test
    fun `a puppy's lower weight is held, and asked about above two percent`() {
        val four = weight(4_000, dayOld(84))
        val same = weight(4_000, dayOld(85))
        assertEquals(same, review(four, same).inUse)
        assertEquals(WeightOutcome.HELD_SLIGHTLY_LOWER, outcomes(four, weight(3_999, dayOld(85))).last())
        assertEquals(WeightOutcome.HELD_SLIGHTLY_LOWER, outcomes(four, weight(3_920, dayOld(85))).last())
        assertEquals(WeightOutcome.HELD_LOWER, outcomes(four, weight(3_919, dayOld(85))).last())
        assertEquals(four, review(four, weight(3_919, dayOld(85))).inUse)
    }

    @Test
    fun `small losses add up against the weight in use`() {
        val four = weight(4_000, dayOld(84))
        val result = outcomes(four, weight(3_950, dayOld(85)), weight(3_900, dayOld(86)))
        assertEquals(listOf(WeightOutcome.HELD_SLIGHTLY_LOWER, WeightOutcome.HELD_LOWER), result.drop(1))
    }

    @Test
    fun `an adult's lower weight is used`() {
        val heavy = weight(8_500, dayOld(400))
        val lighter = weight(8_000, dayOld(430))
        assertEquals(lighter, review(heavy, lighter, stage = adult).inUse)
    }

    @Test
    fun `a decision counts only for the grams it was made for`() {
        val four = weight(4_000, dayOld(84))
        val lower = weight(3_700, dayOld(85), use = true)
        assertEquals(lower, review(four, lower).inUse)
        assertEquals(four, review(four, lower.copy(grams = 3_800)).inUse)
        assertEquals(WeightOutcome.HELD_LOWER, outcomes(four, lower.copy(grams = 3_800)).last())

        val refused = weight(4_100, dayOld(85), use = false)
        assertEquals(listOf(WeightOutcome.ACCEPTED, WeightOutcome.REFUSED), outcomes(four, refused))
        assertEquals(refused.id, review(four, refused.copy(grams = 4_200)).inUse?.id)
    }

    @Test
    fun `undoing a weight brings the previous one back`() {
        val next = weight(2_600, dayOld(63))
        assertEquals(next, review(first, next).inUse)
        assertEquals(first, review(first, next.copy(deleted = true)).inUse)
    }

    @Test
    fun `two offline phones hold the lower weight once they have synced`() {
        val known = weight(4_000, dayOld(84))
        val a = weight(4_300, dayOld(91, 8))
        val b = weight(4_100, dayOld(91, 9))
        assertEquals(b, review(known, b).inUse)
        assertEquals(a, review(b, a, known).inUse)
        assertEquals(WeightOutcome.HELD_LOWER, outcomes(known, a, b).last())
    }

    @Test
    fun `a weight entered late is history until someone decides`() {
        val start = weight(2_300, dayOld(56))
        val now = weight(4_600, dayOld(98))
        val late = weight(2_400, dayOld(97), created = dayOld(98, 13))
        assertEquals(now, review(start, now, late).inUse)
        assertEquals(WeightOutcome.HELD_ENTERED_LATE, outcomes(start, late, now)[1])
        assertEquals(late.id, review(start, now, late.copy(decision = WeightDecision(true, 2_400))).inUse?.id)
    }

    @Test
    fun `a refused or deleted weight does not make others late`() {
        val typo = weight(46_000, dayOld(98), use = false)
        val late = weight(4_600, dayOld(97), created = dayOld(98, 13))
        assertEquals(late, review(first, typo, late).inUse)
        assertEquals(late, review(first, typo.copy(decision = null, deleted = true), late).inUse)
    }

    @Test
    fun `ties go to the newest created, then the ID`() {
        val at = dayOld(63)
        val a = weight(2_600, at, created = dayOld(63, 13), id = "z")
        val b = weight(2_600, at, created = dayOld(63, 14), id = "a")
        val c = weight(2_600, at, created = dayOld(63, 14), id = "b")
        assertEquals(b, review(first, b, a).inUse)
        assertEquals(c, review(first, c, b, a).inUse)
    }

    @Test
    fun `correcting the adult weight releases what was held because of it`() {
        assertNull(review(first, range = AdultWeight(40_000, 40_000)).inUse)
        assertEquals(first, review(first, range = adult8kg).inUse)
    }
}
