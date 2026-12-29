package logre.app

import androidx.lifecycle.SavedStateHandle
import com.google.firebase.firestore.FirebaseFirestore
import logre.app.data.AppClock
import logre.app.data.FirestoreDogRepository
import logre.app.data.NotedWrites
import logre.app.data.Session
import logre.app.today.ShownDay
import logre.app.today.TodayActions
import logre.app.today.TodayState
import logre.app.today.at
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.dog.AdultWeight
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.Sex
import logre.domain.dog.UsualMeal
import logre.domain.dog.Weight
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.ServedFood
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.ShownMeal
import logre.domain.meal.mealsOn
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A made-up puppy of 14 weeks with dry and wet food and three meals. */
object Samples {
    val outOfDate = Contact.NotUpToDate(LastContact.Unknown)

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

    /** What Ann sees early in the day, who shares the dog with Bo. */
    fun ready(
        record: DogRecord,
        today: LocalDate,
        meals: List<Meal> = emptyList(),
        change: ShownDay.() -> ShownDay = { this },
    ): TodayState.Ready {
        val plan = record.plan(today)
        val morning = today.atTime(6, 0).atZone(record.householdZone).toInstant()
        return TodayState.Ready(
            session = Session("ann", "home", ZoneOffset.UTC),
            dogs = listOf(record.dog),
            shown = ShownDay(record, today, plan, record.mealsOn(today, meals, plan), logged = meals).at(morning).change(),
            names = mapOf("ann" to "Ann", "bo" to "Bo"),
            active = listOf("ann", "bo"),
            sent = true,
            contact = Contact.UpToDate,
            incomplete = false,
        )
    }

    fun given(
        uid: String,
        grams: Int,
        clock: Clock = AppClock(),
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

/** Tells what was asked for, and of which meal, such as "given b". */
fun recordingActions(onCall: (String) -> Unit) =
    Proxy.newProxyInstance(Samples::class.java.classLoader, arrayOf(TodayActions::class.java)) { proxy, method, sent ->
        when (method.name) {
            "equals" -> proxy === sent[0]
            "hashCode" -> 0
            else -> {
                val meal = sent.orEmpty().filterIsInstance<ShownMeal>().firstOrNull()
                onCall(listOfNotNull(method.name, meal?.meal?.key?.slotId).joinToString(" "))
            }
        }
    } as TodayActions
