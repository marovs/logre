package logre.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.domain.DayPlan
import logre.domain.MealEntry
import logre.domain.MealStatus
import logre.domain.NotCalculatedReason
import logre.domain.ServedFood
import logre.domain.ShownMeal
import logre.domain.question

@Composable
fun TodayScreen(
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    viewModel: TodayViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    TodayContent(state, refused, viewModel, onDogs, onFood)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayContent(
    state: TodayState,
    refused: Boolean,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
) {
    val shown = (state as? TodayState.Ready)?.shown
    val dogId = shown?.record?.dog?.id
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.today)) },
                actions = { TextButton(onClick = { onDogs(dogId) }) { Text(stringResource(R.string.dogs)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (refused) Text(stringResource(R.string.not_saved), color = MaterialTheme.colorScheme.error)
            when (state) {
                TodayState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                TodayState.CannotStart -> Problem(stringResource(R.string.cannot_start), actions::tryAgain)
                TodayState.AccessLost -> Problem(stringResource(R.string.access_lost), actions::tryAgain)
                is TodayState.Ready -> {
                    if (state.incomplete) {
                        Text(stringResource(R.string.dog_incomplete), color = MaterialTheme.colorScheme.error)
                    }
                    if (!state.sent) Small(stringResource(R.string.not_synced))
                    when {
                        state.dogs.isEmpty() -> {
                            Text(stringResource(if (state.current) R.string.no_dogs else R.string.no_dogs_here))
                            Button(onClick = { onDogs(null) }) { Text(stringResource(R.string.dogs)) }
                        }
                        shown == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        else -> key(shown.record.dog.id) { Day(state, shown, actions, onDogs, onFood) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Problem(
    text: String,
    onTryAgain: () -> Unit,
) {
    Text(text)
    Button(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
}

@Composable
internal fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Day(
    state: TodayState.Ready,
    shown: ShownDay,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
) {
    val dog = shown.record.dog
    DogChips(state.dogs, dog.id, actions::select)
    Text(
        stringResource(R.string.label_and_value, dog.name, day(shown.date)),
        style = MaterialTheme.typography.titleMedium,
    )
    if (!state.current) Small(stringResource(R.string.not_current))
    val plan = shown.plan
    val reasons = (plan as? DayPlan.NotCalculated)?.reasons.orEmpty()
    if (reasons.isNotEmpty()) NotCalculated(reasons, state.current)
    val weightWaits = shown.record.review?.question != null
    if (weightWaits && NotCalculatedReason.WEIGHT_NEEDS_DECISION !in reasons) {
        Text(stringResource(R.string.stopped_weight_question), color = MaterialTheme.colorScheme.error)
    }
    if (reasons.isNotEmpty() || weightWaits) {
        OutlinedButton(onClick = { onDogs(dog.id) }) { Text(stringResource(R.string.open_dog, dog.name)) }
    }
    for (meal in shown.meals) {
        key(meal.meal.key.slotId) { MealCard(state, dog.id, meal, actions) }
    }
    if (plan is DayPlan.Calculated) WhyThisMuch(shown.record, plan)
    OutlinedButton(onClick = { onFood(dog.id) }) { Text(stringResource(R.string.food_and_meals)) }
}

@Composable
private fun MealCard(
    state: TodayState.Ready,
    dogId: String,
    shown: ShownMeal,
    actions: TodayActions,
) {
    val status = shown.meal.status
    val name = mealName(shown.name)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val slot = shown.slot
            Text(
                if (slot == null) name else stringResource(R.string.name_and_time, name, time(slot.time)),
                style = MaterialTheme.typography.titleLarge,
            )
            if (slot == null) Small(stringResource(R.string.meal_not_in_plan))
            when (status) {
                MealStatus.NotLogged -> {
                    Foods(shown.planned?.foods.orEmpty())
                    Text(stringResource(R.string.not_given_yet))
                    val given = stringResource(R.string.mark_given)
                    val description = stringResource(R.string.label_and_value, name, given)
                    Button(
                        onClick = { actions.given(dogId, shown) },
                        modifier = Modifier.semantics { contentDescription = description },
                    ) { Text(given) }
                }
                MealStatus.Unreadable ->
                    Text(stringResource(R.string.unreadable), color = MaterialTheme.colorScheme.error)
                is MealStatus.Logged -> Entry(state, dogId, shown, status.entry, actions)
                is MealStatus.LoggedBySeveral -> {
                    Text(stringResource(R.string.logged_by_several), color = MaterialTheme.colorScheme.error)
                    for (entry in status.entries) key(entry.key) { Entry(state, dogId, shown, entry, actions) }
                }
            }
        }
    }
}

@Composable
private fun Foods(foods: List<ServedFood>) {
    for (food in foods) Text(grams(food), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun Entry(
    state: TodayState.Ready,
    dogId: String,
    shown: ShownMeal,
    entry: MealEntry,
    actions: TodayActions,
) {
    Foods(entry.foods)
    val who =
        when (entry.doneBy) {
            state.session.uid -> stringResource(R.string.you)
            else -> state.names[entry.doneBy] ?: stringResource(R.string.someone_else)
        }
    val text = if (entry.state == MealEntry.State.GIVEN) R.string.given_at_by else R.string.skipped_at_by
    Text(stringResource(text, time(entry.at.atZone(state.session.timeZone).toLocalTime()), who))
    if (entry.by == state.session.uid) {
        TextButton(onClick = { actions.undo(dogId, shown, entry) }) { Text(stringResource(R.string.undo)) }
    }
}
