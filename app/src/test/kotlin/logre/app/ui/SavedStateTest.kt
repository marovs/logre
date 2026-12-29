package logre.app.ui

import androidx.lifecycle.SavedStateHandle
import logre.domain.dog.DogDraft
import logre.domain.dog.WeightDraft
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedStateTest {
    private val draft = WeightDraft("4,2", LocalDate.of(2026, 12, 28))

    /** The class name is stored just before the number that identifies its version. */
    private fun ByteArray.fromAnotherVersion(): ByteArray {
        val name = WeightDraft::class.java.name.toByteArray()
        val start = indices.first { copyOfRange(it, minOf(it + name.size, size)).contentEquals(name) }
        return copyOf().also { it[start + name.size] = (it[start + name.size] + 1).toByte() }
    }

    @Test
    fun `what was saved comes back`() {
        val handle = SavedStateHandle()
        handle.savedValue<WeightDraft>("draft").value = draft
        assertEquals(draft, handle.savedValue<WeightDraft>("draft").value)
        handle.savedValue<WeightDraft>("draft").value = null
        assertNull(handle.savedValue<WeightDraft>("draft").value)
    }

    @Test
    fun `state from another version of the app is dropped instead of stopping it`() {
        val old = pack(draft).fromAnotherVersion()
        for (saved in listOf(old, byteArrayOf(1, 2, 3), byteArrayOf(), "text", pack(DogDraft()))) {
            assertNull(unpack<WeightDraft>(saved))
            assertNull(SavedStateHandle(mapOf("draft" to saved)).savedValue<WeightDraft>("draft").value)
        }
    }

    @Test
    fun `state from before an update is dropped, also when the classes look the same`() {
        val old = pack(draft)
        installedAt++
        assertNull(unpack<WeightDraft>(old))
        assertEquals(draft, unpack<WeightDraft>(pack(draft)))
    }

    @Test
    fun `only bytes are handed to Android`() {
        val handle = SavedStateHandle()
        handle.savedValue<WeightDraft>("draft").value = draft
        assertTrue(handle.get<Any>("draft") is ByteArray)
    }
}
