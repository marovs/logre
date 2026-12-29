package logre.app.food

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.ui.Failed
import logre.app.ui.GuardedColumn
import logre.app.ui.LoadingPage
import logre.app.ui.LostAccess
import logre.app.ui.NotCalculated
import logre.app.ui.Section
import logre.app.ui.Small
import logre.app.ui.SyncLines
import logre.app.ui.TitleBar
import logre.app.ui.UndoButton
import logre.app.ui.WhyThisMuch
import logre.app.ui.amount
import logre.app.ui.day
import logre.app.ui.described
import logre.app.ui.grams
import logre.app.ui.kcal
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.perDay
import logre.app.ui.rememberPageScroll
import logre.app.ui.time
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.version
import logre.domain.food.BAG_DIFFERENCE_PERCENT
import logre.domain.food.BagCheck
import logre.domain.food.DayPlan
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.PlanChange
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
    val ready = state as? FoodState.Ready
    val scroll =
        rememberPageScroll(
            warns = refused || ready?.record?.hasUnreadable == true,
            isOld = ready?.current == false,
        )
    GuardedColumn(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (refused) Text(stringResource(R.string.dog_not_saved), color = MaterialTheme.colorScheme.error)
        when (state) {
            FoodState.Loading -> LoadingPage()
            FoodState.CannotStart ->
                Failed(
                    stringResource(R.string.cannot_start),
                    stringResource(R.string.cannot_start_help),
                    actions::tryAgain,
                )
            FoodState.AccessLost -> LostAccess(actions::tryAgain, onJoin)
            FoodState.NoStorage ->
                Failed(
                    stringResource(R.string.no_storage),
                    stringResource(R.string.no_storage_help),
                    actions::tryAgain,
                )
            is FoodState.Ready -> {
                val record = state.record
                SyncLines(state.sent, state.current)
                when {
                    record == null -> LoadingPage()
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
    Section(stringResource(R.string.foods)) { Foods(state, record, actions) }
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
            UndoOf(state, dogId, R.string.meals, actions) { it is MealSlots }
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
            UndoOf(state, dogId, R.string.amount, actions) { it is Amount }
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
private fun Foods(
    state: FoodState.Ready,
    record: DogRecord,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    val all = record.foods.sortedWith(compareBy({ it.createdAt }, { it.id }))
    val (deleted, listed) = all.partition { it.deleted && it.id !in state.undoable.deletedIds }
    val foods = listed.filterNot { it.deleted }
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    for (food in listed) {
        if (food.deleted) {
            DeletedFood(dogId, food, actions)
            continue
        }
        val share =
            record.foodMix
                ?.parts
                .orEmpty()
                .filter { it.foodId == food.id }
                .sumOf { it.percent }
        FoodRow(food, share) { actions.open(dogId, FoodForm.Kind.FOOD, food) }
    }
    for (food in state.coming) Small(stringResource(R.string.being_saved, food.name))
    val hasMix = record.foodMix != null
    UndoOf(state, dogId, R.string.change_shares_of, actions) { it is FoodMix }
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
        for (food in deleted) DeletedFood(dogId, food, actions)
    }
}

@Composable
private fun DeletedFood(
    dogId: String,
    food: Food,
    actions: FoodActions,
) = Column {
    Text(food.name)
    Small(stringResource(R.string.food_is_deleted))
    UndoButton(food.name, isRestore = true, food.version) { actions.setDeleted(dogId, food, deleted = false) }
    HorizontalDivider()
}

/** The recent changes of one setting, for as long as they can be taken back. */
@Composable
private fun UndoOf(
    state: FoodState.Ready,
    dogId: String,
    @StringRes what: Int,
    actions: FoodActions,
    isAbout: (SettingValue) -> Boolean,
) {
    for (change in state.undoable.changes) {
        val setting =
            when (change) {
                is PlanChange.BySetting -> change.setting
                is PlanChange.MealsTomorrow -> change.setting
                else -> continue
            }
        if (!isAbout(setting.value)) continue
        val isUndone = setting.deletedAt != null
        key(change.id) {
            if (isUndone) Small(described(setting))
            (change as? PlanChange.BySetting)?.before?.let { foods ->
                Small(stringResource(R.string.per_day_without_change, foods.map { grams(it) }.joinToString()))
            }
            UndoButton(stringResource(what), isUndone, change.id) { actions.undo(dogId, change) }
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
