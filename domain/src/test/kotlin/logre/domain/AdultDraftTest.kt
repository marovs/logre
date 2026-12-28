package logre.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdultDraftTest {
    private val puppy = fedPuppy()
    private val birthday: LocalDate = born.plusYears(1)

    @Test
    fun `the change is suggested from the first birthday until somebody has made it`() {
        assertFalse(puppy.canBecomeAdult(birthday.minusDays(1)))
        assertTrue(puppy.canBecomeAdult(birthday))
        assertTrue(puppy.canBecomeAdult(birthday.plusDays(40)))
        val adult = fedPuppy(LifeStage.Adult(8_000, Activity.LOW))
        assertFalse(adult.canBecomeAdult(birthday))
        assertFalse(puppy.copy(settings = emptyList()).canBecomeAdult(birthday))
    }

    @Test
    fun `the birthday itself changes no food`() {
        fun kcal(date: LocalDate) = (puppy.plan(date) as DayPlan.Calculated).dailyKcal
        assertEquals(kcal(birthday.minusDays(1)), kcal(birthday))
    }

    @Test
    fun `a dog born on 29 February has its birthday on the last day of February`() {
        val leap = puppy.copy(dog = puppy.dog.copy(birthDate = LocalDate.of(2024, 2, 29)))
        assertFalse(leap.canBecomeAdult(LocalDate.of(2025, 2, 27)))
        assertTrue(leap.canBecomeAdult(LocalDate.of(2025, 2, 28)))
    }

    @Test
    fun `the target is suggested, but a person has to say how active the dog is`() {
        val draft = puppy.adultDraft(',')
        assertEquals(AdultDraft("8"), draft)
        assertEquals(setOf(DogField.ACTIVITY), draft.problems())
        assertNull(draft.check())
        val checked = draft.copy(activity = Activity.MODERATE).check()
        assertEquals(LifeStage.Adult(8_000, Activity.MODERATE), checked)
        for (target in listOf("", "0,4", "8 kg")) {
            assertEquals(setOf(DogField.TARGET), AdultDraft(target, Activity.LOW).problems())
        }
    }
}
