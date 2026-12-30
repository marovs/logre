package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.Weight
import logre.domain.dog.decided
import logre.domain.dog.with
import logre.domain.fedPuppy
import logre.domain.setting
import logre.domain.weighing
import logre.domain.weight
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ann's phone gets what Bo changed long before. */
class LateChangeTest {
    private val today = born.plusDays(92)
    private val now = dayOld(92)
    private val puppy = fedPuppy()

    private fun hoursAgo(hours: Long) = now - Duration.ofHours(hours)

    private fun hoursOn(hours: Long) = now + Duration.ofHours(hours)

    private fun DogRecord.food() = foodOn(today).foods

    private fun DogRecord.plus(
        value: SettingValue,
        at: Instant,
        by: String = "bo",
    ) = copy(settings = settings + setting(value, at).copy(updatedBy = by))

    private fun first(record: DogRecord) = assertNotNull(null.with(record, "ann", now, isCurrent = true))

    private fun KnownChanges.with(
        record: DogRecord,
        at: Instant = now,
    ) = assertNotNull(with(record, "ann", at, isCurrent = true))

    private fun DogRecord.knowing(known: KnownChanges) = copy(cameLate = known.cameLate)

    /** The record on Ann's phone, which had this one. */
    private fun DogRecord.gets(
        after: DogRecord,
        at: Instant = now,
    ) = after.knowing(first(this).with(after, at))

    private fun DogRecord.told(at: Instant = now) = recentChanges(today, at)

    @Test
    fun `a late change is told about for two days from when it came, with the time when it was made`() {
        for (hours in listOf(24L, 47L, 60L, 24L * 90)) {
            val record = puppy.copy(settings = puppy.settings.map { it.copy(effectiveFrom = born.dayBefore()) })
            val after = record.gets(record.plus(Amount.Pinned(400), hoursAgo(hours)))
            val change = assertIs<PlanChange.BySetting>(after.told().single())
            assertEquals("bo" to hoursAgo(hours), change.by to change.at)
            assertEquals(record.food() to after.food(), change.before to change.after)
            assertEquals(now, after.cameLateAt(change))
            assertEquals(1, after.told(hoursOn(47)).size)
            assertEquals(0, after.told(hoursOn(48)).size)
        }
    }

    private fun LocalDate.dayBefore() = minusDays(1).atStartOfDay(puppy.householdZone).toInstant()

    @Test
    fun `a change that comes the same day is told about for two days from when it was made`() {
        val after = puppy.gets(puppy.plus(Amount.Pinned(400), hoursAgo(23)))
        assertNull(after.cameLateAt(after.told().single()))
        assertEquals(1, after.told(hoursOn(24)).size)
        assertEquals(0, after.told(hoursOn(25)).size)
    }

    @Test
    fun `a new phone tells only what is less than two days old, and a read from its own copy is no beginning`() {
        val record = puppy.plus(Amount.Pinned(400), hoursAgo(60)).does(weight(3_900, hoursAgo(50)), hoursAgo(50), "bo")
        assertNull(null.with(record, "ann", now, isCurrent = false))
        assertEquals(CameLate(), first(record).cameLate)
        assertEquals(emptyList(), record.knowing(first(record)).told())
        val recent = record.plus(Amount.Pinned(450), hoursAgo(30))
        assertEquals(1, recent.knowing(first(recent)).told().size)
    }

    @Test
    fun `a read from the copy counts once the phone knows something, and the answer from the server adds nothing`() {
        val after = puppy.plus(Amount.Pinned(400), hoursAgo(60))
        val copy = assertNotNull(first(puppy).with(after, "ann", now, isCurrent = false))
        assertEquals(1, after.knowing(copy).told().size)
        assertEquals(copy, copy.with(after, hoursOn(5)))
        assertEquals(copy, copy.with(puppy, hoursOn(5)))
    }

    @Test
    fun `what the person did on this phone is never late`() {
        val own = puppy.plus(Amount.Pinned(400), hoursAgo(60), by = "ann")
        assertEquals(emptyList(), puppy.gets(own).told())
        val weighed = puppy.does(weight(3_900, hoursAgo(60)), hoursAgo(60), by = "ann")
        assertEquals(emptyList(), puppy.gets(weighed).told())
        assertEquals(1, puppy.gets(puppy.plus(Amount.Pinned(400), hoursAgo(1), by = "ann")).told().size)
    }

    @Test
    fun `undo of a late setting gives the food it says, also from the record without what came late`() {
        val after = puppy.gets(puppy.plus(Amount.Pinned(400), hoursAgo(60)))
        val change = assertIs<PlanChange.BySetting>(after.told().single())
        for (record in listOf(after, after.copy(cameLate = CameLate()))) {
            val undone = assertNotNull(record.undo(change, today, now))
            assertEquals(puppy.food(), record.copy(settings = record.settings.replacing(undone)).food())
        }
        assertEquals(listOf(change.id), after.undoable(today, now).changes.map { it.id })
    }

