package logre.domain.event

import logre.domain.food.Food
import logre.domain.food.FoodKind
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TreatDraftTest {
    private val now = Instant.parse("2026-12-28T14:05:37Z")
    private val zone = ZoneId.of("Europe/Oslo")
    private val dry = Food("dry", "Dry test", FoodKind.DRY, 3_800)
    private val foods = listOf(dry)
    private val new = EventToLog("id", before = null, at = now, by = "ann", householdZone = zone)
    private val chew = new.toTreatDraft().copy(name = " Chew ", kcal = "45")
    private val some = new.toTreatDraft().copy(foodId = "dry", grams = "12")

    private fun correction(treat: Treat) =
        Event("id", now.minusSeconds(3_600), "bo", treat, now.minusSeconds(3_000), "bo", note = "At the vet")
            .let { EventToLog("id", it, it.startedAt, by = "ann", householdZone = zone) }

    @Test
    fun `a treat is stored with its name and energy`() {
        val event = assertNotNull(new.check(chew, foods, now))
        assertEquals(Treat("Chew", 45), event.details)
        assertEquals(listOf("id", now, "ann", null), event.run { listOf(id, startedAt, doneBy, note) })
    }

    @Test
    fun `some of the dog's own food is stored with its grams, and the energy is worked out`() {
        assertEquals(Treat("Dry test", 46, TreatFood("dry", 12)), new.check(some, foods, now)?.details)
    }

    @Test
    fun `mistakes are told, and nothing is stored`() {
        val mistakes =
            mapOf(
                new.toTreatDraft() to setOf(TreatField.NAME, TreatField.KCAL),
                chew.copy(name = "x".repeat(81)) to setOf(TreatField.NAME),
                chew.copy(kcal = "") to setOf(TreatField.KCAL),
                chew.copy(kcal = "4.5") to setOf(TreatField.KCAL),
                chew.copy(kcal = "5001") to setOf(TreatField.KCAL),
                some.copy(grams = "") to setOf(TreatField.GRAMS),
                some.copy(grams = "0") to setOf(TreatField.GRAMS),
                some.copy(grams = "1001") to setOf(TreatField.GRAMS),
                some.copy(foodId = "gone") to setOf(TreatField.GRAMS),
                chew.copy(note = "x".repeat(501)) to setOf(TreatField.NOTE),
                chew.copy(date = chew.date.plusDays(1)) to setOf(TreatField.TIME),
            )
        for ((draft, problems) in mistakes) {
            assertEquals(problems, new.problems(draft, foods, now), "$draft")
            assertNull(new.check(draft, foods, now))
        }
        assertEquals(Treat("Chew", 0), new.check(chew.copy(kcal = "0"), foods, now)?.details)
        val heavy = listOf(dry.copy(kcalPerKg = 9_000))
        assertEquals(setOf(TreatField.GRAMS), new.problems(some.copy(grams = "1000"), heavy, now))
    }

    @Test
    fun `an amount that nobody changed keeps its energy when the food has been corrected or removed`() {
        val given = Treat("Dry test", 46, TreatFood("dry", 12))
        val correction = correction(given)
        val draft = correction.toTreatDraft()
        val corrected = listOf(dry.copy(kcalPerKg = 4_000))
        for (now in listOf(corrected, emptyList())) {
            assertEquals(given, correction.check(draft.copy(note = "New"), now, this.now)?.details)
        }
        val more = correction.check(draft.copy(grams = "24"), corrected, now)
        assertEquals(Treat("Dry test", 96, TreatFood("dry", 24)), more?.details)
    }

    @Test
    fun `a treat that is opened and saved is as it was`() {
        for (treat in listOf(Treat("Chew", 45), Treat("Dry test", 46, TreatFood("dry", 12)))) {
            val correction = correction(treat)
            assertEquals(correction.before, correction.check(correction.toTreatDraft(), foods, now))
        }
    }

    @Test
    fun `what was typed before the choice changed doesn't count as typed`() {
        assertEquals(some.entered, some.copy(name = "Chew", kcal = "45").entered)
        assertEquals(chew.entered, chew.copy(grams = "12").entered)
    }
}
