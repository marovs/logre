package logre.domain.meal

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.decided
import logre.domain.fedPuppy
import logre.domain.weight
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class NeedsAnswerTest {
    private val today: LocalDate = born.plusDays(92)
    private val at = dayOld(92)
    private val puppy = fedPuppy()

    private fun meal(
        daysAgo: Long,
        vararg people: String,
    ) = Meal(
        MealKey(today.minusDays(daysAgo), "dinner"),
        people.map { MealEntry(it, it, MealEntry.State.GIVEN, at) },
    )

    @Test
    fun `a meal logged by several needs an answer until somebody has given one, also from an earlier day`() {
        for (daysAgo in 0L..5L) {
            val both = meal(daysAgo, "ann", "bo")
            assertEquals(setOf(NeedsAnswer.FED_TWICE), puppy.needsAnswer(today, listOf(both, meal(1, "ann"))))
            for (answer in Resolution.Answer.entries) {
                val question = both.status as MealStatus.LoggedBySeveral
                val answered = both.copy(resolution = question.answered(answer, "bo", at))
                assertEquals(emptySet(), puppy.needsAnswer(today, listOf(answered)))
            }
        }
        val undone = meal(0, "ann", "bo").run { copy(entries = entries.map { it.copy(deleted = it.by == "bo") }) }
        assertEquals(emptySet(), puppy.needsAnswer(today, listOf(undone, meal(0, "ann"))))
    }

    @Test
    fun `a meal needs an answer exactly when Today asks about it for the dog that is shown`() {
        for (slotId in puppy.mealsOn(today, emptyList()).map { it.meal.key.slotId } + "removed") {
            for (daysAgo in 0L..5L) {
                for (people in listOf(arrayOf("ann"), arrayOf("ann", "bo"))) {
                    val logged = listOf(meal(daysAgo, *people).run { copy(key = key.copy(slotId = slotId)) })
                    val asked = puppy.mealsOn(today, logged).any { it.meal.status is MealStatus.LoggedBySeveral }
                    val isAsked = asked || puppy.unansweredBefore(today, logged).isNotEmpty()
                    assertEquals(isAsked, NeedsAnswer.FED_TWICE in puppy.needsAnswer(today, logged))
                    assertEquals(people.size > 1, isAsked)
                }
            }
        }
    }

    @Test
    fun `a weight needs an answer until somebody has said yes or no`() {
        val low = weight(3_100, dayOld(90), id = "low")
        val waiting = puppy.copy(weights = puppy.weights + low)
        assertEquals(setOf(NeedsAnswer.WEIGHT), waiting.needsAnswer(today, emptyList()))
        for (use in listOf(true, false)) {
            assertEquals(emptySet(), waiting.does(low.decided(use), at).needsAnswer(today, emptyList()))
        }
        assertEquals(
            listOf(NeedsAnswer.FED_TWICE, NeedsAnswer.WEIGHT),
            waiting.needsAnswer(today, listOf(meal(0, "ann", "bo"))).sorted(),
        )
    }

    @Test
    fun `news, missing meals and what can't be read need no answer`() {
        assertEquals(emptySet(), puppy.needsAnswer(today, emptyList()))
        assertEquals(emptySet(), puppy.does(weight(3_900, at), at).needsAnswer(today, emptyList()))
        val unreadable = meal(0, "ann", "bo").copy(hasUnreadable = true)
        assertEquals(emptySet(), puppy.needsAnswer(today, listOf(unreadable)))
    }
}
