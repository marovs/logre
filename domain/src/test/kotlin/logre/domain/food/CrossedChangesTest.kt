package logre.domain.food

import logre.domain.born
import logre.domain.dayOld
import logre.domain.does
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.fedPuppy
import logre.domain.setting
import logre.domain.weight
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Bo changes a setting that follows the weight without a connection, and Ann changes the weight meanwhile. */
class CrossedChangesTest {
    private val today = born.plusDays(92)
    private val now = dayOld(92)
    private val puppy = fedPuppy()

    private fun hoursAgo(hours: Long) = now - Duration.ofHours(hours)

    private fun DogRecord.food() = foodOn(today).foods

    private val settings =
        listOf(
            Amount.Pinned(400),
            Amount.Calculated(-10),
            AdultWeight(9_000, 10_000),
            LifeStage.Adult(8_000, Activity.LOW),
        )

    private fun crossed(
        bos: Long,
        anns: Long,
    ): List<Pair<DogRecord, DogRecord>> {
        val first = puppy.weights.single()
        val new = puppy.does(weight(3_900, hoursAgo(anns)), hoursAgo(anns))
        val corrected = puppy.does(first.copy(grams = 3_900), hoursAgo(anns))
        return listOf(new, corrected).flatMap { weighed ->
            settings.map { value ->
                val bo = setting(value, hoursAgo(bos)).copy(updatedBy = "bo")
                weighed to weighed.copy(settings = weighed.settings + bo)
            }
        }
    }

    @Test
    fun `a setting that arrives after somebody else has changed the weight is told about, whichever was made first`() {
        for ((bos, anns) in listOf(5L to 2L, 2L to 5L, 47L to 1L)) {
            for ((before, after) in crossed(bos, anns)) {
                assertNotEquals(before.food(), after.food())
                val told = after.recentChanges(today, now).filterIsInstance<PlanChange.BySetting>().single()
                assertEquals("bo", told.by)
                assertEquals(before.food() to after.food(), told.before to told.after)
            }
        }
    }
}
