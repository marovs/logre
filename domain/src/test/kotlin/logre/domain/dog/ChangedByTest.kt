package logre.domain.dog

import logre.domain.fedPuppy
import logre.domain.food.Food
import logre.domain.food.FoodKind
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangedByTest {
    private val opened = Instant.parse("2026-12-28T17:00:00Z")
    private val stored = fedPuppy()

    private fun at(seconds: Long) = opened.plusSeconds(seconds)

    private fun DogRecord.amount(
        percent: Int,
        by: String,
        at: Instant,
    ) = copy(settings = settings + Setting("$by$at", Amount.Calculated(percent), at, at, updatedBy = by))

    private fun DogRecord.food(change: Food.() -> Food) =
        copy(
            foods =
                foods.map {
                    if (it.id ==
                        "dry"
                    ) {
                        it.change()
                    } else {
                        it
                    }
                },
        )

    private val myDate = stored.dog.birthDate.minusDays(1)
    private val theirDate = stored.dog.birthDate.minusDays(20)
    private val nothing = emptySet<Versioned>()

    private fun DogRecord.amountChangedBy(before: DogRecord) = settingChangedBy(before, nothing, "ann") { it is Amount }

    private fun DogRecord.dry() = foods.first { it.id == "dry" }

    @Test
    fun `a setting is changed by whoever stored the new one`() {
        assertEquals(ChangedBy.SOMEBODY_ELSE, stored.amount(-10, "bo", at(1)).amountChangedBy(stored))
        assertEquals(ChangedBy.MYSELF, stored.amount(-10, "ann", at(1)).amountChangedBy(stored))
    }

    @Test
    fun `an own setting that is gone was never saved, and one that somebody else stored since is still told about`() {
        val before = stored.amount(-10, "ann", at(-1))
        assertEquals(ChangedBy.NOBODY, stored.amountChangedBy(before))
        assertEquals(ChangedBy.SOMEBODY_ELSE, stored.amount(5, "bo", at(1)).amountChangedBy(before))
        assertEquals(
            ChangedBy.SOMEBODY_ELSE,
            before.amount(5, "bo", at(1)).amount(6, "ann", at(2)).amountChangedBy(before),
        )
    }

    @Test
    fun `a setting that somebody else took back is theirs, although an older one of mine is in force again`() {
        val before = stored.amount(-10, "ann", at(-9)).amount(5, "bo", at(-8))
        val now =
            before.copy(
                settings =
                    before.settings.map {
                        if (it.updatedAt ==
                            at(-8)
                        ) {
                            it.copy(deletedAt = at(1), updatedAt = at(1))
                        } else {
                            it
                        }
                    },
            )
        assertEquals(Amount.Calculated(-10), now.amount)
        assertEquals(ChangedBy.SOMEBODY_ELSE, now.amountChangedBy(before))
    }

    @Test
    fun `other settings are nobody's reason`() =
        assertEquals(
            ChangedBy.NOBODY,
            stored
                .copy(
                    settings = stored.settings + Setting("x", LifeStage.Puppy, at(1), at(1), updatedBy = "bo"),
                ).amountChangedBy(stored),
        )

    @Test
    fun `an own setting that is back at what it was built on was lost, and one with any other version was changed`() {
        val theirs = stored.amount(5, "bo", at(-9))
        val old = theirs.settings.last()

        fun back(
            at: Instant,
            by: String,
        ) = theirs.copy(settings = stored.settings + old.copy(deletedAt = at, updatedAt = at, updatedBy = by))
        val undone = back(at(-1), "ann")
        val under = setOf(old)
        assertEquals(ChangedBy.NOBODY, theirs.settingChangedBy(undone, under, "ann") { it is Amount })
        assertEquals(
            ChangedBy.SOMEBODY_ELSE,
            back(at(-5), "bo").settingChangedBy(undone, under, "ann") { it is Amount },
        )
    }

    @Test
    fun `a food is lost when it is back at what it was built on, whoever made that`() {
        val theirs = stored.food { copy(name = "Theirs", updatedAt = at(-9), updatedBy = "bo") }
        val mine = theirs.food { copy(name = "Mine", updatedAt = at(-1), updatedBy = "ann") }
        val under = setOf(theirs.dry())
        assertEquals(ChangedBy.NOBODY, theirs.foodChangedBy(mine, under, "ann", "dry"))
        assertEquals("Theirs", mine.dry().asItCame(theirs.dry(), under).name)
    }

    @Test
    fun `a food that arrives with an older time than mine was changed by somebody else`() {
        val old = stored.food { copy(updatedAt = at(-9), updatedBy = "bo") }
        val mine = old.food { copy(name = "Mine", updatedAt = at(-1), updatedBy = "ann") }
        val under = setOf(old.dry())
        for (time in listOf(at(-5), at(1))) {
            val late = mine.food { copy(kcalPerKg = 3_900, updatedAt = time, updatedBy = "bo") }
            assertEquals(ChangedBy.SOMEBODY_ELSE, late.foodChangedBy(mine, under, "ann", "dry"))
            assertEquals(mine.dry(), mine.dry().asItCame(late.dry(), under))
        }
    }

    @Test
    fun `what somebody else changed under my change that waits for an answer is theirs, although it has my stamp`() {
        val under = setOf(stored.dry(), stored.dog)
        val mine =
            stored.food { copy(name = "Mine", updatedAt = at(-1), updatedBy = "ann") }.run {
                copy(dog = dog.copy(name = "Mine", changedAt = at(-1), changedBy = "ann"))
            }
        val theirs = mine.food { copy(kcalPerKg = 4_200) }.run { copy(dog = dog.copy(birthDate = theirDate)) }
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.foodChangedBy(mine, under, "ann", "dry"))
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.birthDateChangedBy(mine, under, "ann"))
        val again = theirs.food { copy(updatedAt = at(1)) }.run { copy(dog = dog.copy(changedAt = at(1))) }
        assertEquals(ChangedBy.MYSELF, again.foodChangedBy(mine, under, "ann", "dry"))
        assertEquals(ChangedBy.MYSELF, again.birthDateChangedBy(mine, under, "ann"))
    }

    @Test
    fun `the same goes for the dog, and for its settings`() {
        val mine =
            stored.copy(dog = stored.dog.copy(birthDate = myDate, changedAt = at(-1), changedBy = "ann")).run {
                copy(
                    settings =
                        settings + Setting("range", AdultWeight(6_000, 9_000), at(-1), at(-1), updatedBy = "ann"),
                )
            }
        val under = setOf(stored.dog)
        val lost = mine.asItCame(stored, under, "ann")
        assertEquals(stored.dog.birthDate to stored.adultWeight, lost.dog.birthDate to lost.adultWeight)
        assertEquals(ChangedBy.NOBODY, stored.birthDateChangedBy(mine, under, "ann"))
        val came = mine.asItCame(mine, under, "ann")
        assertEquals(mine.dog to mine.adultWeight, came.dog to came.adultWeight)
        for (time in listOf(at(-5), at(1))) {
            val theirs = mine.copy(dog = mine.dog.copy(birthDate = theirDate, changedAt = time, changedBy = "bo"))
            assertEquals(mine.dog, mine.asItCame(theirs, under, "ann").dog)
            assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.birthDateChangedBy(mine, under, "ann"))
        }
    }

    @Test
    fun `everything shown in a correction is stored when the one before it was lost, and only then`() {
        val old = Weight("w", 3_470, at(-90), at(-90), changedBy = "bo")
        val shown = old.copy(grams = 3_600, changedAt = at(-1), changedBy = "ann")
        val under = setOf(old)
        assertEquals(3_600, old.corrected(shown, 3_600, at(-50), under).grams)
        for (time in listOf(at(-5), at(1))) {
            val theirs = shown.copy(grams = 3_400, changedAt = time, changedBy = "bo")
            assertEquals(3_400, theirs.corrected(shown, 3_600, at(-50), under).grams)
        }
    }

    private fun DogRecord.first(change: Weight.() -> Weight) =
        copy(weights = listOf(weights.first().change()) + weights.drop(1))

    @Test
    fun `a weight was changed by somebody else, by me or by nobody, whatever its time says`() {
        val shown = stored.first { copy(grams = 3_600, changedAt = at(-1), changedBy = "ann") }.weights.first()
        val under = setOf(stored.weights.first())

        fun by(change: Weight.() -> Weight) = stored.first { shown.change() }.weightChangedBy(shown, under, "ann")
        for (time in listOf(at(-5), at(1))) {
            val theirs =
                listOf<Weight.() -> Weight>(
                    { copy(grams = 3_700) },
                    { copy(measuredAt = measuredAt.minusSeconds(86_400)) },
                    { copy(deleted = true) },
                    { copy(decision = WeightDecision(false, grams)) },
                )
            for (change in theirs) {
                assertEquals(ChangedBy.SOMEBODY_ELSE, by { change().copy(changedAt = time, changedBy = "bo") })
            }
        }
        assertEquals(ChangedBy.MYSELF, by { copy(grams = 3_700, changedAt = at(1)) })
        assertEquals(ChangedBy.SOMEBODY_ELSE, by { copy(grams = 3_700) })
        assertEquals(ChangedBy.NOBODY, stored.weightChangedBy(shown, under, "ann"))
    }

    /** Ann changes the day, and then the figure. The second change is lost, and what Bo stored is under the first. */
    @Test
    fun `what somebody else stored under my first change is kept when my second was lost`() {
        val old = Weight("w", 3_470, at(-90), at(-90), changedBy = "bo")
        val first = old.copy(measuredAt = at(-80), changedAt = at(-2), changedBy = "ann")
        val shown = first.copy(grams = 3_600, changedAt = at(-1))
        val under = setOf(old, first)
        assertEquals(3_600, first.corrected(shown, 3_600, at(-50), under).grams)
        val theirs = first.copy(grams = 3_550)
        assertEquals(3_550, theirs.corrected(shown, 3_600, at(-50), under).grams)
        assertEquals(3_700, theirs.corrected(shown, 3_700, at(-50), under).grams)
        assertEquals(3_550, theirs.corrected(shown, 3_600, at(-50), under + theirs).grams)
    }

    @Test
    fun `my lost figure is still stored when somebody else has only touched something else in the same weight`() {
        val old = Weight("w", 3_470, at(-90), at(-90), changedBy = "bo")
        val first = old.copy(grams = 3_500, changedAt = at(-3), changedBy = "ann")
        val shown = first.copy(grams = 3_600, changedAt = at(-1))
        val under = setOf(old, first)
        val approved = first.copy(decision = WeightDecision(true, 3_470), decidedAt = at(-4))
        val moved = first.copy(measuredAt = at(-95))
        val noted = first.copy(usedBefore = listOf(UsedBefore(3_400, "bo", at(-4))))
        for (theirs in listOf(approved, moved, noted)) {
            val stored = theirs.corrected(shown, 3_600, shown.measuredAt, under)
            assertEquals(theirs.copy(grams = 3_600), stored)
        }
    }

    /** Ann changes the name, the energy and the kind of a food, in that order. */
    private val threeInARow =
        listOf<Food.() -> Food>({ copy(name = "First") }, { copy(kcalPerKg = 3_900) }, { copy(kind = FoodKind.WET) })

    private fun Food.after(accepted: Set<Int>) =
        threeInARow.foldIndexed(this) { index, food, change ->
            if (index in accepted) food.change().copy(updatedAt = at(index - 9L), updatedBy = "ann") else food
        }

    @Test
    fun `whichever of my three changes are refused, nobody else is blamed`() {
        val (none, one, two, all) =
            listOf(
                setOf(),
                setOf(0),
                setOf(0, 1),
                setOf(0, 1, 2),
            ).map { stored.dry().after(it) }
        val under = setOf(none, one, two)
        val shown = stored.food { all }
        for (accepted in listOf(setOf(), setOf(0), setOf(1), setOf(2), setOf(0, 1), setOf(0, 2), setOf(1, 2))) {
            val now = stored.dry().after(accepted)
            assertEquals(ChangedBy.NOBODY, stored.food { now }.foodChangedBy(shown, under, "ann", "dry"), "$accepted")
            if (2 !in accepted) assertEquals(now.kind, all.asItCame(now, under).kind, "$accepted")
        }
        val theirs = stored.dry().after(setOf(1)).copy(name = "Theirs")
        assertEquals(ChangedBy.SOMEBODY_ELSE, stored.food { theirs }.foodChangedBy(shown, under, "ann", "dry"))
        assertEquals("First" to FoodKind.DRY, all.asItCame(theirs, under).run { name to kind })
    }

    @Test
    fun `the same goes for a food and the dog, and what somebody else changed is said to be theirs`() {
        val first =
            stored.food { copy(name = "First", updatedAt = at(-2), updatedBy = "ann") }.run {
                copy(dog = dog.copy(name = "First", changedAt = at(-2), changedBy = "ann"))
            }
        val shown =
            first.food { copy(kcalPerKg = 3_900, updatedAt = at(-1)) }.run {
                copy(dog = dog.copy(breed = "Mine", birthDate = myDate, changedAt = at(-1)))
            }
        val under = setOf(stored.dry(), stored.dog, first.dry(), first.dog)
        assertEquals(3_800, shown.dry().asItCame(first.dry(), under).kcalPerKg)
        assertEquals(first.dog.breed, shown.asItCame(first, under, "ann").dog.breed)
        assertEquals(ChangedBy.NOBODY, first.foodChangedBy(shown, under, "ann", "dry"))
        assertEquals(ChangedBy.NOBODY, first.birthDateChangedBy(shown, under, "ann"))
        val theirs = first.food { copy(kcalPerKg = 4_200) }.run { copy(dog = dog.copy(breed = "Theirs")) }
        assertEquals(3_900, shown.dry().asItCame(theirs.dry(), under).kcalPerKg)
        val dog = shown.asItCame(theirs, under, "ann").dog
        assertEquals("Mine" to first.dog.birthDate, dog.breed to dog.birthDate)
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.foodChangedBy(shown, under, "ann", "dry"))
        assertEquals(ChangedBy.NOBODY, theirs.birthDateChangedBy(shown, under, "ann"))
        val older = first.copy(dog = first.dog.copy(birthDate = theirDate))
        assertEquals(ChangedBy.SOMEBODY_ELSE, older.birthDateChangedBy(shown, under, "ann"))
    }
}
