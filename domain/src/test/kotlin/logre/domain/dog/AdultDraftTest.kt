package logre.domain.dog

import logre.domain.born
import logre.domain.fedPuppy
import logre.domain.food.DayPlan
import logre.domain.record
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
        assertEquals(setOf(DogField.ACTIVITY), draft.problems(puppy.adultWeight))
        assertNull(draft.check(puppy.adultWeight))
        val checked = draft.copy(activity = Activity.MODERATE).check(puppy.adultWeight)
        assertEquals(LifeStage.Adult(8_000, Activity.MODERATE), checked)
        for (target in listOf("", "0,4", "8 kg")) {
            assertEquals(setOf(DogField.TARGET), AdultDraft(target, Activity.LOW).problems(puppy.adultWeight))
        }
    }

    @Test
    fun `a target outside the expected weight needs a person to say that it is right`() {
        val expected = AdultWeight(4_000, 5_000)
        val typo = AdultDraft("45", Activity.MODERATE)
        assertEquals(setOf(DogField.TARGET_UNEXPECTED), typo.problems(expected))
        assertNull(typo.check(expected))
        val confirmed = typo.copy(confirmed = typo.targetToConfirm(expected))
        assertEquals(LifeStage.Adult(45_000, Activity.MODERATE), confirmed.check(expected))
        assertNull(confirmed.copy(target = "46").check(expected))
        assertNull(confirmed.check(AdultWeight(5_000, 6_000)))
        for (target in listOf("4", "4,5", "5")) assertEquals(emptySet(), typo.copy(target = target).problems(expected))
        assertEquals(emptySet(), typo.problems(expected = null))
    }

    @Test
    fun `the dog form asks about a new target outside the expected weight, but not about a stored one`() {
        val adult = record(emptyList(), stage = LifeStage.Adult(6_500, Activity.LOW))
        val today = born.plusYears(3)
        val draft = adult.toDraft(',')
        assertEquals(emptySet(), draft.copy(name = "Other").problems(today, adult))
        assertEquals(setOf(DogField.TARGET_UNEXPECTED), draft.copy(target = "80").problems(today, adult))
        assertEquals(setOf(DogField.TARGET_UNEXPECTED), draft.copy(low = "7,5").problems(today, adult))
        val typed = draft.copy(target = "80")
        assertEquals(emptySet(), typed.copy(confirmed = typed.targetToConfirm(adult)).problems(today, adult))
        val new = DogDraft("Test", born, Sex.MALE, low = "4", high = "5", target = "45", activity = Activity.LOW)
        assertEquals(setOf(DogField.TARGET_UNEXPECTED), new.problems(today))
    }
}
