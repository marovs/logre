package logre.domain.dog

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.oslo
import logre.domain.weight
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeightToConfirmTest {
    private fun inUse(weights: List<Weight>) = reviewWeights(weights, born, adult8kg, LifeStage.Puppy, oslo).inUse

    private fun toConfirm(
        before: List<Weight>,
        after: List<Weight>,
        stage: LifeStage = LifeStage.Puppy,
    ) = weightToConfirm(before, after, born, adult8kg, stage, oslo)

    private fun List<Weight>.changing(
        weight: Weight,
        change: Weight.() -> Weight,
    ) = map { if (it.id == weight.id) it.change() else it }

    private fun List<Weight>.confirming(weight: Weight?) = map { if (it.id == weight?.id) it.decided(true) else it }

    private fun Weight.decided(use: Boolean) = copy(decision = WeightDecision(use, grams))

    private fun assertKept(
        used: Weight,
        before: List<Weight>,
        after: List<Weight>,
        lowerWithout: Int?,
        asks: Boolean,
    ) {
        assertEquals(used, inUse(before))
        assertEquals(lowerWithout, inUse(after)?.grams)
        assertEquals(WeightToConfirm(used, asks), toConfirm(before, after))
        assertEquals(used.id, inUse(after.confirming(used))?.id)
    }

    private val first = weight(3_400, dayOld(56))
    private val used = weight(4_700, dayOld(70))
    private val lower = weight(4_000, dayOld(77))
    private val three = listOf(first, used, lower)

    @Test
    fun `refusing or deleting a typo keeps the weight in use`() {
        val typo = weight(46_000, dayOld(98))
        val late = weight(2_400, dayOld(97), created = dayOld(99))
        val now = weight(4_600, dayOld(100))
        val before = listOf(weight(2_300, dayOld(56)), typo, late, now)
        assertKept(now, before, before.changing(typo) { decided(false) }, lowerWithout = 2_400, asks = true)
        assertKept(now, before, before.changing(typo) { copy(deleted = true) }, lowerWithout = 2_400, asks = true)
    }

    @Test
    fun `changing the first weight never lets a held lower one in`() {
        assertKept(used, three, three.changing(first) { copy(deleted = true) }, lowerWithout = 4_000, asks = true)
        assertKept(used, three, three.changing(first) { decided(false) }, lowerWithout = 4_000, asks = true)
        assertKept(used, three, three.changing(first) { copy(grams = 2_340) }, lowerWithout = 4_000, asks = true)
    }

    @Test
    fun `correcting an old weight keeps the newer one in use`() {
        val old = weight(3_377, dayOld(57))
        val now = weight(6_820, dayOld(124))
        val before = listOf(old, now)
        assertKept(now, before, before.changing(old) { copy(grams = 2_984) }, lowerWithout = 2_984, asks = true)
    }

    @Test
    fun `a change that would leave no weight in use keeps the one there was`() {
        val now = weight(5_200, dayOld(70))
        val before = listOf(first, now)
        assertKept(now, before, before.changing(first) { copy(deleted = true) }, lowerWithout = null, asks = true)
    }

    @Test
    fun `changing the weight in use is the person's own choice`() {
        for (after in listOf(
            three.changing(used) { copy(deleted = true) },
            three.changing(used) { decided(false) },
            three.changing(used) { copy(grams = 4_100) },
        )) {
            assertNull(toConfirm(three, after))
        }
    }

    @Test
    fun `saying yes to a lower weight is an answer, not an accident`() {
        val after = three.changing(lower) { decided(true) }
        assertEquals(4_000, inUse(after)?.grams)
        assertNull(toConfirm(three, after))

        val late = weight(2_400, dayOld(97), created = dayOld(99))
        val before = listOf(weight(2_300, dayOld(56)), late, weight(4_600, dayOld(98)))
        val lateApproved = before.changing(late) { decided(true) }
        assertEquals(2_400, inUse(lateApproved)?.grams)
        assertNull(toConfirm(before, lateApproved))
    }

    @Test
    fun `an approved weight moved to a later day takes effect`() {
        val approved = weight(3_400, dayOld(56), use = true)
        val before = listOf(approved, used)
        val after = before.changing(approved) { copy(measuredAt = dayOld(71)) }
        assertEquals(3_400, inUse(after)?.grams)
        assertNull(toConfirm(before, after))
    }

    @Test
    fun `a higher weight that follows the confirmed one is used`() {
        val now = weight(6_449, dayOld(175))
        val high = weight(7_524, dayOld(166))
        val before = listOf(high, now)
        val after = before.changing(high) { copy(measuredAt = dayOld(180)) }
        assertEquals(now, inUse(before))
        assertNull(inUse(after))
        assertEquals(WeightToConfirm(now, shouldAsk = false), toConfirm(before, after))
        assertEquals(7_524, inUse(after.confirming(now))?.grams)
    }

    @Test
    fun `a higher weight and changes without effect need nothing`() {
        val typo = weight(47_100, dayOld(71))
        val before = listOf(first, used, typo)
        val corrected = before.changing(typo) { copy(grams = 4_710) }
        assertEquals(4_710, inUse(corrected)?.grams)
        assertNull(toConfirm(before, corrected))
        assertNull(toConfirm(before, before.changing(typo) { copy(deleted = true) }))
        assertNull(toConfirm(emptyList(), listOf(first)))
    }

    @Test
    fun `an adult's food does not follow the weight, so nothing is confirmed`() {
        val adult = LifeStage.Adult(8_000, Activity.LOW)
        val old = weight(3_377, dayOld(57))
        val before = listOf(old, weight(6_820, dayOld(124)))
        assertNull(toConfirm(before, before.changing(old) { copy(grams = 2_984) }, adult))
        assertNull(toConfirm(three, three.changing(first) { copy(deleted = true) }, adult))
    }

    @Test
    fun `deleting, refusing or correcting another weight never lowers the one in use`() {
        val random = Random(5)
        var kept = 0
        repeat(20_000) {
            val before =
                List(random.nextInt(2, 9)) { index ->
                    val day = random.nextInt(50, 200)
                    val expected = expectedGrams(8_000.0, day / 7.0)
                    val factor = if (random.nextInt(6) == 0) 10.0 else random.nextDouble(0.6, 1.4)
                    val use = listOf(null, null, null, null, true, false).random(random)
                    val created = dayOld(day + if (random.nextInt(4) == 0) random.nextInt(1, 60) else 0, 13)
                    weight((expected * factor).toInt(), dayOld(day), created, use, id = "$index")
                }
            val used = inUse(before) ?: return@repeat
            val changed = before.filter { it != used }.random(random)
            val after =
                before.changing(changed) {
                    when (random.nextInt(4)) {
                        0 -> copy(deleted = true)
                        1 -> decided(false)
                        2 ->
                            copy(
                                grams = (grams * random.nextDouble(0.1, 1.6)).toInt().coerceAtLeast(50),
                                decision = null,
                            )
                        else -> if (use == true) this else copy(measuredAt = dayOld(random.nextInt(50, 200)))
                    }
                }
            val confirm = toConfirm(before, after)?.weight
            if (confirm != null) kept++
            val result = inUse(after.confirming(confirm))
            assertTrue(result != null && result.grams >= used.grams, "$used in use, $changed changed in $before")
        }
        assertTrue(kept > 500, "only $kept changes needed a confirmation")
    }
}