    @Test
    fun `undo of a late weight gives the weight from before, and a deleted one can be restored where it was`() {
        val new = puppy.gets(puppy.does(weight(3_900, hoursAgo(60), id = "new"), hoursAgo(60), "bo"))
        val change = assertIs<PlanChange.ByWeight>(new.told().single())
        assertEquals(puppy.food(), new.with(assertNotNull(new.undo(change))).food())
        val known = puppy.does(weight(3_900, hoursAgo(90), id = "new"), hoursAgo(90))
        val deleted = known.gets(known.does(known.weighing("new").copy(deleted = true), hoursAgo(60), "bo"))
        assertEquals(WeightEvent.DELETED, assertIs<PlanChange.ByWeight>(deleted.told().single()).event)
        assertEquals(setOf("new"), deleted.undoable(today, now).deletedIds)
    }

    @Test
    fun `a food change that was stopped long ago has no undo, because it would have come further`() {
        val running =
            FoodMix(
                listOf(
                    FoodPart(
                        "dry",
                        100,
                        logre.domain.dog.FoodChange
                            .Running("wet", today.minusDays(5), 10),
                    ),
                ),
            )
        val known = puppy.plus(running, hoursAgo(120), by = "ann")
        val stopped = known.gets(known.plus(FoodMix(listOf(FoodPart("dry", 100))), hoursAgo(60)))
        val change = assertIs<PlanChange.BySetting>(stopped.told().single())
        assertNull(stopped.undo(change, today, now))
    }

    @Test
    fun `changes that take each other back before they come are not told about`() {
        val there = puppy.plus(Amount.Calculated(-10), hoursAgo(60))
        val back = there.plus(Amount.Calculated(0), hoursAgo(50))
        assertEquals(puppy.food(), back.food())
        assertEquals(emptyList(), puppy.gets(back).told())
        val first = first(puppy).with(there)
        val second = first.with(back, now + Duration.ofSeconds(3))
        assertEquals(emptyList(), back.knowing(second).told(now + Duration.ofSeconds(3)))
        assertEquals(1, back.knowing(first.with(back, hoursOn(1))).told(hoursOn(1)).size)
    }

    @Test
    fun `what comes after it with an older time than it came is placed after it`() {
        val first = puppy.plus(Amount.Pinned(400), hoursAgo(60))
        val second = first.plus(Amount.Pinned(450), hoursAgo(10))
        val known = first(puppy).with(first).with(second, now + Duration.ofMinutes(5))
        val record = second.knowing(known)
        val told = assertIs<PlanChange.BySetting>(record.told(now + Duration.ofMinutes(5)).single())
        assertEquals(Amount.Pinned(450), told.setting.value)
        assertEquals(now + Duration.ofMinutes(5), record.cameLateAt(told))
        assertEquals(puppy.food(), record.foodsBefore(listOf(told), today, now + Duration.ofMinutes(5)))
    }

    @Test
    fun `after weeks away only the newest weight is told about, with what the dog got before all of them`() {
        val weights = listOf(3_600 to 480L, 3_750 to 312L, 3_900 to 144L)
        val after =
            weights.fold(
                puppy,
            ) { record, (grams, hours) -> record.does(weight(grams, hoursAgo(hours)), hoursAgo(hours), "bo") }
        val record = puppy.gets(after)
        val change = assertIs<PlanChange.ByWeight>(record.told().single())
        assertEquals(3_900, change.weight.grams)
        assertEquals(3_470 to puppy.food(), change.usedBefore.grams to change.before)
        assertNull(record.foodsBefore(listOf(change), today, now))
    }

    @Test
    fun `a clock that was ahead when the change came is put right`() {
        val after = puppy.plus(Amount.Pinned(400), hoursAgo(1))
        val known = first(puppy).with(after, hoursOn(72))
        assertEquals(1, after.knowing(known).told(hoursOn(72)).size)
        val right = known.with(after, now)
        assertEquals(1, after.knowing(right).told(hoursOn(47)).size)
        assertEquals(0, after.knowing(right).told(hoursOn(48)).size)
        assertEquals(right, right.with(after, now))
    }

    @Test
    fun `a change from a clock that is ahead is told about as before`() {
        val after = puppy.gets(puppy.plus(Amount.Pinned(400), hoursOn(72)))
        assertEquals(CameLate(), after.cameLate)
        assertEquals(1, after.told().size)
    }

    @Test
    fun `what came long ago is forgotten, but not that the phone has had it`() {
        val after = puppy.plus(Amount.Pinned(400), hoursAgo(60))
        val later = first(puppy).with(after).with(after, hoursOn(49))
        assertEquals(CameLate(), later.cameLate)
        assertEquals(later, later.with(after, hoursOn(50)))
    }

