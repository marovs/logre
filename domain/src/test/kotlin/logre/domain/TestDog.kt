package logre.domain

import java.time.Instant
import java.time.LocalDate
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
