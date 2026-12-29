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

    private fun DogRecord.amountChangedBy(before: DogRecord) = settingChangedBy(before, "ann") { it is Amount }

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
    fun `a food that is back at an older version lost the change`() {
        val theirs = stored.food { copy(name = "Theirs", updatedAt = at(-9), updatedBy = "bo") }
        val mine = theirs.food { copy(name = "Mine", updatedAt = at(-1), updatedBy = "ann") }
        assertEquals(ChangedBy.NOBODY, theirs.foodChangedBy(mine, "ann", "dry"))
        assertEquals(
            ChangedBy.SOMEBODY_ELSE,
            mine
                .food {
                    copy(updatedAt = at(1), updatedBy = "bo")
                }.foodChangedBy(mine, "ann", "dry"),
        )
    }

    @Test
    fun `a change that never came is stored with the next one, also when somebody else changed another field`() {
        val old = stored.foods.first { it.id == "dry" }.copy(updatedAt = at(-9), updatedBy = "bo")
        val mine = old.copy(name = "Mine", updatedAt = at(-1), updatedBy = "ann")
        assertEquals(old, mine.asItCame(old, old, "ann"))
        val theirs = old.copy(kcalPerKg = 3_900, updatedAt = at(1), updatedBy = "bo")
        assertEquals(old.name to old.kcalPerKg, mine.asItCame(old, theirs, "ann").run { name to kcalPerKg })
        val both = theirs.copy(name = "Mine")
        assertEquals("Mine", mine.asItCame(old, both, "ann").name)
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
        val lost = mine.asItCame(stored, stored, "ann")
        assertEquals(stored.dog, lost.dog)
        assertEquals(stored.adultWeight, lost.adultWeight)
        val came = mine.asItCame(stored, mine, "ann")
        assertEquals("Mine" to AdultWeight(6_000, 9_000), came.dog.name to came.adultWeight)
        val theirs = stored.copy(dog = stored.dog.copy(breed = "Theirs", changedAt = at(1), changedBy = "bo"))
        assertEquals(stored.dog.name, mine.asItCame(stored, theirs, "ann").dog.name)
        assertEquals(ChangedBy.SOMEBODY_ELSE, theirs.dogChangedBy(mine, "ann"))
        assertEquals(ChangedBy.NOBODY, stored.dogChangedBy(mine, "ann"))
    }

    @Test
    fun `everything shown in a correction is stored when the one before it was lost`() {
        val old = Weight("w", 3_470, at(-90), at(-90), changedBy = "bo")
        val shown = old.copy(grams = 3_600, changedAt = at(-1), changedBy = "ann")
        assertEquals(3_600, old.corrected(shown, 3_600, at(-50), me = "ann").grams)
        val theirs = old.copy(grams = 3_500, changedAt = at(1), changedBy = "bo")
        assertEquals(3_500, theirs.corrected(shown, 3_600, at(-50), me = "ann").grams)
    }
}
