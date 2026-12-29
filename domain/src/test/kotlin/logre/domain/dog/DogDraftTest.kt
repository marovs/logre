package logre.domain.dog

import logre.domain.adult8kg
import logre.domain.born
import logre.domain.dayOld
import logre.domain.record
import logre.domain.weight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DogDraftTest {
    private val today = born.plusDays(84)
    private val puppy = DogDraft("Test", born, Sex.FEMALE, "", "7", "9")

    @Test
    fun `weights can be typed with a comma or a point`() {
        val expected =
            mapOf("4,2" to 4_200, "4.2" to 4_200, " 4 " to 4_000, "0,05" to 50, "120" to 120_000, "4,235" to 4_235)
        expected.forEach { (text, grams) -> assertEquals(grams, parseWeight(text), text) }
        for (text in listOf(
            "",
            "-4",
            "4,2,1",
            "4 2",
            "4,",
            ",5",
            "4,2345",
            "4200",
            "0,049",
            "120,001",
            "4kg",
            "1.234,5",
        )) {
            assertNull(parseWeight(text), text)
        }
    }

    @Test
    fun `a stored weight comes back unchanged from its text`() {
        for (grams in listOf(50, 500, 1_000, 4_200, 4_235, 10_000, 120_000)) {
            assertEquals(grams, parseWeight(kilosText(grams, ',')))
        }
        assertEquals("10", kilosText(10_000, ','))
        assertEquals("4,2", kilosText(4_200, ','))
    }

    @Test
    fun `the adult weight can be one number or a range`() {
        assertEquals(AdultWeight(7_000, 9_000), parseAdultWeight("7", "9"))
        assertEquals(AdultWeight(8_000, 8_000), parseAdultWeight("8", ""))
        assertEquals(AdultWeight(8_000, 8_000), parseAdultWeight(" ", "8"))
        for ((low, high) in listOf("9" to "7", "" to "", "0,4" to "9", "7" to "121", "7" to "x")) {
            assertNull(parseAdultWeight(low, high), "$low to $high")
        }
    }

    @Test
    fun `a puppy needs no target weight, and a dog from one year does`() {
        assertEquals(LifeStage.Puppy, puppy.check(born.plusDays(364))?.lifeStage)
        assertEquals(setOf(DogField.TARGET, DogField.ACTIVITY), puppy.problems(born.plusDays(365)))
        val adult = puppy.copy(target = "8", activity = Activity.MODERATE)
        assertEquals(LifeStage.Adult(8_000, Activity.MODERATE), adult.check(born.plusDays(365))?.lifeStage)
        assertEquals(LifeStage.Puppy, adult.check(today)?.lifeStage)
    }

    @Test
    fun `everything that is wrong is pointed out`() {
        assertEquals(
            setOf(DogField.NAME, DogField.BIRTH_DATE, DogField.SEX, DogField.ADULT_WEIGHT),
            DogDraft().problems(today),
        )
        assertEquals(setOf(DogField.BIRTH_DATE), puppy.copy(birthDate = today.plusDays(1)).problems(today))
        val long = puppy.copy(name = "x".repeat(41), breed = "x".repeat(61))
        assertEquals(setOf(DogField.NAME, DogField.BREED), long.problems(today))
        assertNull(long.check(today))
        val trimmed = assertNotNull(puppy.copy(name = " Test ", breed = "  ").check(today))
        assertEquals("Test", trimmed.name)
        assertNull(trimmed.breed)
    }

    @Test
    fun `an edit stores only the settings that were changed`() {
        val shown = record(listOf(weight(3_400, dayOld(84))))
        val draft = shown.toDraft(',')

        fun change(draft: DogDraft) = shown.changeDog(assertNotNull(draft.check(today, shown)))
        assertEquals(emptyList(), change(draft).settings)
        assertEquals(shown.dog, change(draft).after)
        assertEquals("New", change(draft.copy(name = "New")).after.name)
        assertEquals(listOf<SettingValue>(AdultWeight(8_000, 9_000)), change(draft.copy(low = "8")).settings)
    }

    @Test
    fun `a birthday does not turn a puppy into an adult, but a corrected birth date does`() {
        val afterBirthday = born.plusDays(400)
        val shown = record(emptyList())
        assertEquals(LifeStage.Puppy, shown.toDraft(',').check(afterBirthday, shown)?.lifeStage)
        val older = shown.toDraft(',').copy(birthDate = born.minusYears(2))
        assertEquals(setOf(DogField.TARGET, DogField.ACTIVITY), older.problems(afterBirthday, shown))

        val adult = record(emptyList(), stage = LifeStage.Adult(8_000, Activity.LOW))
        assertEquals(adult.lifeStage, adult.toDraft(',').check(today, adult)?.lifeStage)
        val younger = adult.toDraft(',').copy(birthDate = born.plusDays(10))
        assertEquals(LifeStage.Puppy, younger.check(today, adult)?.lifeStage)
    }

    @Test
    fun `a dog without a life stage gets one`() {
        val broken = record(emptyList()).copy(settings = emptyList())
        val checked = assertNotNull(broken.toDraft(',').copy(low = "8").check(today, broken))
        assertEquals(listOf(adult8kg, LifeStage.Puppy), broken.changeDog(checked).settings)
    }

    @Test
    fun `a change of range shows which weight is used before and after`() {
        val shown = record(listOf(weight(2_300, dayOld(56)), weight(4_300, dayOld(84))))
        val narrow = shown.toDraft(',').copy(low = "5", high = "5")
        val change = shown.changeDog(assertNotNull(narrow.check(today, shown)))
        assertEquals(4_300, change.usedBefore?.grams)
        assertEquals(2_300, change.usedAfter?.grams)
    }

    @Test
    fun `the same range is stored only when the person was asked about it`() {
        val shown = record(listOf(weight(3_400, dayOld(84))))
        val checked = checkNotNull(shown.toDraft(',').check(born.plusDays(90), shown))
        assertEquals(emptyList(), shown.changeDog(checked).settings)
        assertEquals(listOf<SettingValue>(AdultWeight(7_000, 9_000)), shown.changeDog(checked, true).settings)
    }

    @Test
    fun `an untouched range that was confirmed never replaces one that somebody else has saved`() {
        val shown = record(listOf(weight(3_400, dayOld(84))))
        val checked = checkNotNull(shown.toDraft(',').check(born.plusDays(90), shown))
        val now = record(listOf(weight(3_400, dayOld(84))), range = AdultWeight(8_000, 10_000))
        val change = shown.changeDog(checked, confirmsAdultWeight = true, now = now)
        assertEquals(emptyList(), change.settings)
    }

    @Test
    fun `target and activity are replaced together, and so are lowest and highest`() {
        val shown = record(emptyList(), stage = LifeStage.Adult(8_000, Activity.MODERATE))
        val draft = shown.toDraft(',')
        assertFalse(draft.changesLifeStage(today, shown))
        assertFalse(draft.changesAdultWeight(shown))
        assertFalse(draft.copy(target = "8,0").changesLifeStage(today, shown))
        val lower = draft.copy(activity = Activity.LOW)
        assertTrue(lower.changesLifeStage(today, shown))
        assertTrue(draft.copy(high = "9,5").changesAdultWeight(shown))

        val now = record(emptyList(), stage = LifeStage.Adult(7_000, Activity.MODERATE))
        val checked = assertNotNull(lower.check(today, shown))
        assertTrue(shown.wouldReplaceUnseen(checked, false, seen = shown.basis, now = now.basis))
        val change = shown.changeDog(checked, now = now)
        assertEquals(listOf<SettingValue>(LifeStage.Adult(8_000, Activity.LOW)), change.settings)
    }
}
