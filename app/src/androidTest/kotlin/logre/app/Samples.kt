package logre.app

import androidx.lifecycle.SavedStateHandle
import com.google.firebase.firestore.FirebaseFirestore
import logre.domain.AdultWeight
import logre.domain.Dog
import logre.domain.DogRecord
import logre.domain.Food
import logre.domain.FoodKind
import logre.domain.FoodMix
import logre.domain.FoodPart
import logre.domain.LifeStage
import logre.domain.MealEntry
import logre.domain.MealName
import logre.domain.MealSlot
import logre.domain.MealSlots
import logre.domain.ServedFood
import logre.domain.Setting
import logre.domain.Sex
import logre.domain.UsualMeal
import logre.domain.Weight
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A made-up puppy of 14 weeks with dry and wet food and three meals. */
object Samples {
    val dry = Food("dry", "Dry test", FoodKind.DRY, 3_800)
    val wet = Food("wet", "Wet test", FoodKind.WET, 900)
    val dryAndWet = FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30)))
    val threeMeals =
        MealSlots(
            listOf(
                MealSlot("a", 40, MealName.Usual(UsualMeal.BREAKFAST), LocalTime.of(7, 0)),
                MealSlot("b", 35, MealName.Usual(UsualMeal.LUNCH), LocalTime.of(12, 0)),
                MealSlot("c", 25, MealName.Usual(UsualMeal.DINNER), LocalTime.of(17, 0)),
            ),
        )

    fun puppy(
        today: LocalDate,
        zone: ZoneId,
        name: String = "Test",
    ): DogRecord {
        val weekAgo =
            today
                .minusWeeks(1)
                .atTime(12, 0)
                .atZone(zone)
                .toInstant()
        val settings = listOf(AdultWeight(7_000, 9_000), LifeStage.Puppy, dryAndWet, threeMeals)
        return DogRecord(
            dog = Dog(name, name, today.minusWeeks(14), Sex.FEMALE, createdAt = weekAgo),
            weights = listOf(Weight("first", 3_470, weekAgo, weekAgo)),
            settings = settings.mapIndexed { index, value -> Setting("setting$index", value, weekAgo, weekAgo) },
            householdZone = zone,
            foods = listOf(dry, wet),
        )
    }

    fun given(
        uid: String,
        grams: Int,
        clock: Clock = Clock.systemUTC(),
    ) = MealEntry(
        by = uid,
        doneBy = uid,
        state = MealEntry.State.GIVEN,
        at = clock.instant(),
        foods = listOf(ServedFood("dry", "Dry test", grams, 3_800)),
    )
}

/** Stores a dog the way the app does, stamped with the time it was made. */
suspend fun FirebaseFirestore.store(
    session: Session,
    record: DogRecord,
    writes: NotedWrites,
) {
    val dogs = FirestoreDogRepository(this, Clock.fixed(record.dog.createdAt, session.timeZone), writes)
    dogs.add(session, record.dog, record.settings.map { it.value }, record.weights.single())
    for (food in record.foods) dogs.saveFood(session, record.dog.id, before = null, after = food)
}

/** What is left after Android has ended the app and started it again. */
fun SavedStateHandle.writtenAndRead(): SavedStateHandle {
    fun copy(value: Any?): Any? {
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { it.writeObject(value) }
        return ObjectInputStream(ByteArrayInputStream(bytes.toByteArray())).use { it.readObject() }
    }
    return SavedStateHandle(keys().associateWith { copy(get(it)) })
}
