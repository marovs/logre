package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.Dog
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.Sex
import logre.domain.dog.TreatShare
import logre.domain.dog.UsedBefore
import logre.domain.dog.UsualMeal
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.food.BagReading
import logre.domain.food.Food
import logre.domain.food.FoodKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DogDocumentsTest {
    private val instant = Instant.parse("2026-12-28T17:00:00Z")
    private val now = Timestamp(instant)
    private val stamps = mapOf("createdBy" to "ann", "createdAt" to now, "updatedBy" to "ann", "updatedAt" to now)
    private val dog = Dog("dog", "Test", LocalDate.of(2026, 10, 1), Sex.MALE, "Mixed", instant, changedBy = "ann")
    private val weight =
        Weight("w", 4_200, instant, instant, WeightDecision(use = false, grams = 4_200), true, instant, "ann", instant)

    private fun Map<String, Any?>.stamped() = stored() + stamps

    @Test
    fun `everything stored is read back the same`() {
        assertEquals(dog, dogFrom("dog", dog.fields().stamped()))
        assertEquals(weight, weightFrom("w", weight.fields("ann", now).stamped()))
        val adults = Activity.entries.map { LifeStage.Adult(8_000, it) }
        val others =
            listOf(
                LifeStage.Puppy,
                AdultWeight(7_000, 9_000),
                Amount.Calculated(-10),
                Amount.Pinned(450),
                TreatShare(10),
                FoodMix(
                    listOf(
                        FoodPart("a", 60, FoodChange.Running("b", LocalDate.of(2026, 12, 28), 7, 20)),
                        FoodPart("c", 30, FoodChange.Paused("d", 50)),
                        FoodPart("e", 10),
                    ),
                ),
                MealSlots(
                    UsualMeal.entries.map { MealSlot("id$it", 20, MealName.Usual(it), LocalTime.of(17, 30)) } +
                        MealSlot("own", 20, MealName.Own("Late"), LocalTime.MIDNIGHT),
                ),
            )
        for (value in adults + others) {
            val fields = value.fields() + mapOf("effectiveFrom" to now)
            assertEquals(value, settingFrom("s", fields.stamped())?.value)
        }
    }

    @Test
    fun `a food is read back the same`() {
        val food =
            Food("f", "Test", FoodKind.WET, 900, BagReading(300, 4_200, LocalDate.of(2026, 12, 28)), true, instant)
        for (kind in FoodKind.entries) {
            for (bag in listOf(food.bag, null)) {
                val stored = food.copy(kind = kind, bag = bag, updatedBy = "ann")
                assertEquals(stored, foodFrom("f", stored.fields(now).stamped()))
            }
        }
        assertNull(foodFrom("f", food.fields(now).stamped() + ("kcalPerKg" to 10L)))
        assertNull(foodFrom("f", food.fields(now).stamped() + ("kind" to "raw")))
    }

    @Test
    fun `a setting that is only partly readable is left out as a whole`() {
        fun read(
            kind: String,
            value: Any,
        ) = settingFrom("s", mapOf("kind" to kind, "value" to value, "effectiveFrom" to now) + stamps)
        assertNull(read("amount", mapOf("mode" to "guess", "percent" to 10L)))
        assertNull(read("foodMix", mapOf("parts" to listOf(mapOf("foodId" to "a", "percent" to "70")))))
        val slot = mapOf("slotId" to "a", "percent" to 100L, "time" to "17:00", "usual" to "dinner")
        assertNotNull(read("mealSlots", mapOf("slots" to listOf(slot))))
        for (bad in listOf("slotId" to "a/b", "time" to "late", "usual" to "brunch", "percent" to null)) {
            assertNull(read("mealSlots", mapOf("slots" to listOf(slot + bad))), "$bad")
        }
    }

    @Test
    fun `what can't be read is left out instead of stopping the app`() {
        val dogFields = dog.fields().stamped()
        for (change in listOf("birthDate" to "2026-99-99", "sex" to "x", "name" to 1L, "createdAt" to "now")) {
            assertNull(dogFrom("dog", dogFields + change), "$change")
        }
        val weightFields = weight.fields("ann", now).stamped()
        for (change in listOf("grams" to 10L, "grams" to "4200", "measuredAt" to null, "decision" to "yes")) {
            assertNull(weightFrom("w", weightFields + change), "$change")
        }
        assertNull(settingFrom("s", mapOf("kind" to "adultWeight", "value" to "8 kg", "effectiveFrom" to now) + stamps))
    }

    @Test
    fun `what was in use before is read back the same, and never stops the weight from being read`() {
        val used = listOf(UsedBefore(null, "ann", instant.minusSeconds(60)), UsedBefore(3_900, "bo", instant))
        for (list in listOf(null, emptyList(), used)) {
            val fields = weight.copy(usedBefore = list).fields("ann", now).stamped()
            assertEquals(list, weightFrom("w", fields)?.usedBefore)
        }
        val good = mapOf("grams" to 3_900L, "by" to "ann", "at" to now)
        val bad = listOf("3900", good, listOf(good, good + ("grams" to 1L)), listOf(good - "at"), listOf(good - "by"))
        for (list in bad) {
            val read = assertNotNull(weightFrom("w", weight.fields("ann", now).stamped() + ("usedBefore" to list)))
            assertNull(read.usedBefore, "$list")
            assertEquals(weight.grams, read.grams)
        }
    }

    @Test
    fun `a change touches only the fields that differ`() {
        assertEquals(emptyMap(), changedFields(dog.fields(), dog.fields()))
        assertEquals(mapOf<String, Any>("name" to "New"), changedFields(dog.fields(), dog.copy(name = "New").fields()))
        val withoutBreed = changedFields(dog.fields(), dog.copy(breed = null).fields())
        assertEquals(setOf("breed"), withoutBreed.keys)
        assertNull(withoutBreed["breed"])
        val corrected = changedFields(weight.fields("bo", now), weight.copy(grams = 4_300).fields("bo", now))
        assertEquals(mapOf<String, Any>("grams" to 4_300), corrected)
        val restored = changedFields(weight.fields("bo", now), weight.copy(deleted = false).fields("bo", now))
        assertEquals(mapOf<String, Any?>("deletedAt" to null), restored)
    }
}

/** Firestore gives whole numbers back as Long. */
internal fun Map<String, Any?>.stored(): Map<String, Any?> = mapValues { it.value.stored() }

private fun Any?.stored(): Any? =
    when (this) {
        is Int -> toLong()
        is Map<*, *> -> mapValues { it.value.stored() }
        is List<*> -> map { it.stored() }
        else -> this
    }
