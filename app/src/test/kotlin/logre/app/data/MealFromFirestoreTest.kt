package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.TreatShare
import logre.domain.dog.UsualMeal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.PlannedServing
import logre.domain.meal.Resolution
import logre.domain.meal.ServedFood
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MealFromFirestoreTest {
    private val key = MealKey(LocalDate.of(2026, 12, 28), "dinner")
    private val entry = mapOf("by" to "ann", "doneBy" to "ann", "state" to "given", "at" to Timestamp(0, 0))

    @Test
    fun `a missing document is a meal that wasn't logged`() {
        assertEquals(MealStatus.NotLogged, mealFrom(key, null).status)
    }

    @Test
    fun `a stored entry is a logged meal`() {
        assertIs<MealStatus.Logged>(mealFrom(key, mapOf("ann" to entry)).status)
    }

    @Test
    fun `an entry from before the app had amounts is read without them`() {
        val read = mealFrom(key, mapOf("ann" to entry)).entries.single()
        assertEquals(emptyList(), read.foods)
        assertNull(read.planned)
    }

    @Test
    fun `everything in an entry is read back the same`() {
        val served = ServedFood("dry", "Test", 62, 3_800)
        val settings =
            listOf(
                AdultWeight(7_000, 9_000),
                LifeStage.Puppy,
                Amount.Pinned(400),
                FoodMix(listOf(FoodPart("dry", 100, FoodChange.Paused("new", 20)))),
                MealSlots(listOf(MealSlot("dinner", 100, MealName.Usual(UsualMeal.DINNER), LocalTime.of(17, 0)))),
                TreatShare(5),
            )
        val now = Instant.parse("2026-12-28T17:00:00Z")
        for (name in listOf(MealName.Own("Late"), MealName.Usual(UsualMeal.SUPPER), null)) {
            for (weight in listOf(3_470, null)) {
                val planned = PlannedServing(listOf(served), name, 497, weight, settings)
                val full =
                    MealEntry(
                        by = "ann",
                        doneBy = "bo",
                        state = MealEntry.State.SKIPPED,
                        at = now,
                        deleted = true,
                        loggedAt = now.plusSeconds(60),
                        foods = listOf(served, served.copy(foodId = "wet")),
                        planned = planned,
                        eatenPercent = 0,
                    )
                val stored = full.fields(Timestamp(now)).stored()
                assertEquals(full, mealFrom(key, mapOf("ann" to stored)).entries.single())
            }
        }
    }

    @Test
    fun `an answer is read back the same, and one this version can't read is no answer`() {
        val now = Instant.parse("2026-12-28T17:00:00Z")
        val meal = mapOf("date" to "2026-12-28", "slotId" to "dinner", "entries" to mapOf("ann" to entry))
        for (answer in Resolution.Answer.entries) {
            val covers = setOf(Resolution.Covered("ann", now), Resolution.Covered("bo", now.plusSeconds(1)))
            val resolution = Resolution(answer, covers, "bo", now)
            assertEquals(resolution, mealFrom(meal + ("resolution" to resolution.fields()))?.resolution)
        }
        for (bad in listOf("same", mapOf("answer" to "maybe"), mapOf("answer" to "same", "covers" to "ann"))) {
            val read = mealFrom(meal + ("resolution" to bad))
            assertNull(read?.resolution)
            assertIs<MealStatus.Logged>(read?.status)
        }
    }

    @Test
    fun `a meal document is read by its date and slot, or not at all`() {
        val stored = mapOf("date" to "2026-12-28", "slotId" to "dinner", "entries" to mapOf("ann" to entry))
        assertEquals(key, mealFrom(stored)?.key)
        for (bad in listOf("date" to "today", "date" to null, "slotId" to "a/b", "slotId" to 1L)) {
            assertNull(mealFrom(stored + bad), "$bad")
        }
    }

    @Test
    fun `a plan this version can't read does not hide that the meal was given`() {
        val meal = mealFrom(key, mapOf("ann" to entry + ("planned" to mapOf("calculator" to "new"))))
        assertIs<MealStatus.Logged>(meal.status)
        assertNull(meal.entries.single().planned)
    }

    @Test
    fun `entries this version can't read never look like a meal that wasn't given`() {
        for (bad in listOf(
            emptyMap<String, Any>(),
            entry - "at",
            entry + ("state" to "new"),
            entry + ("foods" to "62 g"),
            "text",
        )) {
            assertEquals(MealStatus.Unreadable, mealFrom(key, mapOf("ann" to bad)).status)
        }
    }
}
