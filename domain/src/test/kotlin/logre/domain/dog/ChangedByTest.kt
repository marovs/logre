package logre.domain.dog

import logre.domain.fedPuppy
import logre.domain.food.Food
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
        val theirs = mine.food { copy(kcalPerKg = 4_200) }.run { copy(dog = dog.copy(breed = "Theirs")) }
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.foodChangedBy(mine, under, "ann", "dry"))
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.dogChangedBy(mine, under, "ann"))
        val again = theirs.food { copy(updatedAt = at(1)) }.run { copy(dog = dog.copy(changedAt = at(1))) }
        assertEquals(ChangedBy.MYSELF, again.foodChangedBy(mine, under, "ann", "dry"))
        assertEquals(ChangedBy.MYSELF, again.dogChangedBy(mine, under, "ann"))
    }

    @Test
    fun `the same goes for the dog, and for its settings`() {
        val mine =
            stored.copy(dog = stored.dog.copy(name = "Mine", changedAt = at(-1), changedBy = "ann")).run {
                copy(
                    settings =
                        settings + Setting("range", AdultWeight(6_000, 9_000), at(-1), at(-1), updatedBy = "ann"),
                )
            }
        val under = setOf(stored.dog)
        val lost = mine.asItCame(stored, under, "ann")
        assertEquals(stored.dog to stored.adultWeight, lost.dog to lost.adultWeight)
        assertEquals(ChangedBy.NOBODY, stored.dogChangedBy(mine, under, "ann"))
        val came = mine.asItCame(mine, under, "ann")
        assertEquals(mine.dog to mine.adultWeight, came.dog to came.adultWeight)
        for (time in listOf(at(-5), at(1))) {
            val theirs = mine.copy(dog = mine.dog.copy(breed = "Theirs", changedAt = time, changedBy = "bo"))
            assertEquals(mine.dog, mine.asItCame(theirs, under, "ann").dog)
            assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.dogChangedBy(mine, under, "ann"))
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
    fun `the same goes for a food and the dog, and they are said to be changed by somebody else`() {
        val first =
            stored.food { copy(name = "First", updatedAt = at(-2), updatedBy = "ann") }.run {
                copy(dog = dog.copy(name = "First", changedAt = at(-2), changedBy = "ann"))
            }
        val shown =
            first.food { copy(kcalPerKg = 3_900, updatedAt = at(-1)) }.run {
                copy(dog = dog.copy(breed = "Mine", changedAt = at(-1)))
            }
        val under = setOf(stored.dry(), stored.dog, first.dry(), first.dog)
        assertEquals(
            first.dry() to first.dog,
            shown.run {
                dry().asItCame(first.dry(), under) to
                    asItCame(first, under, "ann").dog
            },
        )
        assertEquals(ChangedBy.NOBODY, first.foodChangedBy(shown, under, "ann", "dry"))
        assertEquals(ChangedBy.NOBODY, first.dogChangedBy(shown, under, "ann"))
        val theirs = first.food { copy(kcalPerKg = 4_200) }.run { copy(dog = dog.copy(breed = "Theirs")) }
        assertEquals(
            shown.dry() to shown.dog,
            shown.run {
                dry().asItCame(theirs.dry(), under) to
                    asItCame(theirs, under, "ann").dog
            },
        )
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.foodChangedBy(shown, under, "ann", "dry"))
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.dogChangedBy(shown, under, "ann"))
    }
}
