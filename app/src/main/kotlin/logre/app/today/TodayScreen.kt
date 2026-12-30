package logre.app.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.DialogButton
import logre.app.ui.DogChips
import logre.app.ui.Failed
import logre.app.ui.FoodChangeCard
import logre.app.ui.GuardedCards
import logre.app.ui.KeepsHeight
import logre.app.ui.LoadingPage
import logre.app.ui.LogreButton
import logre.app.ui.LogreDialog
import logre.app.ui.LogreTheme
import logre.app.ui.LostAccess
import logre.app.ui.NoDogYet
import logre.app.ui.PageFrame
import logre.app.ui.SectionHeading
import logre.app.ui.StatusLine
import logre.app.ui.WhyThisMuch
import logre.app.ui.day
import logre.app.ui.holds
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.mealName
import logre.app.ui.rememberPageScroll
import logre.app.ui.shortDay
import logre.app.ui.shows
import logre.domain.contact.Contact
import logre.domain.dog.Dog
import logre.domain.food.DayPlan
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.ShownMeal
import kotlin.math.roundToInt

@Composable
fun TodayScreen(
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
    viewModel: TodayViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val question by viewModel.question.collectAsStateWithLifecycle()
    val meal = viewModel.mealForm.collectAsStateWithLifecycle().value
    val adult = viewModel.adultForm.collectAsStateWithLifecycle().value
    val ready = state as? TodayState.Ready
    val open =
        viewModel.trips.form
            .collectAsStateWithLifecycle()
            .value
    val trip = open?.takeUnless { it.isStoredIn(ready.day(it.dogId)) }
    if (open != null && trip == null) ClosesWhenStored(open, viewModel.trips)
    val openTreat =
        viewModel.treats.form
            .collectAsStateWithLifecycle()
            .value
    val treat = openTreat?.takeUnless { it.isStoredIn(ready.day(it.dogId)) }
    if (openTreat != null && treat == null) ClosesWhenStored(openTreat, viewModel.treats)
    when {
        state is TodayState.AccessLost -> TodayContent(state, refused, viewModel, onDogs, onFood, onJoin)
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
        trip?.isPage == true ->
            key(trip.event.id) { TripFormScreen(trip, ready, viewModel.trips, viewModel::tryAgain) }
        treat?.isPage == true ->
            key(treat.event.id) { TreatFormScreen(treat, ready, viewModel.treats, viewModel::tryAgain) }
        else -> TodayContent(state, refused, viewModel, onDogs, onFood, onJoin, question, trip, treat)
    }
}

@Composable
fun TodayContent(
    state: TodayState,
    refused: Boolean,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    onJoin: () -> Unit,
    question: DayQuestion? = null,
    trip: EventForm? = null,
    treat: EventForm? = null,
) {
    val shown = (state as? TodayState.Ready)?.shown
    if (trip != null && trip.dogId == shown?.record?.dog?.id) TripSheet(trip, actions.trips)
    if (treat != null && treat.dogId == shown?.record?.dog?.id) TreatSheet(treat, shown, actions.treats)
    if (question != null && (shown == null || question.date == shown.date)) WhichDay(question, actions::chooseDay)
    val isOld = (state as? TodayState.Ready)?.contact is Contact.NotUpToDate
    val page = rememberPageScroll(warnsAtOnce = isOld)
    val scroll = page.state
    PageFrame(
        title = shown?.record?.dog?.name ?: stringResource(R.string.today),
        onBack = null,
        subtitle = shown?.let { stringResource(R.string.today_and_date, shortDay(it.date)) },
    ) { padding ->
        GuardedCards(page) { cards ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .shows(cards)
                    .verticalScroll(scroll)
                    .then(if (shown == null) Modifier else Modifier.staysWhenShorter(scroll))
                    .holds(cards),
            ) {
                if (state is TodayState.Ready && shown != null) {
                    key(shown.record.dog.id) { Day(state, shown, refused, actions, onDogs, onFood, scroll) }
                } else {
                    NoDay(state, refused, actions, onDogs, onJoin)
                }
            }
        }
    }
}

/** While there is no dog to show, or none that can be read. */
@Composable
private fun ColumnScope.NoDay(
    state: TodayState,
    refused: Boolean,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onJoin: () -> Unit,
) {
    val isIncomplete = (state as? TodayState.Ready)?.incomplete == true
    if (refused || isIncomplete) {
        MealList {
            if (refused) NotSaved()
            if (isIncomplete) Incomplete()
        }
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
            Failed(stringResource(R.string.no_storage), stringResource(R.string.no_storage_help), actions::tryAgain)
        is TodayState.Ready ->
            if (state.dogs.isEmpty()) {
                if (state.current) {
                    NoDogYet(hasLogresDog = state.sent && !isIncomplete && !refused) { onDogs(null) }
                } else {
                    MealList {
                        Text(stringResource(R.string.no_dogs_here))
                        LogreButton(stringResource(R.string.dogs), { onDogs(null) }, isLarge = true)
                    }
                }
            } else {
                LoadingPage()
            }
    }
}

