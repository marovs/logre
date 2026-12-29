package logre.domain.dog

import logre.domain.dayOld
import logre.domain.does
import logre.domain.record
import logre.domain.weighing
import logre.domain.weight
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeightQuestionTest {
    private val used = weight(4_300, dayOld(84), id = "used")
    private val low = weight(4_000, dayOld(91), id = "low")
    private val asked = record(listOf(used, low))
    private val question = assertNotNull(asked.weightQuestion)
    private val later = dayOld(92)

    private fun DogRecord.answered(
        use: Boolean,
        stored: DogRecord = this,
    ) = answer(question, use, stored)

    private fun DogRecord.used() = review?.inUse?.grams

    @Test
    fun `a question has the figures that a person is shown`() {
        assertEquals(WeightQuestion("low", 4_000, 4_300, WeightOutcome.HELD_LOWER), question)
        assertNull(record(listOf(used)).weightQuestion)
        val first = record(listOf(weight(34_700, dayOld(84), id = "first")))
        assertEquals(
            WeightQuestion("first", 34_700, null, WeightOutcome.HELD_UNEXPECTED_FIRST),
            first.weightQuestion,
        )
    }

    @Test
    fun `an answer is the same change as deciding about the weight`() {
        for (use in listOf(true, false)) assertEquals(asked.changeWeight(low.decided(use)), asked.answered(use))
        assertEquals(4_000, asked.with(assertNotNull(asked.answered(use = true))).used())
        assertEquals(4_300, asked.with(assertNotNull(asked.answered(use = false))).used())
    }

    @Test
    fun `an answer counts only for the figures that were shown`() {
        val changed =
            mapOf(
                "corrected" to asked.does(low.copy(grams = 4_100), later, "bo"),
                "deleted" to asked.does(low.copy(deleted = true), later, "bo"),
                "another one in use" to asked.does(weight(4_500, later, id = "new"), later, "bo"),
                "the one in use corrected" to asked.does(used.copy(grams = 4_250), later, "bo"),
                "a newer one to ask about" to asked.does(weight(3_900, later, id = "new"), later, "bo"),
                "approved" to asked.does(low.decided(true), later, "bo"),
                "refused" to asked.does(low.decided(false), later, "bo"),
            )
        for ((what, now) in changed) {
            for (use in listOf(true, false)) assertNull(now.answered(use), "$what, $use")
        }
    }

    @Test
    fun `what does not change a figure does not matter`() {
        val renamed = asked.copy(dog = asked.dog.copy(name = "New"))
        assertNotNull(renamed.answered(use = true))
        val moved = asked.does(low.copy(measuredAt = low.measuredAt.plusSeconds(3_600)), later, "bo")
        assertNotNull(moved.answered(use = true))
    }

    @Test
    fun `an own answer on its way can be given again or changed`() {
        for (first in listOf(true, false)) {
            val expected = asked.does(low.decided(first), later)
            assertTrue(assertNotNull(expected.answered(first, stored = asked)).changesNothing)
            val other = assertNotNull(expected.answered(!first, stored = asked))
            assertEquals(!first, expected.with(other).weighing("low").use)
        }
    }

    @Test
    fun `only the same answer about the same figures by the same person is given already`() {
        val approved = asked.does(low.decided(true), later)
        assertTrue(approved.isAnswered(question, use = true, by = "ann"))
        assertFalse(approved.isAnswered(question, use = false, by = "ann"))
        assertFalse(approved.isAnswered(question, use = true, by = "bo"))
        assertFalse(asked.isAnswered(question, use = true, by = "ann"))
        val afterwards = later.plusSeconds(1)
        val corrected = approved.does(approved.weighing("low").copy(grams = 4_100), afterwards)
        val deleted = approved.does(approved.weighing("low").copy(deleted = true), afterwards)
        for (now in listOf(corrected, deleted)) assertFalse(now.isAnswered(question, use = true, by = "ann"))
    }

    @Test
    fun `figures that are being changed on this phone don't count as shown`() {
        val corrected = asked.does(low.copy(grams = 4_100), later)
        val weighed = asked.does(weight(4_500, later, id = "new"), later)
        for (expected in listOf(corrected, weighed)) assertNull(expected.answered(use = true, stored = asked))
    }

    /** Today has no room for asking about the weight that was kept, because an answer never leads to it. */
    @Test
    fun `an answer never makes the app keep another weight, and a no never lowers the one in use`() {
        var answers = 0
        for (seed in 1..20_000) {
            val random = Random(seed)
            val weights =
                List(2 + random.nextInt(4)) {
                    val day = 84 + random.nextInt(12)
                    weight(
                        grams = 2_500 + random.nextInt(60) * 50,
                        measured = dayOld(day, random.nextInt(24)),
                        created = dayOld(day + random.nextInt(6), random.nextInt(24)),
                        use = random.nextBoolean().takeIf { random.nextInt(5) == 0 },
                        deleted = random.nextInt(8) == 0,
                        id = "w$it",
                    )
                }
            val record = record(weights)
            val question = record.weightQuestion ?: continue
            for (use in listOf(true, false)) {
                val change = assertNotNull(record.answer(question, use, stored = record), "Seed $seed")
                assertNull(change.confirm, "Seed $seed, $use")
                assertNull(change.ask, "Seed $seed, $use")
                val (before, after) = listOf(change.usedBefore, change.usedAfter).map { it?.grams ?: 0 }
                if (!use) assertTrue(after >= before, "Seed $seed")
                answers++
            }
        }
        assertTrue(answers > 10_000, "Only $answers answers")
    }
}
