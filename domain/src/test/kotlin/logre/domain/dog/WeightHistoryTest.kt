package logre.domain.dog

import logre.domain.born
import logre.domain.dayOld
import logre.domain.fedPuppy
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.WeightEvent
import logre.domain.food.foodsBefore
import logre.domain.food.recentChanges
import logre.domain.food.undo
import logre.domain.weighing
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Random changes of weights, checked against what really happened and not against the notes. */
class WeightHistoryTest {
    private class Step(
        val at: Instant,
        val record: DogRecord,
        val changed: String?,
        val text: String,
    )

    private val today = born.plusDays(100)

    private fun DogRecord.food() = (plan(today) as? DayPlan.Calculated)?.foods?.map { it.grams }

    private fun DogRecord.used() = review?.inUse

    private fun Random.change(
        record: DogRecord,
        now: Instant,
        id: String,
    ): Weight {
        val old = record.weights.random(this)
        val near = old.grams + nextInt(-2, 3) * 5
        val kilos = listOf(3_000, 3_300, 3_700, 3_900, 4_000, 4_200, 4_300, near, near, near)
        val daysAgo = if (nextInt(4) == 0) nextLong(1, 9) else 0
        return when (nextInt(8)) {
            0, 1, 2 -> weight(kilos.random(this), now - Duration.ofDays(daysAgo), now, id = id)
            3 -> old.copy(grams = kilos.random(this))
            4 -> old.copy(deleted = !old.deleted)
            5 -> old.decided(true)
            6 -> old.decided(false)
            else -> old.copy(measuredAt = old.measuredAt - Duration.ofDays(nextLong(-1, 3)))
        }
    }

    private fun history(seed: Int): List<Step> {
        val random = Random(seed)
        val first = weight(3_700 + random.nextInt(4) * 100, dayOld(80), id = "w0").copy(usedBefore = emptyList())
        val steps = mutableListOf(Step(dayOld(90), fedPuppy().copy(weights = listOf(first)), null, "$seed"))
        for (n in 1..10) {
            val last = steps.last()
            val now = last.at + Duration.ofMinutes(random.nextLong(1, 60 * 14))
            val changed = random.change(last.record, now, "w$n")
            if (changed == last.record.weights.find { it.id == changed.id }) continue
            val change = last.record.changeWeight(changed) ?: continue
            val next = last.record.with(change.stored(listOf("ann", "bo").random(random), now))
            val what = "${changed.id} ${changed.grams} deleted=${changed.deleted} use=${changed.use}"
            steps += Step(now, next, changed.id, "${last.text}\n$what -> ${next.used()?.grams}")
        }
        return steps
    }

    private fun Step.told() = record.recentChanges(today, at).filterIsInstance<PlanChange.ByWeight>()

    private fun Weight?.state() = this?.takeUnless { it.deleted }?.let { listOf(it.grams, it.measuredAt, it.use) }

    private fun everyMoment(check: (List<Step>) -> Unit) {
        for (seed in 0 until 3_000) {
            val steps = history(seed)
            for (end in 2..steps.size) check(steps.take(end))
        }
    }

    @Test
    fun `there is always a notice when the food is another than two days ago`() =
        everyMoment { steps ->
            val now = steps.last()
            val then = steps.lastOrNull { it.at <= now.at - Duration.ofHours(48) } ?: steps.first()
            if (then.record.food() != now.record.food()) assertTrue(now.told().isNotEmpty(), now.text)
        }

    @Test
    fun `every notice has the food and the name of the change it is about`() =
        everyMoment { steps ->
            val now = steps.last()
            for (change in now.told()) {
                val index = steps.indexOfFirst { it.at == change.at }
                assertEquals(steps[index - 1].record.used()?.grams, change.usedBefore.grams, now.text)
                assertEquals(steps[index].changed, change.weight.id, now.text)
                assertEquals(steps[index].record.weighing(change.weight.id).changedBy, change.by, now.text)
            }
        }

    @Test
    fun `what a later change of the same weight took back is told about only when nothing else is`() {
        everyMoment { steps ->
            val now = steps.last()
            val told = now.told()
            for (change in told) {
                val index = steps.indexOfFirst { it.at == change.at }
                val id = change.weight.id
                val before = steps[index - 1].record
                val isTakenBack =
                    (index + 1 until steps.size).any {
                        val after = steps[it].record
                        steps[it].changed == id &&
                            after.weights.find { weight -> weight.id == id }.state() ==
                            before.weights.find { weight -> weight.id == id }.state() &&
                            after.used()?.grams == before.used()?.grams &&
                            steps[it - 1].record.used()?.grams != after.used()?.grams
                    }
                if (change.event == WeightEvent.NEW && change.weight.deleted) assertEquals(1, told.size, now.text)
                val isFull = change.weight.usedBefore?.size == 5
                if (isTakenBack && !isFull) assertEquals(1, told.size, now.text)
            }
        }
    }

    @Test
    fun `the food before all of it is what the dog got two days ago`() {
        var lines = 0
        everyMoment { steps ->
            val now = steps.last()
            val then = steps.lastOrNull { it.at <= now.at - Duration.ofHours(48) } ?: steps.first()
            val told = now.told()
            if (told.isEmpty() || now.record.weights.any { it.usedBefore?.size == 5 }) return@everyMoment
            val before = now.record.foodsBefore(told, today, now.at)?.map { it.grams }
            val single = told.singleOrNull()
            val food = then.record.food()
            if (before == null && single != null) {
                val said = listOf(single.before, single.after).map { foods -> foods?.map { it.grams } }
                assertTrue(food == null || food in said, now.text)
            } else {
                lines++
                assertEquals(food, before, now.text)
            }
        }
        assertTrue(lines > 1_000, "$lines")
    }

    @Test
    fun `undo puts back the food and never leaves a yes on a weight that wasn't in use`() {
        var undone = 0
        everyMoment { steps ->
            val now = steps.last()
            for (change in now.told()) {
                val undo = now.record.undo(change) ?: continue
                undone++
                val before = steps[steps.indexOfFirst { it.at == change.at } - 1].record
                val after = now.record.with(undo.stored("bo", now.at))
                assertEquals(before.food(), after.food(), now.text)
                val newYes = after.weights.filter { it.use == true && now.record.weighing(it.id).use != true }
                assertTrue(newYes.all { it.id == before.used()?.id }, "${now.text}\n$newYes")
            }
        }
        assertTrue(undone > 1_000, "$undone")
    }
}
