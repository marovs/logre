package logre.app

import com.google.firebase.Timestamp
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import logre.domain.PlannedServing
import logre.domain.ServedFood
import java.time.LocalDate

internal fun mealFrom(stored: Map<String, Any?>): Meal? =
    readable {
        mealFrom(MealKey(LocalDate.parse(stored["date"] as String), stored["slotId"] as String), stored["entries"])
    }

internal fun mealFrom(
    key: MealKey,
    stored: Any?,
): Meal {
    val entries =
        (stored as? Map<*, *>).orEmpty().map { (entryKey, entry) ->
            readable { entryFrom(entryKey as String, entry as Map<*, *>) }
        }
    return Meal(key, entries.filterNotNull(), hasUnreadable = null in entries)
}

private fun entryFrom(
    key: String,
    stored: Map<*, *>,
): MealEntry {
    val by = stored["by"] as String
    val at = stored.time("at")
    return MealEntry(
        by = by,
        doneBy = stored["doneBy"] as? String ?: by,
        state = states.entries.first { it.value == stored["state"] }.key,
        at = at,
        deleted = stored["deletedAt"] != null,
        loggedAt = (stored["loggedAt"] as? Timestamp)?.toInstant() ?: at,
        foods = servedFrom(stored["foods"]),
        planned = readable { (stored["planned"] as Map<*, *>?)?.let(::plannedFrom) },
        key = key,
    )
}

private fun servedFrom(stored: Any?): List<ServedFood> =
    (stored as List<*>?).orEmpty().map {
        val food = it as Map<*, *>
        ServedFood(food["foodId"] as String, food["name"] as String, food.whole("grams"), food.whole("kcalPerKg"))
    }

private fun plannedFrom(stored: Map<*, *>) =
    PlannedServing(
        foods = servedFrom(stored["foods"]),
        slotName = (stored["slot"] as Map<*, *>?)?.let(::mealNameFrom),
        dailyKcal = stored.whole("dailyKcal"),
        weightGrams = stored["weightGrams"]?.let { stored.whole("weightGrams") },
        settings = (stored["settings"] as List<*>).map { settingValueFrom(it as Map<*, *>) },
        calculator = stored.whole("calculator"),
    )

internal fun MealEntry.fields(now: Timestamp): Map<String, Any?> =
    mapOf(
        "by" to by,
        "doneBy" to doneBy,
        "state" to states.getValue(state),
        "at" to Timestamp(at),
        "loggedAt" to Timestamp(loggedAt),
        "foods" to foods.map { it.fields() }.ifEmpty { null },
        "planned" to planned?.fields(),
        "deletedAt" to if (deleted) now else null,
    )

private fun ServedFood.fields() = mapOf("foodId" to foodId, "name" to name, "grams" to grams, "kcalPerKg" to kcalPerKg)

private fun PlannedServing.fields() =
    mapOf(
        "foods" to foods.map { it.fields() },
        "slot" to slotName?.fields(),
        "dailyKcal" to dailyKcal,
        "weightGrams" to weightGrams,
        "settings" to settings.map { it.fields() },
        "calculator" to calculator,
    ).filterValues { it != null }

private val states = mapOf(MealEntry.State.GIVEN to "given", MealEntry.State.SKIPPED to "skipped")
