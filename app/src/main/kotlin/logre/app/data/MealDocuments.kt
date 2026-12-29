package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.food.ServedFood
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.PlannedServing
import logre.domain.meal.Resolution
import java.time.LocalDate

internal fun mealFrom(stored: Map<String, Any?>): Meal? =
    readable {
        val key = MealKey(LocalDate.parse(stored["date"] as String), stored["slotId"] as String)
        mealFrom(key, stored["entries"], stored["resolution"])
    }

internal fun mealFrom(
    key: MealKey,
    stored: Any?,
    resolution: Any? = null,
): Meal {
    val entries =
        (stored as? Map<*, *>).orEmpty().map { (entryKey, entry) ->
            readable { entryFrom(entryKey as String, entry as Map<*, *>) }
        }
    return Meal(key, entries.filterNotNull(), hasUnreadable = null in entries, answerFrom(resolution))
}

/** An answer this version can't read counts as no answer, and the question is asked again. */
private fun answerFrom(stored: Any?): Resolution? =
    readable {
        val answer = stored as Map<*, *>
        Resolution(
            answer = answers.entries.first { it.value == answer["answer"] }.key,
            covers =
                (answer["covers"] as List<*>)
                    .map {
                        val log = it as Map<*, *>
                        Resolution.Covered(log["by"] as String, log.time("loggedAt"))
                    }.toSet(),
            by = answer["by"] as String,
            at = answer.time("at"),
        )
    }

internal fun Resolution.fields(): Map<String, Any> =
    mapOf(
        "answer" to answers.getValue(answer),
        "covers" to covers.map { mapOf("by" to it.key, "loggedAt" to Timestamp(it.loggedAt)) },
        "by" to by,
        "at" to Timestamp(at),
    )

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
        eatenPercent = stored["eatenPercent"]?.let { stored.whole("eatenPercent") },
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
        "eatenPercent" to eatenPercent,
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

private val answers = mapOf(Resolution.Answer.SAME to "same", Resolution.Answer.TWICE to "twice")
