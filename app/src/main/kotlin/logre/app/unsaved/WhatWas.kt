package logre.app.unsaved

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.data.bodyCheckFrom
import logre.app.data.documentForFirestore
import logre.app.data.dogFrom
import logre.app.data.eventFrom
import logre.app.data.foodFrom
import logre.app.data.mealFrom
import logre.app.data.settingFrom
import logre.app.data.weightFrom
import logre.app.ui.day
import logre.app.ui.described
import logre.app.ui.eaten
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.spanText
import logre.app.ui.time
import logre.app.ui.toiletText
import logre.app.ui.treatText
import logre.domain.event.Exercise
import logre.domain.event.Sleep
import logre.domain.event.Toilet
import logre.domain.event.Treat
import logre.domain.meal.MealEntry
import logre.domain.meal.Resolution
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.UnsavedLog

/** What a person did, such as "Dinner 28 Dec 2026, given 17:02". Names every part, because any may change the food. */
@Composable
internal fun whatWas(log: UnsavedLog): String {
    val first = log.writes.first()
    if (first.collection == "dogs" && first.isNew) return dog(first)
    val text = log.writes.map { part(it, log) ?: stringResource(R.string.a_change) }.joinToString()
    if (first.collection == "dogs") return text
    return log.dogName?.let { stringResource(R.string.label_and_value, it, text) } ?: text
}

@Composable
private fun part(
    write: NotedWrite,
    log: UnsavedLog,
): String? =
    when (write.collection) {
        "meals" -> meal(write, log)
        "events" -> event(write, log)
        "weights" -> weight(write)
        "foods" -> food(write)
        "bodyChecks" -> bodyCheck(write)
        "settings" -> setting(write, log)
        "dogs" -> dog(write)
        else -> null
    }

private val NotedWrite.collection get() = path.split("/").let { it[it.size - 2] }
private val NotedWrite.id get() = path.substringAfterLast("/")
private val NotedWrite.isNew get() = kind == NotedWrite.Kind.NEW

private fun NotedWrite.changes(field: String) = fields.keys.any { it.last() == field }

private fun Map<String, Any?>?.stored() = this.orEmpty().documentForFirestore()

@Composable
private fun meal(
    write: NotedWrite,
    log: UnsavedLog,
): String? {
    val meal = mealFrom(write.after.stored()) ?: return null
    val key =
        write.fields.keys
            .find { it.first() == "entries" }
            ?.get(1)
    val entry = meal.entries.find { it.key == key }
    val name =
        mealName((meal.entries.sortedByDescending { it.key == key }).firstNotNullOfOrNull { it.planned?.slotName })
    val title = stringResource(R.string.name_and_day, name, day(meal.key.date))
    if (key == null) return stringResource(R.string.label_and_value, title, answer(meal.resolution))
    if (entry == null) return title
    val happened = if (entry.state == MealEntry.State.GIVEN) R.string.meal_given_at else R.string.meal_skipped_at
    val text = stringResource(happened, title, time(entry.at.atZone(log.householdZone).toLocalTime()))
    return when {
        write.kind == NotedWrite.Kind.PART && !entry.deleted -> text
        write.changes(
            "deletedAt",
        ) ||
            entry.deleted -> stringResource(if (entry.deleted) R.string.undone_change else R.string.restored, text)
        write.changes("eatenPercent") && !write.changes("state") ->
            stringResource(R.string.label_and_value, title, eaten(entry.eatenPercent))
        else -> stringResource(R.string.log_changed, text)
    }
}

@Composable
private fun answer(resolution: Resolution?): String =
    stringResource(
        when (resolution?.answer) {
            Resolution.Answer.SAME -> R.string.same_meal
            Resolution.Answer.TWICE -> R.string.fed_twice
            null -> R.string.change_answer
        },
    )

/** Such as "Poo, loose, 28 Dec 2026 17:02". */
@Composable
private fun event(
    write: NotedWrite,
    log: UnsavedLog,
): String? {
    val event = eventFrom(write.id, write.after.stored()) ?: return null
    val what =
        when (val details = event.details) {
            is Toilet -> toiletText(details)
            is Treat -> treatText(details)
            is Sleep, is Exercise -> spanText(event)
        }
    val at = event.startedAt.atZone(log.householdZone)
    val text = listOf(what, stringResource(R.string.name_and_day, day(at.toLocalDate()), time(at.toLocalTime())))
    val whole = text.joinToString()
    return when {
        event.deleted -> stringResource(R.string.undone_change, whole)
        write.isNew -> whole
        write.changes("deletedAt") -> stringResource(R.string.restored, whole)
        else -> stringResource(R.string.log_changed, whole)
    }
}

@Composable
private fun weight(write: NotedWrite): String? {
    val weight = weightFrom(write.id, write.after.stored()) ?: return null
    val grams = kilos(weight.grams)
    val decision = weight.decision
    return when {
        write.isNew && !weight.deleted -> stringResource(R.string.weight_new, grams)
        write.changes("deletedAt") || weight.deleted ->
            stringResource(if (weight.deleted) R.string.weight_removed else R.string.weight_restored, grams)
        write.changes("decision") && !write.changes("grams") && decision != null ->
            stringResource(
                R.string.label_and_value,
                grams,
                stringResource(if (decision.use) R.string.use_weight else R.string.do_not_use_weight),
            )
        else -> stringResource(R.string.weight_changed, grams)
    }
}

@Composable
private fun food(write: NotedWrite): String? {
    val food = foodFrom(write.id, write.after.stored()) ?: return null
    val text =
        when {
            write.isNew && !food.deleted -> R.string.food_new
            !write.changes("deletedAt") -> R.string.food_edited
            food.deleted -> R.string.food_deleted
            else -> R.string.food_restored
        }
    return stringResource(text, food.name)
}

@Composable
private fun bodyCheck(write: NotedWrite): String? {
    val check = bodyCheckFrom(write.id, write.after.stored()) ?: return null
    val text = stringResource(R.string.body_check_scored, check.score)
    return when {
        write.isNew && !check.deleted -> text
        check.deleted -> stringResource(R.string.undone_change, text)
        else -> stringResource(R.string.restored, text)
    }
}

@Composable
private fun setting(
    write: NotedWrite,
    log: UnsavedLog,
): String {
    val setting = settingFrom(write.id, write.after.stored()) ?: return stringResource(R.string.a_change)
    return described(setting, log.foodNames::get)
}

@Composable
private fun dog(write: NotedWrite): String {
    val dog = dogFrom(write.id, write.after.stored()) ?: return stringResource(R.string.a_change)
    if (write.isNew) return stringResource(R.string.dog_new, dog.name)
    val edited = stringResource(R.string.dog_edited, dog.name)
    if (!write.changes("birthDate")) return edited
    val born = stringResource(R.string.label_and_value, stringResource(R.string.birth_date), day(dog.birthDate))
    return listOf(edited, born).joinToString()
}
