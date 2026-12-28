package logre.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedRecordTest {
    @Test
    fun `a record with every kind of setting survives being saved with the screen`() {
        val parts =
            listOf(
                FoodPart("a", 50, FoodChange.Running("b", born, 7)),
                FoodPart("c", 50, FoodChange.Paused("d", 20)),
            )
        val values =
            listOf(
                LifeStage.Adult(8_000, Activity.LOW),
                Amount.Calculated(10),
                Amount.Pinned(400),
                TreatShare(5),
                MealSlots(listOf(MealSlot("dinner", 100))),
                FoodMix(parts),
            )
        val plain = record(listOf(weight(3_400, dayOld(84), use = true)))
        val full = plain.copy(settings = plain.settings + values.map { setting(it, dayOld(60)) })
        for (record in listOf(plain, full)) {
            val bytes = ByteArrayOutputStream()
            ObjectOutputStream(bytes).use { it.writeObject(record) }
            val read = ObjectInputStream(ByteArrayInputStream(bytes.toByteArray())).use { it.readObject() } as DogRecord
            assertEquals(record, read)
            assertEquals(record.lifeStage, read.lifeStage)
            assertEquals(record.review, read.review)
        }
    }
}
