package logre.domain.dog

import logre.domain.adult8kg
import logre.domain.dayOld
import logre.domain.dog.AdultWeightQuestion.A_MONTH_HAS_PASSED
import logre.domain.dog.AdultWeightQuestion.NEAR_THE_ADULT_WEIGHT
import logre.domain.dog.AdultWeightQuestion.OUTSIDE_THE_GROWTH_AREA
import logre.domain.oslo
import logre.domain.record
import logre.domain.setting
import logre.domain.weight
import java.time.Clock
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdultWeightReviewTest {
    private fun DogRecord.questionsAt(now: Instant) = adultWeightQuestions(Clock.fixed(now, oslo))

    private val inside = weight(3_400, dayOld(84))

    @Test
    fun `growth is compared with the area at the age the dog was weighed`() {
        val dog = record(listOf(inside))

        fun growth(
            grams: Int,
            day: Int,
        ) = dog.growthAt(weight(grams, dayOld(day)))
        assertEquals(3_030..3_910, growth(3_400, 84)?.expected)
        assertEquals(12.0, growth(3_400, 84)?.ageWeeks)
        assertEquals(Growth.Position.WITHIN, growth(3_400, 84)?.position)
        assertEquals(Growth.Position.WITHIN, growth(3_030, 84)?.position)
        assertEquals(Growth.Position.BELOW, growth(3_029, 84)?.position)
        assertEquals(Growth.Position.WITHIN, growth(3_910, 84)?.position)
        assertEquals(Growth.Position.ABOVE, growth(3_911, 84)?.position)
        assertNull(growth(1_500, 55))
    }

    @Test
    fun `one expected weight still leaves room for rounding`() =
        assertEquals(
            Growth.Position.WITHIN,
            record(emptyList(), adult8kg).growthAt(weight(3_470, dayOld(84)))?.position,
        )

    @Test
    fun `asks when a calendar month has passed`() {
        val dog = record(listOf(inside), rangeFrom = dayOld(84, hour = 18))
        assertEquals(emptySet(), dog.questionsAt(dayOld(113, hour = 23)))
        assertEquals(setOf(A_MONTH_HAS_PASSED), dog.questionsAt(dayOld(115, hour = 1)))
        val again = dog.copy(settings = dog.settings + setting(AdultWeight(7_000, 9_000), dayOld(115), id = "again"))
        assertEquals(emptySet(), again.questionsAt(dayOld(116)))
    }

    @Test
    fun `asks when the dog leaves the area, until someone answers`() {
        val above = weight(4_300, dayOld(85))
        val outside = record(listOf(inside, above), rangeFrom = dayOld(80))
        assertEquals(setOf(OUTSIDE_THE_GROWTH_AREA), outside.questionsAt(dayOld(86)))
        val laterToo = outside.copy(weights = outside.weights + weight(4_700, dayOld(92)))
        assertEquals(setOf(OUTSIDE_THE_GROWTH_AREA), laterToo.questionsAt(dayOld(93)))

        val answer = setting(AdultWeight(7_000, 9_000), dayOld(86), id = "answer")
        val answered = laterToo.copy(settings = laterToo.settings + answer)
        assertEquals(emptySet(), answered.questionsAt(dayOld(93)))
        assertEquals(setOf(A_MONTH_HAS_PASSED), answered.questionsAt(dayOld(120)))
    }

    @Test
    fun `asks again when the dog has been back inside, or an old weight was corrected`() {
        val answered = record(listOf(inside, weight(4_300, dayOld(85))), rangeFrom = dayOld(86))
        val back = answered.weights + weight(4_310, dayOld(95)) + weight(5_600, dayOld(102))
        assertEquals(Growth.Position.WITHIN, answered.growthAt(back[2])?.position)
        assertEquals(setOf(OUTSIDE_THE_GROWTH_AREA), answered.copy(weights = back).questionsAt(dayOld(103)))

        val corrected = listOf(inside, weight(4_300, dayOld(85)).copy(changedAt = dayOld(87)))
        assertEquals(setOf(OUTSIDE_THE_GROWTH_AREA), answered.copy(weights = corrected).questionsAt(dayOld(88)))
    }

    @Test
    fun `an answer about growing above the area says nothing about falling below it`() {
        val answered = record(listOf(inside, weight(4_300, dayOld(85))), rangeFrom = dayOld(86))
        assertEquals(emptySet(), answered.questionsAt(dayOld(87)))
        val below = answered.copy(weights = answered.weights + weight(4_320, dayOld(150)))
        assertEquals(Growth.Position.BELOW, below.growthAt(below.weights.last())?.position)
        assertEquals(true, OUTSIDE_THE_GROWTH_AREA in below.questionsAt(dayOld(151)))
    }

    @Test
    fun `a first weight outside the area is asked about at once`() {
        val dog = record(listOf(weight(2_900, dayOld(84))), rangeFrom = dayOld(84))
        assertEquals(setOf(OUTSIDE_THE_GROWTH_AREA), dog.questionsAt(dayOld(84)))
    }

    @Test
    fun `a weight that is not in use raises no question`() {
        val held = record(listOf(inside, weight(9_000, dayOld(85))), rangeFrom = dayOld(80))
        assertEquals(emptySet(), held.questionsAt(dayOld(86)))
    }

    @Test
    fun `asks when the dog passes ninety percent before one year`() {
        fun dog(
            grams: Int,
            day: Int,
        ) = record(listOf(weight(grams, dayOld(day))), rangeFrom = dayOld(day))
            .questionsAt(dayOld(day))
        assertEquals(emptySet(), dog(7_200, 310))
        assertEquals(setOf(NEAR_THE_ADULT_WEIGHT), dog(7_201, 310))
        assertEquals(setOf(NEAR_THE_ADULT_WEIGHT), dog(7_500, 364))
        assertEquals(emptySet(), dog(7_500, 365))
    }

    @Test
    fun `an adult's range is not in use, so nobody is asked about it`() {
        val adult = record(listOf(inside), stage = LifeStage.Adult(8_000, Activity.LOW))
        assertEquals(emptySet(), adult.questionsAt(dayOld(500)))
        assertEquals(emptySet(), record(emptyList()).copy(settings = emptyList()).questionsAt(dayOld(500)))
    }
}