/** Read aloud in this order: when the dog was fed, the messages, and then the meals. */
@Composable
private fun Day(
    state: TodayState.Ready,
    shown: ShownDay,
    refused: Boolean,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
    onFood: (String) -> Unit,
    scroll: ScrollState,
) {
    val messages = Messages(state, shown, refused)
    val scope = rememberCoroutineScope()
    val seen = remember { BringIntoViewRequester() }
    var line by remember { mutableStateOf(IntSize.Zero) }
    if (state.dogs.size > 1) {
        Box(Modifier.padding(horizontal = LogreTheme.spacing.l)) {
            DogChips(state.dogs, shown.record.dog.id, actions::select, state.needsAnswer)
        }
    }
    val isHappy = state.sent && state.current && messages.isEmpty && shown.isEveryMealGiven()
    StatusLine(status(state, shown), allStatuses(state), Modifier.readAs(0f), hasLogresDog = isHappy)
    MessageSign(
        messages,
        onSee = {
            val top = -line.height.toFloat()
            scope.launch { seen.bringIntoView(Rect(0f, top, 1f, top + scroll.viewportSize)) }
        },
        Modifier.staysInSight(scroll).onSizeChanged { line = it }.readAs(1f),
    )
    MealList(Modifier.readAs(2f)) {
        MissingYesterday(state, shown, actions)
        for (meal in shown.meals) {
            key(meal.meal.key) {
                val isAskedAbout = meal.meal.key == messages.askedAbout
                val modifier = if (isAskedAbout) Modifier.bringIntoViewRequester(seen) else Modifier
                MealCard(state, shown.record.dog.id, meal, actions, canLogNow = true, modifier)
            }
        }
        EventList(state, shown, actions)
        if (!messages.isEmpty) {
            val modifier = if (messages.askedAbout == null) Modifier.bringIntoViewRequester(seen) else Modifier
            MessageList(state, shown, messages, actions, onDogs, modifier)
        }
        val plan = shown.plan
        FoodChangeCard(shown.record, shown.date)
        if (plan is DayPlan.Calculated) WhyThisMuch(shown.record, plan, shown.date)
        LogreButton(stringResource(R.string.food_and_meals), { onFood(shown.record.dog.id) })
        Earlier(state, shown, actions)
    }
}

private fun Modifier.readAs(place: Float) =
    semantics {
        isTraversalGroup = true
        traversalIndex = place
    }

/** Scrolls until it reaches the top, and then stays there while the meals go under it. */
@Composable
private fun Modifier.staysInSight(scroll: ScrollState): Modifier {
    var top by remember { mutableIntStateOf(0) }
    return zIndex(1f)
        .onPlaced { top = it.positionInParent().y.roundToInt() }
        .offset { IntOffset(0, (scroll.value - top).coerceAtLeast(0)) }
}

@Composable
private fun MealList(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.padding(horizontal = LogreTheme.spacing.m, vertical = LogreTheme.spacing.s),
    verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    content = content,
)

/** A meal that is logged meanwhile stays until Today is opened again, so that those of today don't jump up. */
@Composable
private fun MissingYesterday(
    state: TodayState.Ready,
    shown: ShownDay,
    actions: TodayActions,
) {
    val kept = remember(shown.date) { mutableSetOf<MealKey>() }
    if (!shown.isNight) return
    val missing = shown.yesterday.filter { it.meal.status == MealStatus.NotLogged }.map { it.meal.key }
    kept += missing
    val meals = shown.yesterday.filter { it.meal.key in kept }
    if (meals.isEmpty()) return
    SectionHeading(stringResource(R.string.yesterday))
    val help = stringResource(R.string.yesterday_not_logged)
    KeepsHeight(alternatives = { Text(help) }) { if (missing.isNotEmpty()) Text(help) }
    Meals(state, shown.record.dog.id, meals, actions)
    SectionHeading(stringResource(R.string.today))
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
        val text = stringResource(if (isOpen) R.string.hide_earlier else R.string.show_earlier)
        LogreButton(text, { isOpen = !isOpen }, kind = ButtonKind.TEXT)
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
        SectionHeading(title)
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
    isOnColour: Boolean = false,
) = LogreButton(stringResource(R.string.open_dog, dog.name), { onDogs(dog.id) }, isOnColour = isOnColour)

@Composable
private fun WhichDay(
    question: DayQuestion,
    onChoose: (ShownMeal?) -> Unit,
) = LogreDialog(
    stringResource(R.string.which_day),
    onClose = { onChoose(null) },
    confirm = {
        DialogButton(stringResource(R.string.meal_yesterday), { onChoose(question.yesterday) })
        DialogButton(stringResource(R.string.meal_today), { onChoose(question.today) })
    },
    Modifier.ignoresTapsForOthers(question),
    dismiss = { DialogButton(stringResource(R.string.cancel), { onChoose(null) }) },
    DialogProperties(dismissOnClickOutside = false),
) { Text(stringResource(R.string.which_day_help, mealName(question.yesterday.name))) }
