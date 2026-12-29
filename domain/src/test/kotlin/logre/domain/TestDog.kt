package logre.domain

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
import logre.domain.dog.SettingValue
import logre.domain.dog.Sex
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.dog.changeWeight
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.food.BagReading
import logre.domain.food.Food
import logre.domain.food.FoodKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

val oslo: ZoneId = ZoneId.of("Europe/Oslo")
val born: LocalDate = LocalDate.of(2026, 1, 1)
val adult8kg = AdultWeight(8_000, 8_000)

fun dayOld(
    days: Int,
    hour: Int = 12,
): Instant =
    born
        .plusDays(days.toLong())
        .atTime(hour, 0)
        .atZone(oslo)
        .toInstant()

fun weight(
    grams: Int,
    measured: Instant,
    created: Instant = measured,
    use: Boolean? = null,
    deleted: Boolean = false,
    id: String = "$grams@$measured",
) = Weight(id, grams, measured, created, use?.let { WeightDecision(it, grams) }, deleted)

fun setting(
    value: SettingValue,
    from: Instant = dayOld(50),
    created: Instant = from,
    deletedAt: Instant? = null,
    id: String = "$value@$from",
) = Setting(id, value, from, created, deletedAt)

fun record(
    weights: List<Weight>,
    range: AdultWeight = AdultWeight(7_000, 9_000),
    stage: LifeStage = LifeStage.Puppy,
    rangeFrom: Instant = dayOld(50),
) = DogRecord(
    dog = Dog("dog", "Test", born, Sex.FEMALE, createdAt = dayOld(50)),
    weights = weights,
    settings = listOf(setting(range, rangeFrom), setting(stage)),
    householdZone = oslo,
)

fun food(
    id: String,
    kcalPerKg: Int,
    kind: FoodKind = FoodKind.DRY,
    bag: BagReading? = null,
) = Food(id, "Food $id", kind, kcalPerKg, bag)

fun slot(
    id: String,
    percent: Int,
) = MealSlot(id, percent, MealName.Own(id), LocalTime.NOON)

val dryAndWet = FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30)))
val threeMeals = MealSlots(listOf(slot("breakfast", 40), slot("lunch", 35), slot("dinner", 25)))

/** A puppy of 3.47 kg that gets 497.2 kcal a day when it is 12 weeks old, like the reference case. */
fun fedPuppy(vararg values: SettingValue): DogRecord {
    val plain = record(listOf(weight(3_470, dayOld(84))), range = adult8kg)
    return plain.copy(
        settings =
            plain.settings + listOf(dryAndWet, threeMeals).map { setting(it) } + values.map { setting(it, dayOld(60)) },
        foods = listOf(food("dry", 3_800), food("wet", 900, FoodKind.WET)),
    )
}

/** The record once [by] has changed a weight on a phone that knew all of it. */
fun DogRecord.does(
    changed: Weight,
    at: Instant,
    by: String = "ann",
): DogRecord = with(checkNotNull(changeWeight(changed)).stored(by, at))

fun DogRecord.weighing(id: String): Weight = weights.first { it.id == id }
