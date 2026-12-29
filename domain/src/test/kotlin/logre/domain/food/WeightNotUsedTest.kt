package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Weight
import logre.domain.dog.WeightOutcome
import logre.domain.dog.answer
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.weightQuestion
import logre.domain.dog.with
import logre.domain.fedPuppy
import logre.domain.setting
import logre.domain.weighing
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeightNotUsedTest {
    private val today: LocalDate = born.plusDays(92)
    private val now = dayOld(92)

    private fun hoursAgo(hours: Long): Instant = now - Duration.ofHours(hours)

    private val waiting =
        fedPuppy().copy(
            weights = listOf(weight(3_700, dayOld(84), id = "used"), weight(3_300, dayOld(90), id = "low")),
        )
    private val question = assertNotNull(waiting.weightQuestion)
    private val refused = waiting.saysNo()

    private fun DogRecord.saysNo(
        at: Instant = hoursAgo(1),
        by: String = "ann",
    ) = with(assertNotNull(answer(assertNotNull(weightQuestion), use = false, stored = this)).stored(by, at))

    private fun DogRecord.told(at: Instant = now) =
        recentChanges(today, at).filterIsInstance<PlanChange.WeightNotUsed>()

    private fun DogRecord.used() = review?.inUse?.grams

    @Test
    fun `a no says which weight isn't used, which is, who said it, and what would be asked again`() {
        val told = refused.told().single()
        assertEquals(listOf(3_300, 3_700), listOf(told.weight.grams, told.inUseGrams))
        assertEquals("ann", told.by)
        assertEquals(hoursAgo(1), told.at)
        assertEquals(question, told.question)
        assertEquals(WeightOutcome.HELD_LOWER, told.question.outcome)
        assertEquals(listOf<PlanChange>(told), refused.recentChanges(today, now))
        assertEquals(emptyList(), waiting.told())
        assertEquals(emptyList(), waiting.does(waiting.weighing("low").decided(true), hoursAgo(1)).told())
    }

    @Test
    fun `undo asks the same question again and uses no weight by itself`() {
        val told = refused.told().single()
        val asked = refused.with(assertNotNull(refused.undo(told)).stored("bo", now))
        assertEquals(question, asked.weightQuestion)
        assertNull(asked.weighing("low").decision)
        assertEquals(3_700, asked.used())
        assertEquals(emptyList(), asked.recentChanges(today, now))
        assertTrue(asked.isUndone(told))
        assertNull(asked.undo(told))
    }

    @Test
    fun `a first weight and a large gain are told about too`() {
        val first = fedPuppy().copy(weights = listOf(weight(34_700, dayOld(90), id = "first"))).saysNo()
        assertEquals(
            WeightOutcome.HELD_UNEXPECTED_FIRST,
            first
                .told()
                .single()
                .question.outcome,
        )
        assertNull(first.told().single().inUseGrams)
        assertNotNull(first.undo(first.told().single()))
        val gain = fedPuppy().run { copy(weights = weights + weight(6_500, dayOld(90), id = "gain")) }.saysNo()
        assertEquals(
            WeightOutcome.HELD_UNUSUAL_GAIN,
            gain
                .told()
                .single()
                .question.outcome,
        )
        assertEquals(3_470, gain.told().single().inUseGrams)
    }

    @Test
    fun `it is told for two days after the no, however old the weight is`() {
        assertEquals(1, refused.told(hoursAgo(1) + Duration.ofHours(47)).size)
        assertEquals(emptyList(), refused.told(hoursAgo(1) + Duration.ofHours(48)))
        assertEquals(1, waiting.saysNo(now + Duration.ofDays(20)).told(now + Duration.ofDays(21)).size)
    }

    @Test
    fun `it goes away when there is nothing left to ask about`() {
        val low = refused.weighing("low")
        val since =
            mapOf(
                "a newer weight is used" to refused.does(weight(3_800, now, id = "new"), now),
                "a newer weight waits" to refused.does(weight(3_200, now, id = "new"), now),
                "corrected" to refused.does(low.copy(grams = 3_750), now),
                "deleted" to refused.does(low.copy(deleted = true), now),
                "approved" to refused.does(low.decided(true), now),
                "fed as an adult" to
                    refused.copy(settings = refused.settings + setting(LifeStage.Adult(8_000, Activity.LOW), now)),
            )
        for ((what, record) in since) {
            assertEquals(emptyList(), record.told(), what)
            assertNull(record.undo(refused.told().single()), what)
        }
    }

    @Test
    fun `a newer weight that was refused too leaves a way back to both`() {
        val both = refused.does(weight(3_200, hoursAgo(1), id = "lower"), hoursAgo(1)).saysNo(now)
        assertEquals(listOf("lower", "low"), both.told().map { it.weight.id })
        for (told in both.told()) {
            val asked = both.with(assertNotNull(both.undo(told)).stored("ann", now))
            assertEquals(told.weight.id, asked.weightQuestion?.weightId)
            assertEquals(3_700, asked.used())
        }
    }

    @Test
    fun `a no that changed the food is told about once, as a change of food`() {
        val yes = waiting.does(waiting.weighing("low").decided(true), hoursAgo(2))
        val no = yes.does(yes.weighing("low").decided(false), hoursAgo(1))
        assertEquals(WeightEvent.REFUSED, assertIs<PlanChange.ByWeight>(no.recentChanges(today, now).last()).event)
        assertEquals(emptyList(), no.told())
        val pinned = no.copy(settings = no.settings + setting(Amount.Pinned(500), dayOld(60)))
        assertEquals(emptyList(), pinned.told())
    }

    private val lateOne =
        weight(3_800, dayOld(88), id = "late", created = hoursAgo(5)).copy(usedBefore = emptyList())

    @Test
    fun `a no that lets a weight in that was entered late is told about, whether the food changed or not`() {
        val held = waiting.copy(weights = waiting.weights + lateOne)
        assertEquals(3_700, held.used())
        val no = held.saysNo()
        assertEquals(3_800, no.used())
        val change = assertIs<PlanChange.ByWeight>(no.recentChanges(today, now).single())
        assertEquals("low", change.weight.id)
        val pinned = held.copy(settings = held.settings + setting(Amount.Pinned(500), dayOld(60))).saysNo()
        val told = pinned.told().single()
        assertEquals(3_800, told.inUseGrams)
        assertNull(pinned.undo(told))
    }

    @Test
    fun `undo is not offered when the notice no longer says how it is`() {
        val told = refused.told().single()
        val moved =
            refused.does(refused.weighing("low").run { copy(measuredAt = measuredAt.minusSeconds(60)) }, now, "bo")
        assertNull(moved.undo(told))
        assertNull(moved.told().single().by)
        assertNotNull(moved.undo(moved.told().single()))
        val other = refused.does(refused.weighing("used").copy(grams = 3_720), now)
        assertNull(other.undo(told))
        assertEquals(3_720, other.told().single().inUseGrams)
    }

    @Test
    fun `a no without a note of what was used is left to the other notice`() {
        val unknown = refused.copy(weights = refused.weights.map { it.copy(usedBefore = null) })
        assertEquals(emptyList(), unknown.told())
        assertIs<PlanChange.WeightChanged>(unknown.recentChanges(today, now).single())
    }

    @Test
    fun `closing it leaves what the food was before all changes alone`() {
        val before = refused.copy(settings = refused.settings + setting(Amount.Calculated(-10), hoursAgo(3)))
        val record = before.copy(settings = before.settings + setting(Amount.Calculated(-20), now))
        val changes = record.recentChanges(today, now)
        val open = changes.filterNot { it is PlanChange.WeightNotUsed }
        assertNotEquals(changes, open)
        assertEquals(record.foodsBefore(changes, today, now), record.foodsBefore(open, today, now))
    }

    @Test
    fun `whatever is stored, a no is always told about, and undo only asks`() {
        var undone = 0
        var byFood = 0
        for (seed in 1..6_000) {
            val random = Random(seed)
            val weights =
                List(2 + random.nextInt(4)) {
                    val day = 80 + random.nextInt(10)
                    weight(
                        grams = 2_500 + random.nextInt(60) * 50,
                        measured = dayOld(day, random.nextInt(24)),
                        created = dayOld(day + random.nextInt(2), random.nextInt(24)),
                        use = random.nextBoolean().takeIf { random.nextInt(5) == 0 },
                        deleted = random.nextInt(8) == 0,
                        id = "w$it",
                    )
                }
            val range = AdultWeight(7_000, 9_000)
            val asked = fedPuppy(range).copy(weights = weights)
            val id = asked.weightQuestion?.weightId ?: continue
            val no = asked.saysNo()
            val told = no.told().find { it.weight.id == id }
            if (told == null) {
                val changes = no.recentChanges(today, now).filterIsInstance<PlanChange.ByWeight>()
                assertTrue(changes.any { it.weight.id == id && it.event == WeightEvent.REFUSED }, "Seed $seed")
                byFood++
                continue
            }
            val change = no.undo(told) ?: continue
            val again = no.with(change.stored("bo", now))
            assertEquals(told.question, again.weightQuestion, "Seed $seed")
            assertEquals(no.used(), again.used(), "Seed $seed")
            assertEquals(asked.weights.uses(), again.weights.uses(), "Seed $seed")
            undone++
        }
        assertTrue(undone > 1_000 && byFood > 10, "Only $undone undone and $byFood by food")
    }

    private fun List<Weight>.uses() = map { it.use }
}
