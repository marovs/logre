package logre.domain.food

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.dryAndWet
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.meal.served
import logre.domain.setting
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Random changes of settings and weights, checked against the food the dog really got. */
class PlanHistoryTest {
    private class Step(
        val at: Instant,
        val record: DogRecord,
        val by: String?,
        val text: String,
    )

    private val today = born.plusDays(100)

    private fun DogRecord.food() = (plan(today) as? DayPlan.Calculated)?.let { served(it.foods) }

    private fun Random.value(record: DogRecord): SettingValue {
        val kcal = (record.plan(today) as? DayPlan.Calculated)?.dailyKcal?.toInt() ?: 500
        return listOf(
            {
                listOf(
                    adult8kg,
                    AdultWeight(7_500, 8_500),
                    AdultWeight(6_000, 7_000),
                    AdultWeight(3_000, 3_600),
                ).random(this)
            },
            { listOf(LifeStage.Puppy, LifeStage.Puppy, LifeStage.Adult(8_000, Activity.LOW)).random(this) },
            {
                listOf(
                    Amount.Calculated(0),
                    Amount.Calculated(-10),
                    Amount.Pinned(kcal),
                    Amount.Pinned(450),
                ).random(this)
            },
            {
                listOf(
                    dryAndWet,
                    FoodMix(listOf(FoodPart("dry", 100))),
                    FoodMix(listOf(FoodPart("gone", 100))),
                ).random(this)
            },
            { TreatShare(listOf(0, 0, 5).random(this)) },
        ).random(this)()
    }

    private fun Random.next(
        last: Step,
        n: Int,
    ): Step? {
        val record = last.record
        val now = last.at + Duration.ofMinutes(nextLong(1, 60 * 16))
        val by = listOf("ann", "bo").random(this)
        if (nextInt(8) == 0) {
            val old = record.foods.random(this)
            val changed =
                when (nextInt(4)) {
                    0 -> old.copy(name = "New $n")
                    1 -> old.copy(deleted = !old.deleted)
                    else -> old.copy(kcalPerKg = old.kcalPerKg + 200)
                }.copy(updatedAt = now, updatedBy = by)
            val next = record.copy(foods = record.foods.map { if (it.id == old.id) changed else it })
            return Step(now, next, by, "${last.text}\n$now $by $changed -> ${next.food()?.map { it.grams }}")
        }
        if (nextInt(3) == 0) {
            val old = record.weights.random(this)
            val changed =
                when (nextInt(5)) {
                    0, 1 -> weight(listOf(3_300, 3_700, 3_900, 4_000, 4_200).random(this), now, id = "w$n")
                    2 -> old.copy(grams = listOf(3_300, 3_700, 3_900, 4_100).random(this))
                    3 -> old.copy(deleted = !old.deleted)
                    else -> old.decided(nextBoolean())
                }
            val change = record.changeWeight(changed)?.takeUnless { it.changesNothing } ?: return null
            val next = record.with(change.stored(by, now))
            val what = "$now $by ${changed.id} ${changed.grams} deleted=${changed.deleted} use=${changed.use}"
            return Step(
                now,
                next,
                by,
                "${last.text}\n$what -> ${next.review?.inUse?.grams} ${next.food()?.map { it.grams }}",
            )
        }
        val old = record.settings.filter { it.id.startsWith("s") && it.updatedAt > now - TOLD_FOR }.randomOrNull(this)
        val changed =
            if (old != null && nextInt(3) == 0) {
                old.undone(now).copy(updatedAt = now, updatedBy = by)
            } else {
                setting(value(record), now, id = "s$n").copy(updatedBy = by)
            }
        val next = record.copy(settings = record.settings.filter { it.id != changed.id } + changed)
        val what = "$now $by ${changed.id} ${changed.value} deleted=${changed.deletedAt != null}"
        return Step(
            now,
            next,
            by,
            "${last.text}\n$what -> ${next.review?.inUse?.grams} ${next.food()?.map { it.grams }}",
        )
    }

    private fun history(seed: Int): List<Step> {
        val random = Random(seed)
        val first = weight(3_700, dayOld(80), id = "w0").copy(usedBefore = emptyList())
        val start = fedPuppy().let { it.copy(weights = listOf(first), foods = it.foods + food("other", 3_000)) }
        val steps = mutableListOf(Step(dayOld(90), start, null, "$seed ${start.food()?.map { it.grams }}"))
        for (n in 1..10) random.next(steps.last(), n)?.let { steps += it }
        return steps
    }

    private fun everyMoment(check: (List<Step>) -> Unit) {
        (0 until SEEDS).toList().parallelStream().forEach { seed ->
            val steps = history(seed)
            for (end in 2..steps.size) check(steps.take(end))
        }
    }

    private fun List<Step>.twoDaysAgo() = lastOrNull { it.at <= last().at - TOLD_FOR } ?: first()

    private fun Step.told() = record.recentChanges(today, at)

    private fun DogRecord.isFull() = weights.any { it.usedBefore?.size == 5 }

    /** Only the last time a setting was taken back or restored is stored. */
    private fun List<Step>.isTakenBackTwice(): Boolean = timesTakenBack() > 1

    private fun List<Step>.timesTakenBack(): Int =
        zipWithNext()
            .flatMap { (before, after) ->
                after.record.settings.filter { new -> before.record.settings.any { it.id == new.id && it != new } }
            }.groupingBy { it.id }
            .eachCount()
            .maxOfOrNull { it.value } ?: 0

