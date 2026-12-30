package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.SettingValue
import logre.domain.fedPuppy
import logre.domain.food
import logre.domain.setting
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FoodChangeDraftTest {
    private val today: LocalDate = born.plusDays(84)
    private val puppy = fedPuppy().let { it.copy(foods = it.foods + food("new", 4_000)) }
    private val draft = FoodChangeDraft("dry", "new", today, "7")

    private fun DogRecord.saves(
        value: SettingValue,
        day: Int = 61,
    ) = copy(settings = settings + setting(value, dayOld(day)))

    private fun FoodChangeDraft.wrong(record: DogRecord = puppy) = problems(record, today)

    @Test
    fun `a change is stored as part of the only mix there is`() {
        val change = FoodChange.Running("new", today, 7)
        assertEquals(FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30))), draft.check(puppy, today))
    }

    @Test
    fun `nobody has chosen the days for the person, and only one possible food is chosen`() {
        assertEquals(FoodChangeDraft(null, null, today.plusDays(1), ""), puppy.toFoodChangeDraft(today))
        val only = puppy.saves(FoodMix(listOf(FoodPart("dry", 100))))
        assertEquals("dry", only.toFoodChangeDraft(today).fromId)
        assertEquals(setOf(FoodChangeProblem.TO, FoodChangeProblem.DAYS), only.toFoodChangeDraft(today).wrong(only))
    }

    @Test
    fun `what is missing or impossible is named`() {
        assertEquals(emptySet(), draft.wrong())
        assertEquals(setOf(FoodChangeProblem.FROM), draft.copy(fromId = "new", toId = "dry").wrong())
        assertEquals(setOf(FoodChangeProblem.TO), draft.copy(toId = "dry").wrong())
        for (days in listOf("", "0", "1", "31", "x")) {
            assertEquals(setOf(FoodChangeProblem.DAYS), draft.copy(days = days).wrong(), days)
        }
        for (day in listOf(-1L, 31L)) {
            assertEquals(setOf(FoodChangeProblem.START), draft.copy(startsOn = today.plusDays(day)).wrong())
        }
        assertEquals(emptySet(), draft.copy(startsOn = today.plusDays(30), days = "30").wrong())
    }

    @Test
    fun `a day chosen before midnight has to be chosen again when it has passed`() {
        assertEquals(setOf(FoodChangeProblem.START), draft.problems(puppy, today.plusDays(1)))
        assertNull(draft.check(puppy, today.plusDays(1)))
    }

    @Test
    fun `nothing starts without grams to show for every day`() {
        val without = puppy.copy(weights = emptyList())
        assertEquals(setOf(FoodChangeProblem.NO_AMOUNTS), draft.wrong(without))
        assertNull(draft.check(without, today))
        val deleted = puppy.copy(foods = puppy.foods.map { if (it.id == "new") it.copy(deleted = true) else it })
        assertEquals(setOf(FoodChangeProblem.TO), draft.wrong(deleted))
    }

    @Test
    fun `only one change runs at a time, and the next can begin when it is over`() {
        val changing = puppy.saves(checkNotNull(draft.check(puppy, today)))
        val next = FoodChangeDraft("new", "dry", today.plusDays(7), "5")
        assertEquals(FoodChangeProblem.ALREADY_CHANGING, next.problems(changing, today.plusDays(6)).first())
        val mix = next.check(changing, today.plusDays(7))
        val change = FoodChange.Running("dry", today.plusDays(7), 5)
        assertEquals(setOf(FoodPart("new", 70, change), FoodPart("wet", 30)), mix?.parts?.toSet())
    }

    @Test
    fun `other shares keep a change on its way and forget one that is over`() {
        val changing = puppy.saves(checkNotNull(draft.check(puppy, today)))
        val shares = FoodMixDraft(mapOf("dry" to "60", "wet" to "40"))
        assertEquals(
            FoodChange.Running("new", today, 7),
            shares
                .check(changing, today)
                ?.parts
                ?.first()
                ?.change,
        )
        val after = today.plusDays(7)
        assertEquals(mapOf("dry" to "", "wet" to "30", "new" to "70"), changing.toFoodMixDraft(after).shares)
        assertEquals(
            dryAndWetWithout,
            changing
                .toFoodMixDraft(after)
                .check(changing, after)
                ?.parts
                ?.toSet(),
        )
    }

    private val dryAndWetWithout = setOf(FoodPart("wet", 30), FoodPart("new", 70))

    @Test
    fun `the days left follow the pace from before, however long it has been paused`() {
        val changing = puppy.saves(checkNotNull(draft.check(puppy, today)))
        assertEquals(5, changing.changeDaysLeft(today.plusDays(1)))
        val paused = changing.saves(checkNotNull(changing.pausedChange(today.plusDays(1))), 62)
        assertEquals(5, paused.changeDaysLeft(today.plusDays(20)))
        assertNull(
            puppy.saves(FoodMix(listOf(FoodPart("dry", 100, FoodChange.Paused("new", 20))))).changeDaysLeft(today),
        )
        assertNull(puppy.changeDaysLeft(today))
    }
}
