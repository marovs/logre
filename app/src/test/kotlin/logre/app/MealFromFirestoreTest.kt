package logre.app

import com.google.firebase.Timestamp
import logre.domain.MealKey
import logre.domain.MealStatus
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
    fun `entries this version can't read never look like a meal that wasn't given`() {
        for (bad in listOf(emptyMap<String, Any>(), entry - "at", entry + ("state" to "new"), "text")) {
            assertEquals(MealStatus.Unreadable, mealFrom(key, mapOf("ann" to bad)).status)
        }
    }
}
