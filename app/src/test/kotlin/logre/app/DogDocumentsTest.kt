package logre.app

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import logre.domain.Activity
import logre.domain.AdultWeight
import logre.domain.Dog
import logre.domain.LifeStage
import logre.domain.Sex
import logre.domain.Weight
import logre.domain.WeightDecision
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DogDocumentsTest {
    private val instant = Instant.parse("2026-12-28T17:00:00Z")
    private val now = Timestamp(instant)
    private val stamps = mapOf("createdBy" to "ann", "createdAt" to now, "updatedBy" to "ann", "updatedAt" to now)
    private val dog = Dog("dog", "Test", LocalDate.of(2026, 10, 1), Sex.MALE, "Mixed", instant)
    private val weight =
        Weight("w", 4_200, instant, instant, WeightDecision(use = false, grams = 4_200), deleted = true)

    /** Firestore gives whole numbers back as Long. */
    private fun Map<String, Any?>.stored(): Map<String, Any?> = mapValues { it.value.stored() } + stamps

    private fun Any?.stored(): Any? =
        when (this) {
            is Int -> toLong()
            is Map<*, *> -> mapValues { it.value.stored() }
            else -> this
        }

    @Test
    fun `everything stored is read back the same`() {
        assertEquals(dog, dogFrom("dog", dog.fields().stored()))
        assertEquals(weight, weightFrom("w", weight.fields("ann", now).stored()))
        val adults = Activity.entries.map { LifeStage.Adult(8_000, it) }
        for (value in adults + LifeStage.Puppy + AdultWeight(7_000, 9_000)) {
            val fields = value.fields() + mapOf("effectiveFrom" to now)
            assertEquals(value, settingFrom("s", fields.stored())?.value)
        }
    }

    @Test
    fun `what can't be read is left out instead of stopping the app`() {
        val dogFields = dog.fields().stored()
        for (change in listOf("birthDate" to "2026-99-99", "sex" to "x", "name" to 1L, "createdAt" to "now")) {
            assertNull(dogFrom("dog", dogFields + change), "$change")
        }
        val weightFields = weight.fields("ann", now).stored()
        for (change in listOf("grams" to 10L, "grams" to "4200", "measuredAt" to null, "decision" to "yes")) {
            assertNull(weightFrom("w", weightFields + change), "$change")
        }
        assertNull(settingFrom("s", mapOf("kind" to "adultWeight", "value" to "8 kg", "effectiveFrom" to now) + stamps))
    }

    @Test
    fun `a change touches only the fields that differ`() {
        assertEquals(emptyMap(), changedFields(dog.fields(), dog.fields()))
        assertEquals(mapOf<String, Any>("name" to "New"), changedFields(dog.fields(), dog.copy(name = "New").fields()))
        val withoutBreed = changedFields(dog.fields(), dog.copy(breed = null).fields())
        assertEquals(setOf("breed"), withoutBreed.keys)
        assertEquals(FieldValue.delete(), withoutBreed["breed"])
        val corrected = changedFields(weight.fields("bo", now), weight.copy(grams = 4_300).fields("bo", now))
        assertEquals(mapOf<String, Any>("grams" to 4_300), corrected)
        assertNotNull(
            changedFields(weight.fields("bo", now), weight.copy(deleted = false).fields("bo", now))["deletedAt"],
        )
    }
}
