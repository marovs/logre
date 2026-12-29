package logre.app.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.ui.grams
import logre.app.ui.mealName
import logre.app.ui.time
import logre.domain.meal.MealEntry
import logre.domain.meal.MealStatus
import logre.domain.meal.Resolution
import logre.domain.meal.ServedFood
import logre.domain.meal.ShownMeal

/** What can be done with one meal. */
private class CardActions(
    val state: TodayState.Ready,
    private val dogId: String,
    private val shown: ShownMeal,
    private val actions: TodayActions,
) {
    fun given() = actions.given(dogId, shown)

    fun open(entry: MealEntry? = null) = actions.open(dogId, shown, entry)

    fun undo(entry: MealEntry) = actions.undo(dogId, shown, entry)

    fun restore(entry: MealEntry) = actions.restore(dogId, shown, entry)

    fun eaten(
        entry: MealEntry,
        percent: Int?,
    ) = actions.eaten(dogId, shown, entry, percent)

    fun answer(answer: Resolution.Answer?) = actions.answer(dogId, shown, answer)
}

/** [canLogNow] is false for a day that is over, where the time has to be chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MealCard(
    state: TodayState.Ready,
    dogId: String,
    shown: ShownMeal,
    actions: TodayActions,
    canLogNow: Boolean,
    modifier: Modifier = Modifier,
) {
    val status = shown.meal.status
    val name = mealName(shown.name)
    val card = CardActions(state, dogId, shown, actions)
    Card(modifier.fillMaxWidth().ignoresTapsForOthers(shown to canLogNow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val slot = shown.slot
            Text(
                if (slot == null) name else stringResource(R.string.name_and_time, name, time(slot.time)),
                style = MaterialTheme.typography.titleLarge,
            )
            if (slot == null) Small(stringResource(R.string.meal_not_in_plan))
            when (status) {
                MealStatus.NotLogged -> NotLogged(shown, name, card, canLogNow)
                MealStatus.Unreadable ->
                    Text(stringResource(R.string.unreadable), color = MaterialTheme.colorScheme.error)
                is MealStatus.Logged -> Logged(status, card)
                is MealStatus.LoggedBySeveral -> {
                    Text(stringResource(R.string.logged_by_several), color = MaterialTheme.colorScheme.error)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { card.answer(Resolution.Answer.SAME) }) {
                            Text(stringResource(R.string.same_meal))
                        }
                        OutlinedButton(onClick = { card.answer(Resolution.Answer.TWICE) }) {
                            Text(stringResource(R.string.fed_twice))
                        }
                    }
                    for (entry in status.entries) key(entry.key) { Entry(entry, card) }
                    Others(status.skipped, card)
                }
                is MealStatus.GivenTwice -> {
                    Text(stringResource(R.string.was_fed_twice))
                    for (entry in status.entries) key(entry.key) { Entry(entry, card) }
                    Others(status.skipped, card)
                    ChangeAnswer(card)
                }
            }
            if (status != MealStatus.Unreadable) {
                val logged = shown.meal.current
                if (logged.isNotEmpty() && logged.none { it.by == state.session.uid }) {
                    TextButton(onClick = { card.open() }) { Text(stringResource(R.string.fed_too)) }
                }
                for (entry in shown.meal.entries.filter { it.deleted }) key(entry.key) { Undone(entry, card) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotLogged(
    shown: ShownMeal,
    name: String,
    card: CardActions,
    canLogNow: Boolean,
) {
    val planned = shown.planned
    if (planned != null) Foods(planned.foods) else NoAmounts(card.state.shown)
    Text(stringResource(R.string.not_given_yet))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canLogNow) {
            val given = stringResource(R.string.mark_given)
            val description = stringResource(R.string.label_and_value, name, given)
            Button(
                onClick = card::given,
                modifier = Modifier.semantics { contentDescription = description },
            ) { Text(given) }
        }
        val more = stringResource(if (canLogNow) R.string.more_choices else R.string.log_meal)
        val description = stringResource(R.string.label_and_value, name, more)
        OutlinedButton(
            onClick = { card.open() },
            modifier = Modifier.semantics { contentDescription = description },
        ) { Text(more) }
    }
}

@Composable
private fun ColumnScope.Logged(
    status: MealStatus.Logged,
    card: CardActions,
) {
    Entry(status.entry, card)
    Others(status.others, card)
    if (status.others.any { it.state == MealEntry.State.GIVEN }) ChangeAnswer(card)
}

@Composable
private fun ChangeAnswer(card: CardActions) =
    TextButton(onClick = { card.answer(null) }) { Text(stringResource(R.string.change_answer)) }

@Composable
private fun Others(
    others: List<MealEntry>,
    card: CardActions,
) {
    for (entry in others) {
        key(entry.key) {
            if (entry.state == MealEntry.State.GIVEN) {
                Text(stringResource(R.string.counted_as_same, asLogged(card.state, entry)))
                if (entry.eatenPercent != null) Eaten(entry) { card.eaten(entry, it) }
            } else {
                Text(stringResource(R.string.also_skipped, person(card.state, entry.doneBy)))
            }
            TextButton(onClick = { card.open(entry) }) { Text(stringResource(R.string.correct)) }
        }
    }
}

@Composable
private fun Foods(foods: List<ServedFood>) {
    for (food in foods) Text(grams(food), style = MaterialTheme.typography.headlineSmall)
}

/** As high as the amounts, so that the meals stay where they are when the amounts come or go. */
@Composable
private fun NoAmounts(day: ShownDay?) =
    Box(contentAlignment = Alignment.CenterStart) {
        val parts =
            day
                ?.plan
                ?.settings
                ?.foodMix
                ?.parts
                .orEmpty()
        Column(Modifier.alpha(0f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Foods(
                parts.filter { it.percent > 0 }.mapNotNull { part ->
                    day
                        ?.record
                        ?.foods
                        ?.find { it.id == part.foodId }
                        ?.run { ServedFood(id, name, 100, kcalPerKg) }
                },
            )
        }
        Text(stringResource(R.string.no_amounts))
    }

@Composable
internal fun person(
    state: TodayState.Ready,
    uid: String,
): String =
    if (uid == state.session.uid) {
        stringResource(R.string.you)
    } else {
        state.names[uid] ?: stringResource(R.string.someone_else)
    }

/** Such as "Given 17:05 by you". */
@Composable
internal fun whatHappened(
    state: TodayState.Ready,
    entry: MealEntry,
): String {
    val text = if (entry.state == MealEntry.State.GIVEN) R.string.given_at_by else R.string.skipped_at_by
    val at = time(entry.at.atZone(state.session.timeZone).toLocalTime())
    return stringResource(text, at, person(state, entry.doneBy))
}

/** With the amounts, such as "Given 17:05 by you, 48 g A". */
@Composable
internal fun asLogged(
    state: TodayState.Ready,
    entry: MealEntry,
): String {
    val happened = whatHappened(state, entry)
    if (entry.deleted) return stringResource(R.string.undone_log, happened)
    return (listOf(happened) + entry.foods.map { grams(it) }).joinToString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Entry(
    entry: MealEntry,
    card: CardActions,
) {
    Foods(entry.foods)
    Text(whatHappened(card.state, entry))
    if (entry.state == MealEntry.State.GIVEN) Eaten(entry) { card.eaten(entry, it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { card.open(entry) }) { Text(stringResource(R.string.correct)) }
        if (entry.by == card.state.session.uid) {
            TextButton(onClick = { card.undo(entry) }) { Text(stringResource(R.string.undo)) }
        }
    }
}

@Composable
private fun Undone(
    entry: MealEntry,
    card: CardActions,
) {
    Small(stringResource(R.string.undone_log, whatHappened(card.state, entry)))
    TextButton(onClick = { card.restore(entry) }) { Text(stringResource(R.string.restore)) }
}

private enum class PartEaten(
    val percent: Int?,
    @param:StringRes val text: Int,
) {
    ALL(null, R.string.ate_all),
    MOST(90, R.string.ate_most),
    THREE_QUARTERS(75, R.string.ate_three_quarters),
    HALF(50, R.string.ate_half),
    QUARTER(25, R.string.ate_quarter),
    NOTHING(0, R.string.ate_nothing),
}

/** Null means all of it. */
@Composable
internal fun eaten(percent: Int?): String {
    val part = PartEaten.entries.find { it.percent == percent }
    val howMuch = if (part == null) stringResource(R.string.ate_percent, percent ?: 0) else stringResource(part.text)
    return stringResource(R.string.eaten, howMuch)
}

@Composable
private fun Eaten(
    entry: MealEntry,
    onChoose: (Int?) -> Unit,
) = Box {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val percent = entry.eatenPercent
    val text = if (percent == null) stringResource(R.string.how_much_eaten) else eaten(percent)
    TextButton(onClick = { isOpen = true }) { Text(text) }
    DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
        for (option in PartEaten.entries) {
            DropdownMenuItem(
                text = { Text(stringResource(option.text).replaceFirstChar { it.uppercase() }) },
                onClick = {
                    isOpen = false
                    onChoose(option.percent)
                },
            )
        }
    }
}
