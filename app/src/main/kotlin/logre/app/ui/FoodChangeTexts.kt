package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.food.Food
import logre.domain.food.OngoingChange
import logre.domain.food.StopAt
import logre.domain.food.canStopAt
import logre.domain.food.changeOn
import logre.domain.food.foodDayByDay
import java.time.LocalDate
import kotlin.math.roundToInt

private fun List<Food>.nameOf(id: String) = find { it.id == id }?.name

/** Without the names when they aren't known. */
@Composable
private fun title(
    from: String,
    to: String,
    nameOf: (String) -> String?,
): String {
    val old = nameOf(from)
    val new = nameOf(to)
    if (old == null || new == null) return stringResource(R.string.food_change)
    return stringResource(R.string.food_change_from_to, old, new)
}

@Composable
internal fun title(
    change: OngoingChange,
    foods: List<Food>,
): String = title(change.fromId, change.toId, foods::nameOf)

@Composable
internal fun step(step: OngoingChange.Step): String =
    when (step) {
        is OngoingChange.Step.Starts -> stringResource(R.string.change_starts, day(step.on), days(step.days))
        is OngoingChange.Step.Day -> stringResource(R.string.change_day, step.day, step.of)
        is OngoingChange.Step.DaysLeft ->
            if (step.days == 0) {
                stringResource(R.string.change_last_day)
            } else {
                pluralStringResource(R.plurals.change_days_left, step.days, step.days)
            }
        OngoingChange.Step.Paused -> stringResource(R.string.change_paused)
    }

@Composable
private fun days(count: Int) = pluralStringResource(R.plurals.days, count, count)

/** Such as "B gives 43% of the energy that A gave". */
@Composable
internal fun takenOver(
    change: OngoingChange,
    foods: List<Food>,
): String {
    val unknown = stringResource(R.string.weight_is_deleted)
    return stringResource(
        R.string.change_taken_over,
        foods.nameOf(change.toId) ?: unknown,
        change.percent.roundToInt(),
        foods.nameOf(change.fromId) ?: unknown,
    )
}

/** What somebody has saved, also when the change is over by now. A change that this put an end to is told about too. */
@Composable
internal fun described(
    mix: FoodMix,
    nameOf: (String) -> String?,
    ended: OngoingChange?,
): String {
    val part = mix.parts.find { it.change != null }
    val saved =
        when (val change = part?.change) {
            null -> null
            is FoodChange.Paused -> {
                val paused = stringResource(R.string.change_paused_at, change.holdPercent)
                stringResource(R.string.label_and_value, title(part.foodId, change.toFoodId, nameOf), paused)
            }
            is FoodChange.Running -> {
                val plan = stringResource(R.string.change_plan, days(change.days), day(change.startsOn))
                stringResource(R.string.label_and_value, title(part.foodId, change.toFoodId, nameOf), plan)
            }
        }
    val over =
        ended?.let {
            val text = stringResource(R.string.change_ended)
            stringResource(R.string.label_and_value, title(it.fromId, it.toId, nameOf), text)
        }
    return listOfNotNull(over, saved).ifEmpty { listOf(stringResource(R.string.change_shares_of)) }.joinToString("\n")
}

/** How far a food change has come. */
@Composable
internal fun FoodChangeNow(
    record: DogRecord,
    change: OngoingChange,
    today: LocalDate,
) = Column(verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.xs)) {
    Text(title(change, record.foods), style = MaterialTheme.typography.titleMedium)
    Text(step(change.step), style = LogreTheme.text.strong)
    if (change.percent > 0) Text(takenOver(change, record.foods))
    for (at in StopAt.entries) {
        if (!record.canStopAt(at, today)) {
            val name = record.foods.nameOf(if (at == StopAt.OLD_FOOD) change.fromId else change.toId)
            FormProblem(stringResource(R.string.change_food_gone, name ?: stringResource(R.string.a_food)))
        }
    }
}

/** From [today] until only the new food is left. */
@Composable
internal fun FoodDayByDay(
    record: DogRecord,
    today: LocalDate,
) = Column(verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.xs)) {
    SectionHeading(stringResource(R.string.day_by_day))
    for (day in record.foodDayByDay(today)) {
        val foods = day.foods?.map { grams(it) }?.joinToString() ?: stringResource(R.string.no_amounts)
        Text(stringResource(R.string.label_and_value, shortDay(day.date), foods))
    }
    Small(stringResource(R.string.day_by_day_help))
}

/** With what the dog gets that day. */
@Composable
internal fun FoodChangeCard(
    record: DogRecord,
    today: LocalDate,
) {
    val change = record.foodMix?.changeOn(today) ?: return
    LogreCard {
        FoodChangeNow(record, change, today)
        perDay(record, today)?.let { Text(stringResource(R.string.food_today, it)) }
    }
}