    @Test
    fun `no amount follows what came late`() {
        val after =
            puppy
                .does(
                    weight(3_900, hoursAgo(60)),
                    hoursAgo(60),
                    "bo",
                ).plus(Amount.Calculated(-10), hoursAgo(50))
        val late = puppy.gets(after)
        assertTrue(late.cameLate.at.isNotEmpty())
        assertEquals(after.plan(today), late.plan(today))
        assertEquals(after.review, late.review)
    }

    private fun Random.change(
        record: DogRecord,
        at: Instant,
        by: String,
    ): DogRecord {
        val old = record.weights.random(this)
        return when (nextInt(6)) {
            0 -> record.does(weight(listOf(3_600, 3_900, 4_100).random(this), at, id = "$by@$at"), at, by)
            1 -> record.does(old.copy(grams = listOf(3_600, 3_900, 4_100).random(this)), at, by)
            2 -> record.does(old.decided(nextBoolean()), at, by)
            else -> {
                val values =
                    listOf(
                        Amount.Calculated(0),
                        Amount.Calculated(-10),
                        Amount.Pinned(400),
                        AdultWeight(9_000, 10_000),
                        LifeStage.Adult(8_000, Activity.LOW),
                        FoodMix(listOf(FoodPart("dry", 100))),
                        TreatShare(5),
                    )
                record.copy(
                    settings =
                        record.settings + setting(values.random(this), at, id = "$by@$at").copy(updatedBy = by),
                )
            }
        }
    }

    /** Only the fields that Bo changed, and his stamp. */
    private fun Weight.under(
        before: Weight,
        bos: Weight,
    ) = if (bos == before) {
        this
    } else {
        copy(
            grams = if (bos.grams == before.grams) grams else bos.grams,
            decision = if (bos.decision == before.decision) decision else bos.decision,
            decidedAt = if (bos.decision == before.decision) decidedAt else bos.decidedAt,
            usedBefore = if (bos.usedBefore == before.usedBefore) usedBefore else bos.usedBefore,
            changedAt = bos.changedAt,
            changedBy = bos.changedBy,
        )
    }

    /** What the server has once Bo's changes have come on top of Ann's. */
    private fun merged(
        first: DogRecord,
        anns: DogRecord,
        bos: DogRecord,
    ): DogRecord {
        val (old, new) = bos.weights.partition { weight -> first.weights.any { it.id == weight.id } }
        val weights =
            anns.weights.map { weight ->
                old.find { it.id == weight.id }?.let { weight.under(first.weighing(it.id), it) } ?: weight
            }
        return anns.copy(
            weights = weights + new,
            settings = anns.settings + bos.settings.filter { it !in first.settings },
        )
    }

    @Test
    fun `there is always a notice from the other phone when what comes late changes the food`() {
        val (different, same) = AtomicInteger() to AtomicInteger()
        (0 until 20_000).toList().parallelStream().forEach { seed ->
            val random = Random(seed)

            fun changes(
                offset: Duration,
                by: String,
                most: Int,
                hours: LongRange,
            ) = (0 until random.nextInt(1, most + 1))
                .map { hours.random(random) }
                .distinct()
                .sortedDescending()
                .fold(puppy) { record, ago -> random.change(record, hoursAgo(ago) + offset, by) }
            val anns = if (random.nextBoolean()) puppy else changes(Duration.ofMinutes(30), "ann", 2, 1L..100L)
            val bos = changes(Duration.ZERO, "bo", 3, 30L..160L)
            val after = merged(puppy, anns, bos)
            val record = after.knowing(first(anns).with(after))
            val told = record.told()
            if (anns.food() != after.food()) {
                different.incrementAndGet()
                assertTrue(told.any { it.by == "bo" }, "$seed $told\n${after.weights}\n${after.settings}")
            } else if (anns == puppy) {
                same.incrementAndGet()
                val claims =
                    told.filter {
                        it is PlanChange.ByWeight || (it is PlanChange.BySetting && it.isFoodChanged)
                    }
                assertEquals(emptyList(), claims, "$seed")
            }
            for (change in told.filterIsInstance<PlanChange.BySetting>()) {
                val undone = record.undo(change, today, now) ?: continue
                assertEquals(change.before, record.copy(settings = record.settings.replacing(undone)).food(), "$seed")
            }
            if (anns == puppy) {
                record.foodsBefore(told, today, now)?.let { assertEquals(puppy.food(), it, "$seed") }
            }
        }
        assertTrue(different.get() > 5_000 && same.get() > 500, "$different $same")
    }

    @Test
    fun `late changes of different kinds are each told about`() {
        val after = puppy.does(weight(3_900, hoursAgo(60)), hoursAgo(60), "bo").plus(TreatShare(10), hoursAgo(50))
        val record = puppy.gets(after)
        assertEquals(2, record.told().size)
        assertNotEquals(puppy.food(), after.food())
        assertEquals(puppy.food(), record.foodsBefore(record.told(), today, now))
    }
}
