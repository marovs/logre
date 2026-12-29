package logre.app.food

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.dog.TitleBar
import logre.app.start.LostAccess
import logre.app.today.Problem
import logre.app.today.Small
import logre.app.ui.NotCalculated
import logre.app.ui.SyncLines
import logre.app.ui.WhyThisMuch
import logre.app.ui.amount
import logre.app.ui.day
import logre.app.ui.kcal
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.perDay
import logre.app.ui.time
import logre.domain.dog.DogRecord
import logre.domain.food.BAG_DIFFERENCE_PERCENT
import logre.domain.food.BagCheck
import logre.domain.food.DayPlan
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.bagChecks
import logre.domain.food.mealSlotsWaitUntilTomorrow
import logre.domain.food.savedMealSlots

@Composable
fun FoodScreen(
    onBack: () -> Unit,
    onJoin: () -> Unit,
    viewModel: FoodViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val open = form
    if (open == null || state is FoodState.AccessLost) {
        BackHandler(onBack = onBack)
        FoodContent(state, refused, viewModel, onJoin, onBack)
    } else {
        key(open.id) { FoodFormScreen(open, state as? FoodState.Ready, viewModel) }
    }
}

@Composable
fun FoodContent(
    state: FoodState,
    refused: Boolean,
    actions: FoodActions,
    onJoin: () -> Unit,
    onBack: () -> Unit,
) = Scaffold(topBar = { TitleBar(stringResource(R.string.food_and_meals), onBack) }) { padding ->
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (refused) Text(stringResource(R.string.dog_not_saved), color = MaterialTheme.colorScheme.error)
        when (state) {
            FoodState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            FoodState.CannotStart -> Problem(stringResource(R.string.cannot_start), actions::tryAgain)
            FoodState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
            FoodState.NoStorage -> Problem(stringResource(R.string.no_storage), actions::tryAgain)
            is FoodState.Ready -> {
                val record = state.record
                SyncLines(state.sent, state.current)
                when {
                    record == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    record.hasUnreadable ->
                        Text(stringResource(R.string.dog_incomplete), color = MaterialTheme.colorScheme.error)
                    state.isMissingHere -> Text(stringResource(R.string.dog_not_here))
                    else -> key(record.dog.id) { Feeding(state, record, actions) }
                }
            }
        }
    }
}

@Composable
private fun Feeding(
    state: FoodState.Ready,
    record: DogRecord,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    Text(record.dog.name, style = MaterialTheme.typography.headlineSmall)
    when (val plan = record.plan(state.today)) {
        is DayPlan.NotCalculated -> NotCalculated(plan.reasons, state.current)
        is DayPlan.Calculated -> {
            perDay(record, state.today)?.let { Text(stringResource(R.string.per_day, it)) }
            WhyThisMuch(record, plan)
        }
    }
    Section(stringResource(R.string.foods)) { Foods(record, actions) }
    val foods = record.foods.filterNot { it.deleted }
    if (foods.isNotEmpty()) {
        Section(stringResource(R.string.meals)) {
            val slots = record.savedMealSlots
            for (slot in slots?.slots.orEmpty()) {
                val name = stringResource(R.string.name_and_time, mealName(slot.name), time(slot.time))
                Text(stringResource(R.string.name_and_share, name, slot.percent))
            }
            if (slots != null && record.mealSlotsWaitUntilTomorrow(state.today)) {
                Text(stringResource(R.string.meals_from_tomorrow), color = MaterialTheme.colorScheme.primary)
            }
            if (slots == null) {
                Button(onClick = { actions.open(dogId, FoodForm.Kind.MEALS) }) {
                    Text(stringResource(R.string.choose_meals))
                }
            } else {
                OutlinedButton(onClick = { actions.open(dogId, FoodForm.Kind.MEALS) }) {
                    Text(stringResource(R.string.change_meals))
                }
            }
        }
        Section(stringResource(R.string.amount)) {
            Text(amount(record.amount))
            OutlinedButton(onClick = { actions.open(dogId, FoodForm.Kind.AMOUNT) }) {
                Text(stringResource(R.string.change_amount))
            }
        }
    }
    (record.plan(state.today) as? DayPlan.Calculated)?.let { plan ->
        for (check in record.bagChecks(plan, state.today)) {
            key(check.food.id) {
                Bag(check) { actions.confirmBag(dogId, check.food) }
            }
        }
    }
}

@Composable
internal fun Section(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun Foods(
    record: DogRecord,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    val (deleted, foods) = record.foods.sortedWith(compareBy({ it.createdAt }, { it.id })).partition { it.deleted }
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    for (food in foods) {
        val share =
            record.foodMix
                ?.parts
                .orEmpty()
                .filter { it.foodId == food.id }
                .sumOf { it.percent }
        FoodRow(food, share) { actions.open(dogId, FoodForm.Kind.FOOD, food) }
    }
    val hasMix = record.foodMix != null
    if (foods.isEmpty()) {
        Button(onClick = { actions.open(dogId, FoodForm.Kind.FOOD) }) { Text(stringResource(R.string.add_food)) }
    } else {
        if (foods.size > 1 || !hasMix) {
            Small(stringResource(R.string.shares_help))
            OutlinedButton(onClick = { actions.open(dogId, FoodForm.Kind.SHARES) }) {
                Text(stringResource(R.string.change_shares))
            }
        }
        OutlinedButton(onClick = { actions.open(dogId, FoodForm.Kind.FOOD) }) {
            Text(stringResource(R.string.add_another_food))
        }
    }
    if (deleted.isNotEmpty()) {
        TextButton(onClick = { showsDeleted = !showsDeleted }) {
            Text(stringResource(if (showsDeleted) R.string.hide_deleted_foods else R.string.show_deleted_foods))
        }
    }
    if (showsDeleted) {
        for (food in deleted) {
            Text(food.name)
            TextButton(onClick = { actions.setDeleted(dogId, food, deleted = false) }) {
                Text(stringResource(R.string.restore))
            }
        }
    }
}

@Composable
private fun FoodRow(
    food: Food,
    share: Int,
    onOpen: () -> Unit,
) = Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
    val kind = stringResource(if (food.kind == FoodKind.DRY) R.string.dry_food else R.string.wet_food)
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(food.name)
        Small(stringResource(R.string.food_details, kind, food.kcalPerKg))
        Small(if (share > 0) stringResource(R.string.food_share, share) else stringResource(R.string.food_not_used))
    }
    HorizontalDivider()
}

@Composable
private fun Bag(
    check: BagCheck,
    onStillRight: () -> Unit,
) = Section(stringResource(R.string.bag_check, check.food.name)) {
    Text(
        stringResource(R.string.bag_says, check.bag.gramsPerDay, kilos(check.bag.dogGrams), kcal(check.bagKcal)),
    )
    check.estimateKcal?.let { Text(stringResource(R.string.logre_estimate, kcal(it))) }
    Text(stringResource(R.string.bag_plan, kcal(check.planKcal)))
    if (check.isForAnotherWeight) {
        Text(stringResource(R.string.bag_other_weight))
    } else if (check.isOld) {
        Text(stringResource(R.string.bag_old, day(check.bag.readOn)))
        OutlinedButton(onClick = onStillRight) { Text(stringResource(R.string.still_right)) }
    }
    if (check.differs) {
        Text(
            stringResource(R.string.bag_differs, BAG_DIFFERENCE_PERCENT),
            color = MaterialTheme.colorScheme.error,
        )
    }
}