    @Test
    fun `there is always a notice when the food is another than two days ago`() {
        val different = AtomicInteger()
        everyMoment { steps ->
            val now = steps.last()
            if (now.record.isFull() || steps.twoDaysAgo().record.food() == now.record.food()) return@everyMoment
            different.incrementAndGet()
            assertTrue(now.told().isNotEmpty(), now.text)
        }
        assertTrue(different.get() > 1_000, "$different")
    }

    @Test
    fun `the food before all of it is what the dog got two days ago`() {
        val lines = AtomicInteger()
        everyMoment { steps ->
            val now = steps.last()
            if (now.record.isFull() || steps.isTakenBackTwice()) return@everyMoment
            val before = now.record.foodsBefore(now.told(), today, now.at) ?: return@everyMoment
            lines.incrementAndGet()
            assertEquals(steps.twoDaysAgo().record.food(), before, now.text)
        }
        assertTrue(lines.get() > 1_000, "$lines")
    }

    @Test
    fun `a single notice says what the dog got two days ago, or a line above it does`() {
        everyMoment { steps ->
            val now = steps.last()
            if (now.record.isFull() || steps.isTakenBackTwice()) return@everyMoment
            val only = now.told().singleOrNull() ?: return@everyMoment
            val then = steps.twoDaysAgo().record.food()
            val said =
                when (only) {
                    is PlanChange.BySetting -> listOf(only.before, only.after)
                    is PlanChange.ByWeight -> listOf(only.before, only.after)
                    else -> return@everyMoment
                }
            val line = now.record.foodsBefore(listOf(only), today, now.at)
            assertTrue(then == null || then in said || then == line || !now.isKnownSince(steps), now.text)
        }
    }

    /** A weight and what decides which weights to trust have both changed, or a setting was restored. */
    private fun Step.isKnownSince(steps: List<Step>): Boolean {
        val first = steps.first { it.at > at - TOLD_FOR && it.by != null }
        return record.foodJustBefore(first.at, today) != null
    }

    @Test
    fun `the food before a change is what the dog got just before it, or at least once in those two days`() {
        val exact = AtomicInteger()
        val earlier = AtomicInteger()
        everyMoment { steps ->
            val now = steps.last()
            for (change in now.told()) {
                val before =
                    when (change) {
                        is PlanChange.BySetting -> if (change.isKeptByLater) change.before else continue
                        is PlanChange.ByWeight -> if (change.isKeptByLater) change.before else continue
                        else -> continue
                    }
                assertTrue(before != now.record.food(), "${now.text}\n$change")
                val index = steps.indexOfFirst { it.at == change.at }
                if (steps[index - 1].record.food() == before) {
                    exact.incrementAndGet()
                    continue
                }
                earlier.incrementAndGet()
                val given = steps.subList(steps.indexOf(steps.twoDaysAgo()), index).map { it.record.food() }
                assertTrue(before in given, "${now.text}\n$change")
            }
        }
        assertTrue(exact.get() > 100 && earlier.get() * 20 < exact.get(), "$exact $earlier")
    }

    @Test
    fun `no notice says that the food has changed when it never did`() =
        everyMoment { steps ->
            val now = steps.last()
            val since = steps.drop(steps.indexOf(steps.twoDaysAgo()))
            if (since.any { it.record.food() != now.record.food() }) return@everyMoment
            for (change in now.told()) {
                assertTrue(change !is PlanChange.BySetting || !change.isFoodChanged, "${now.text}\n$change")
            }
        }

    @Test
    fun `undo is offered only when it gives the food in the notice`() {
        val undone = AtomicInteger()
        everyMoment { steps ->
            val now = steps.last()
            for (change in now.told().filterIsInstance<PlanChange.BySetting>()) {
                val taken = now.record.copy(settings = now.record.settings.replacing(change.setting.undone(now.at)))
                val setting = now.record.undo(change, today, now.at)
                if (setting == null) {
                    assertTrue(change.before == null || taken.food() != change.before, now.text)
                    continue
                }
                undone.incrementAndGet()
                assertEquals(change.before, taken.food(), now.text)
                assertEquals(change.setting.undone(now.at), setting)
            }
        }
        assertTrue(undone.get() > 1_000, "$undone")
    }

    @Test
    fun `every notice has the name of the person who made the change`() =
        everyMoment { steps ->
            val now = steps.last()
            for (change in now.told()) assertEquals(steps.first { it.at == change.at }.by, change.by, now.text)
        }

    @Test
    fun `nothing is told about while the food has been the same all along`() {
        val known = AtomicInteger()
        everyMoment { steps ->
            val now = steps.last()
            val since = steps.drop(steps.indexOf(steps.twoDaysAgo()))
            if (since.any {
                    it.record.food() != now.record.food() ||
                        !it.hasOnlySettingsAfter(
                            steps,
                        )
                }
            ) {
                return@everyMoment
            }
            known.incrementAndGet()
            assertEquals(emptyList(), now.told(), now.text)
        }
        assertTrue(known.get() > 100, "$known")
    }

    private fun Step.hasOnlySettingsAfter(steps: List<Step>) =
        steps.timesTakenBack() == 0 &&
            record.weights == steps.last().record.weights &&
            record.foods == steps.last().record.foods

    private companion object {
        const val SEEDS = 500
    }
}
