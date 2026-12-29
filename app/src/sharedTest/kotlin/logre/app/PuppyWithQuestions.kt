package logre.app

import logre.domain.dog.DogRecord
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.food.BagReading
import java.time.Instant
import java.time.ZoneId

/** A made-up puppy with an adult weight and a bag that were looked at so long ago that the app asks about both. */
fun puppyWithQuestions(
    now: Instant,
    zone: ZoneId,
): DogRecord {
    val today = now.atZone(zone).toLocalDate()
    val then = now.minusSeconds(40 * 86_400L)
    val puppy = Samples.puppy(today, zone)
    val bag = BagReading(150, 3_470, today.minusDays(35))
    return puppy.copy(
        dog = puppy.dog.copy(createdAt = then, changedAt = then),
        weights =
            listOf(3_470 to 40L, 3_600 to 20L, 3_700 to 5L).map { (grams, days) ->
                val at = now.minusSeconds(days * 86_400)
                Weight("$days days", grams, at, at, usedBefore = emptyList())
            },
        settings = puppy.settings.map { Setting(it.id, it.value, then, then) },
        foods = puppy.foods.map { it.copy(bag = bag, createdAt = then, updatedAt = then) },
    )
}

/** The newest weight is lower than the one in use, so the app asks about it. */
fun DogRecord.withLowerWeight(now: Instant): DogRecord {
    val at = now.minusSeconds(2 * 86_400L)
    return copy(weights = weights + Weight("low", 3_500, at, at, usedBefore = emptyList()))
}
