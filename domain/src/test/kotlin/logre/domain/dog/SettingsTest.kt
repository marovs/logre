package logre.domain.dog

import logre.domain.born
import logre.domain.dayOld
import logre.domain.food
import logre.domain.oslo
import logre.domain.setting
import logre.domain.slot
import logre.domain.weight
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsTest {
    private val today = born.plusDays(70)

    private fun inForce(vararg settings: Setting) = settingsInForce(settings.toList(), today, oslo)

    private fun slots(vararg ids: String) = MealSlots(ids.map { slot(it, 100 / ids.size) })

    private fun assertSlots(
        expected: Setting,
        actual: MealSlots?,
    ) = assertEquals<SettingValue?>(expected.value, actual)

    @Test
    fun `without settings the amount is calculated, and there are no treats`() {
        assertEquals(SettingsInForce(null, null, Amount.Calculated(0), null, null, TreatShare(0)), inForce())
    }

    @Test
    fun `the newest of each kind is in force, whatever the order`() {
        val settings =
            listOf(
                setting(Amount.Calculated(-10), dayOld(60)),
                setting(Amount.Pinned(400), dayOld(61)),
                setting(LifeStage.Puppy, dayOld(55)),
                setting(LifeStage.Adult(8_000, Activity.LOW), dayOld(54)),
                setting(TreatShare(10), dayOld(50)),
            )
        for (order in listOf(settings, settings.reversed())) {
            val result = settingsInForce(order, today, oslo)
            assertEquals(Amount.Pinned(400), result.amount)
            assertEquals(LifeStage.Puppy, result.lifeStage)
            assertEquals(TreatShare(10), result.treatShare)
        }
    }

    @Test
    fun `ties go to the newest created, then the ID`() {
        val at = dayOld(60)
        val first = setting(TreatShare(1), at, created = dayOld(60, 13), id = "z")
        val second = setting(TreatShare(2), at, created = dayOld(60, 14), id = "a")
        val third = setting(TreatShare(3), at, created = dayOld(60, 14), id = "b")
        assertEquals(TreatShare(2), inForce(second, first).treatShare)
        assertEquals(TreatShare(3), inForce(third, second, first).treatShare)
        assertEquals(TreatShare(3), inForce(first, second, third).treatShare)
    }

    @Test
    fun `undoing a setting brings the previous one back`() {
        val old = setting(TreatShare(5), dayOld(50))
        val undone = setting(TreatShare(20), dayOld(60), deletedAt = dayOld(61))
        assertEquals(TreatShare(5), inForce(old, undone).treatShare)
    }

    @Test
    fun `new meal slots start the next day`() {
        val old = setting(slots("dinner"), dayOld(50))
        val changed = setting(slots("breakfast", "dinner"), dayOld(70, 0).plusSeconds(1))
        assertSlots(old, inForce(old, changed).mealSlots)
        assertSlots(changed, settingsInForce(listOf(old, changed), today.plusDays(1), oslo).mealSlots)
    }

    @Test
    fun `meal slots undone during the day apply until midnight`() {
        val old = setting(slots("dinner"), dayOld(50))
        val undone = setting(slots("breakfast", "dinner"), dayOld(60), deletedAt = dayOld(70, 9))
        assertSlots(undone, inForce(old, undone).mealSlots)
        assertSlots(old, settingsInForce(listOf(old, undone), today.plusDays(1), oslo).mealSlots)
    }

    @Test
    fun `a new dog's first meal slots apply at once`() {
        val first = setting(slots("dinner"), dayOld(70, 9))
        val changed = setting(slots("breakfast", "dinner"), dayOld(70, 10))
        assertSlots(first, inForce(changed, first).mealSlots)
        assertNull(inForce(first.copy(deletedAt = dayOld(70, 11))).mealSlots)
    }

    @Test
    fun `the household's midnight decides when slots change`() {
        val old = setting(slots("dinner"), dayOld(50))
        val changed = setting(slots("breakfast", "dinner"), dayOld(70, 0))
        assertSlots(changed, inForce(old, changed).mealSlots)
        assertSlots(old, settingsInForce(listOf(old, changed), today, ZoneId.of("Asia/Tokyo")).mealSlots)
    }

    @Test
    fun `a food change moves one share a day and then stays`() {
        val change = FoodChange.Running("new", startsOn = LocalDate.of(2026, 3, 10), days = 4)
        val percents = (8..15).map { change.percentOn(LocalDate.of(2026, 3, it)) }
        assertEquals(listOf(0.0, 0.0, 25.0, 50.0, 75.0, 100.0, 100.0, 100.0), percents)
    }

    @Test
    fun `a paused food change holds and resumes from there`() {
        val held = FoodChange.Paused("new", holdPercent = 50)
        assertEquals(50.0, held.percentOn(today.plusDays(30)))
        val resumed = FoodChange.Running("new", startsOn = today, days = 2, fromPercent = 50)
        assertEquals(listOf(50.0, 75.0, 100.0), (-1L..1L).map { resumed.percentOn(today.plusDays(it)) })
    }

    @Test
    fun `changing one food leaves the other's share alone`() {
        val change = FoodChange.Running("newDry", startsOn = today, days = 4)
        val mix = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))
        assertEquals(mapOf("dry" to 35.0, "newDry" to 35.0, "wet" to 30.0), mix.percentPerFood(today.plusDays(1)))
        assertEquals(mapOf("newDry" to 70.0, "wet" to 30.0), mix.percentPerFood(today.plusDays(3)))
    }

    @Test
    fun `changing to a food already in the mix adds them together`() {
        val mix = FoodMix(listOf(FoodPart("dry", 70, FoodChange.Paused("wet", 100)), FoodPart("wet", 30)))
        assertEquals(mapOf("wet" to 100.0), mix.percentPerFood(today))
    }

    @Test
    fun `values outside the limits of the security rules are refused`() {
        fun assertLimits(
            limits: IntRange,
            create: (Int) -> Any,
        ) {
            for (allowed in listOf(limits.first, limits.last)) assertNotNull(create(allowed))
            for (refused in listOf(limits.first - 1, limits.last + 1)) {
                assertFailsWith<IllegalArgumentException>("$refused") { create(refused) }
            }
        }
        assertLimits(500..120_000) { AdultWeight(it, 120_000) }
        assertLimits(500..120_000) { AdultWeight(500, it) }
        assertLimits(500..120_000) { LifeStage.Adult(it, Activity.LOW) }
        assertLimits(-90..200) { Amount.Calculated(it) }
        assertLimits(1..10_000) { Amount.Pinned(it) }
        assertLimits(0..50) { TreatShare(it) }
        assertLimits(50..120_000) { weight(it, dayOld(60)) }
        assertLimits(100..9_000) { food("dry", it) }
    }

    @Test
    fun `mixes and meals that do not add up to the day are invalid`() {
        assertTrue(FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))).isValid)
        assertFalse(FoodMix(listOf(FoodPart("dry", 70))).isValid)
        assertFalse(FoodMix(emptyList()).isValid)
        assertFalse(FoodMix(listOf(FoodPart("dry", 130), FoodPart("wet", -30))).isValid)
        assertFalse(FoodMix(listOf(FoodPart("dry", 100, FoodChange.Running("wet", today, 0)))).isValid)
        assertFalse(FoodMix(listOf(FoodPart("dry", 100, FoodChange.Paused("wet", 101)))).isValid)
        assertTrue(slots("breakfast", "dinner").isValid)
        assertFalse(slots("dinner", "dinner").isValid)
        assertFalse(MealSlots(listOf(slot("dinner", 90))).isValid)
        assertFalse(MealSlots(emptyList()).isValid)
    }

    @Test
    fun `the food of a day is what was chosen when the day ended`() {
        val old = setting(FoodMix(listOf(FoodPart("old", 100))), dayOld(50))
        val new = setting(FoodMix(listOf(FoodPart("new", 100))), dayOld(70, 9))

        fun on(
            day: Long,
            vararg settings: Setting,
        ) = settings.toList().foodMixAtTheEndOf(born.plusDays(day), oslo)
        for (order in listOf(arrayOf(old, new), arrayOf(new, old))) {
            assertEquals<SettingValue?>(old.value, on(69, *order))
            assertEquals<SettingValue?>(new.value, on(70, *order))
            assertEquals<SettingValue?>(new.value, on(71, *order))
        }
        val undone = new.copy(deletedAt = dayOld(71, 8))
        assertEquals<SettingValue?>(new.value, on(70, old, undone))
        assertEquals<SettingValue?>(old.value, on(71, old, undone))
        assertEquals<SettingValue?>(new.value, on(69, new))
        assertNull(on(69))
        val fastClock = new.copy(effectiveFrom = dayOld(71, 0).plusSeconds(1_800))
        assertEquals<SettingValue?>(new.value, inForce(old, fastClock).foodMix)
    }
}
