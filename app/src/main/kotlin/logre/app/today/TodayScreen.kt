package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import logre.app.R
import logre.app.ui.CardList
import logre.app.ui.DogChips
import logre.app.ui.Failed
import logre.app.ui.GuardedCards
import logre.app.ui.LoadingPage
import logre.app.ui.LostAccess
import logre.app.ui.SyncLines
import logre.app.ui.WhyThisMuch
import logre.app.ui.WordsInBar
import logre.app.ui.day
import logre.app.ui.holds
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.mealName
import logre.app.ui.shows
import logre.domain.dog.Dog
import logre.domain.food.DayPlan
import logre.domain.meal.MealStatus
import logre.domain.meal.ShownMeal

@Composable
fun TodayScreen(
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    onHousehold: () -> Unit,
    onJoin: () -> Unit,
    viewModel: TodayViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val question by viewModel.question.collectAsStateWithLifecycle()
    val meal = viewModel.mealForm.collectAsStateWithLifecycle().value
    val adult = viewModel.adultForm.collectAsStateWithLifecycle().value
    when {
        state is TodayState.AccessLost -> TodayContent(state, refused, viewModel, onDogs, onFood, onHousehold, onJoin)
        meal != null -> key(meal.id) { MealFormScreen(meal, state as? TodayState.Ready, viewModel) }
        adult != null ->
            key(adult.id) {
                AdultFormScreen(
                    adult,
                    state as? TodayState.Ready,
                    viewModel::save,
                    viewModel::tryAgain,
                    viewModel::closeAdult,
                )
            }
        else -> TodayContent(state, refused, viewModel, onDogs, onFood, onHousehold, onJoin, question)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayContent(
    state: TodayState,
    refused: Boolean,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    onHousehold: () -> Unit,
    onJoin: () -> Unit,
    question: DayQuestion? = null,
) {
    val shown = (state as? TodayState.Ready)?.shown
    if (question != null && (shown == null || question.date == shown.date)) WhichDay(question, actions::chooseDay)
    val dogId = shown?.record?.dog?.id
    val messages = if (state is TodayState.Ready && shown != null) Messages(state, shown, refused) else null
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val seen = remember { BringIntoViewRequester() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.today)) },
                actions = {
                    TextButton(onClick = onHousehold) { WordsInBar { Text(stringResource(R.string.household)) } }
                    TextButton(onClick = { onDogs(dogId) }) { WordsInBar { Text(stringResource(R.string.dogs)) } }
                },
            )
        },
    ) { padding ->
        GuardedCards { cards ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (messages != null) {
                    MessageSign(messages) {
                        val screen = Rect(0f, 0f, 1f, scroll.viewportSize.toFloat())
                        scope.launch { seen.bringIntoView(screen) }
                    }
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .shows(cards)
                        .verticalScroll(scroll)
                        .then(if (messages == null) Modifier else Modifier.staysWhenShorter(scroll))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (refused && messages == null) {
                        Text(stringResource(R.string.not_saved), color = MaterialTheme.colorScheme.error)
                    }
                    when (state) {
                        TodayState.Loading -> LoadingPage()
                        TodayState.CannotStart ->
                            Failed(
                                stringResource(R.string.cannot_start),
                                stringResource(R.string.cannot_start_help),
                                actions::tryAgain,
                            )
                        TodayState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
                        TodayState.NoStorage ->
                            Failed(
                                stringResource(R.string.no_storage),
                                stringResource(R.string.no_storage_help),
                                actions::tryAgain,
                            )
                        is TodayState.Ready -> {
                            if (state.incomplete && messages == null) {
                                Text(stringResource(R.string.dog_incomplete), color = MaterialTheme.colorScheme.error)
                            }
                            SyncLines(state.sent, state.current, R.string.not_current)
                            when {
                                state.dogs.isEmpty() -> {
                                    Text(stringResource(if (state.current) R.string.no_dogs else R.string.no_dogs_here))
                                    Button(onClick = { onDogs(null) }) { Text(stringResource(R.string.dogs)) }
                                }
                                shown == null || messages == null ->
                                    LoadingPage()
                                else ->
                                    key(shown.record.dog.id) {
                                        Day(state, shown, messages, actions, onDogs, onFood, seen, cards)
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Day(
    state: TodayState.Ready,
    shown: ShownDay,
    messages: Messages,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    seen: BringIntoViewRequester,
    cards: CardList,
) {
    val dog = shown.record.dog
    Column(Modifier.holds(cards), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DogChips(state.dogs, dog.id, actions::select)
        Text(
            stringResource(R.string.label_and_value, dog.name, day(shown.date)),
            style = MaterialTheme.typography.titleMedium,
        )
        if (shown.isNight) {
            val missing = shown.yesterday.filter { it.meal.status == MealStatus.NotLogged }
            if (missing.isNotEmpty()) {
                Text(stringResource(R.string.yesterday), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.yesterday_not_logged))
                Meals(state, dog.id, missing, actions)
                Text(stringResource(R.string.today), style = MaterialTheme.typography.titleMedium)
            }
        }
        for (meal in shown.meals) {
            key(meal.meal.key) {
                val isAskedAbout = meal.meal.key == messages.askedAbout
                val modifier = if (isAskedAbout) Modifier.bringIntoViewRequester(seen) else Modifier
                MealCard(state, dog.id, meal, actions, canLogNow = true, modifier)
            }
        }
        if (!messages.isEmpty) {
            val modifier = if (messages.askedAbout == null) Modifier.bringIntoViewRequester(seen) else Modifier
            MessageList(state, shown, messages, actions, onDogs, modifier)
        }
        val plan = shown.plan
        if (plan is DayPlan.Calculated) WhyThisMuch(shown.record, plan)
        OutlinedButton(onClick = { onFood(dog.id) }) { Text(stringResource(R.string.food_and_meals)) }
        Earlier(state, shown, actions)
    }
}

@Composable
private fun Earlier(
    state: TodayState.Ready,
    shown: ShownDay,
    actions: TodayActions,
) {
    val yesterday =
        shown.yesterday.filterNot {
            (shown.isNight && it.meal.status == MealStatus.NotLogged) || it.meal.status is MealStatus.LoggedBySeveral
        }
    val earlier = yesterday + shown.answered
    if (earlier.isEmpty()) return
    key(shown.date) {
        var isOpen by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { isOpen = !isOpen }) {
            Text(stringResource(if (isOpen) R.string.hide_earlier else R.string.show_earlier))
        }
        if (isOpen) MealsByDay(state, shown, earlier, actions)
    }
}

/** Meals from earlier days, under their dates. */
@Composable
internal fun MealsByDay(
    state: TodayState.Ready,
    shown: ShownDay,
    meals: List<ShownMeal>,
    actions: TodayActions,
) {
    val yesterday = shown.date.minusDays(1)
    for ((date, onDate) in meals.groupBy { it.meal.key.date }) {
        val title = if (date == yesterday) stringResource(R.string.yesterday) else day(date)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Meals(state, shown.record.dog.id, onDate, actions, canLogNow = shown.isNight && date == yesterday)
    }
}

@Composable
private fun Meals(
    state: TodayState.Ready,
    dogId: String,
    meals: List<ShownMeal>,
    actions: TodayActions,
    canLogNow: Boolean = true,
) {
    for (meal in meals) key(meal.meal.key) { MealCard(state, dogId, meal, actions, canLogNow) }
}

@Composable
internal fun OpenDog(
    dog: Dog,
    onDogs: (String?) -> Unit,
) = OutlinedButton(onClick = { onDogs(dog.id) }) { Text(stringResource(R.string.open_dog, dog.name)) }

@Composable
private fun WhichDay(
    question: DayQuestion,
    onChoose: (ShownMeal?) -> Unit,
) = AlertDialog(
    onDismissRequest = { onChoose(null) },
    modifier = Modifier.ignoresTapsForOthers(question),
    title = { Text(stringResource(R.string.which_day)) },
    text = { Text(stringResource(R.string.which_day_help, mealName(question.yesterday.name))) },
    confirmButton = {
        TextButton(onClick = { onChoose(question.yesterday) }) { Text(stringResource(R.string.meal_yesterday)) }
        TextButton(onClick = { onChoose(question.today) }) { Text(stringResource(R.string.meal_today)) }
    },
    dismissButton = { TextButton(onClick = { onChoose(null) }) { Text(stringResource(R.string.cancel)) } },
    properties = DialogProperties(dismissOnClickOutside = false),
)
