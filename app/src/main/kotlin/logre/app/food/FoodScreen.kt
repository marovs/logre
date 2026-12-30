package logre.app.food

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.ButtonRow
import logre.app.ui.ContactLine
import logre.app.ui.Failed
import logre.app.ui.FoodChangeNow
import logre.app.ui.FoodDayByDay
import logre.app.ui.FormProblem
import logre.app.ui.ListRow
import logre.app.ui.LoadingPage
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.LogreTheme
import logre.app.ui.LostAccess
import logre.app.ui.Message
import logre.app.ui.MessageKind
import logre.app.ui.NotCalculated
import logre.app.ui.Page
import logre.app.ui.RowCard
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.UndoButton
import logre.app.ui.WhyThisMuch
import logre.app.ui.amount
import logre.app.ui.day
import logre.app.ui.described
import logre.app.ui.grams
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.kcal
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.perDay
import logre.app.ui.rememberPageScroll
import logre.app.ui.time
import logre.app.ui.treatShare
import logre.domain.contact.Contact
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.food.BAG_DIFFERENCE_PERCENT
import logre.domain.food.BagCheck
import logre.domain.food.DayPlan
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.OngoingChange
import logre.domain.food.PlanChange
import logre.domain.food.bagChecks
import logre.domain.food.changeEndedBy
import logre.domain.food.changeOn
import logre.domain.food.isChangeNearlyDone
import logre.domain.food.mealSlotsWaitUntilTomorrow
import logre.domain.food.pausedChange
import logre.domain.food.savedMealSlots
import logre.domain.food.with
import java.time.LocalDate
import kotlin.math.roundToInt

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
) {
    val ready = state as? FoodState.Ready
    val isUnsure = ready?.record?.hasUnreadable == true || ready?.contact is Contact.NotUpToDate
    Page(
        stringResource(R.string.food_and_meals),
        onBack = onBack,
        subtitle = ready?.record?.dog?.name,
        scroll = rememberPageScroll(warns = refused || isUnsure),
        line = { if (ready != null) ContactLine(ready.contact, ready.sent, ready.today, ready.session.timeZone) },
    ) {
        if (refused) FormProblem(stringResource(R.string.dog_not_saved))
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
                when {
                    record == null -> LoadingPage()
                    record.hasUnreadable -> FormProblem(stringResource(R.string.dog_incomplete))
                    state.isMissingHere -> FormProblem(stringResource(R.string.dog_not_here))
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
    val plan = record.plan(state.today)
    LogreCard {
        when (plan) {
            is DayPlan.NotCalculated -> NotCalculated(plan.reasons, state.current)
            is DayPlan.Calculated -> {
                perDay(record, state.today)?.let { Text(stringResource(R.string.per_day, it)) }
                WhyThisMuch(record, plan, state.today)
            }
        }
    }
    FoodChange(state, record, actions)
    Foods(state, record, actions)
    if (record.foods.any { !it.deleted }) {
        Meals(state, record, actions)
        DailyAmount(state, record, actions)
        SetAside(state, record, plan, actions)
    }
    if (plan is DayPlan.Calculated) {
        for (check in record.bagChecks(plan, state.today)) {
            key(check.food.id) { Bag(check) { actions.confirmBag(record.dog.id, check.food) } }
        }
    }
}

/** *Pause* and *Resume* come in the same place, so a tap doesn't count right after the buttons have changed. */
@Composable
private fun FoodChange(
    state: FoodState.Ready,
    record: DogRecord,
    actions: FoodActions,
) {
    val mix = record.foodMix ?: return
    val change = mix.changeOn(state.today) ?: return
    val dogId = record.dog.id

    fun open(kind: FoodForm.Kind) = actions.open(dogId, kind)
    SectionHeading(stringResource(R.string.food_change))
    LogreCard(Modifier.ignoresTapsForOthers(mix to change.step)) {
        FoodChangeNow(record, change, state.today)
        if (change.step !is OngoingChange.Step.Paused) FoodDayByDay(record, state.today)
        record.pausedChange(state.today)?.let { paused ->
            Small(stringResource(R.string.pause_help))
            perDay(record.with(paused), state.today)?.let { Small(stringResource(R.string.pause_grams, it)) }
        }
        ButtonRow {
            if (change.step is OngoingChange.Step.Paused) {
                LogreButton(stringResource(R.string.resume), { open(FoodForm.Kind.CHANGE_DAYS) })
            } else if (!record.isChangeNearlyDone(state.today)) {
                if (change.step !is OngoingChange.Step.Starts) {
                    LogreButton(stringResource(R.string.pause), { actions.pauseChange(dogId, mix) })
                }
                LogreButton(stringResource(R.string.change_days), { open(FoodForm.Kind.CHANGE_DAYS) })
            }
            if (change.step is OngoingChange.Step.Starts) {
                LogreButton(stringResource(R.string.cancel_change), { actions.cancelChange(dogId, mix) })
            } else {
                LogreButton(stringResource(R.string.stop), { open(FoodForm.Kind.STOP_CHANGE) })
            }
        }
    }
}

@Composable
private fun Meals(
    state: FoodState.Ready,
    record: DogRecord,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    val slots = record.savedMealSlots
    val meals =
        slots?.slots.orEmpty().map<_, @Composable () -> Unit> { slot ->
            {
                ListRow(
                    stringResource(R.string.name_and_time, mealName(slot.name), time(slot.time)),
                    value = stringResource(R.string.share_in_percent, slot.percent),
                )
            }
        }
    SectionHeading(stringResource(R.string.meals))
    Rows(meals + undoOf(state, dogId, R.string.meals, actions) { it is MealSlots })
    if (slots != null && record.mealSlotsWaitUntilTomorrow(state.today)) {
        Message(MessageKind.NEWS, stringResource(R.string.meals_from_tomorrow))
    }
    LogreButton(
        stringResource(if (slots == null) R.string.choose_meals else R.string.change_meals),
        { actions.open(dogId, FoodForm.Kind.MEALS) },
        kind = if (slots == null) ButtonKind.FILLED else ButtonKind.OUTLINED,
    )
}

@Composable
private fun DailyAmount(
    state: FoodState.Ready,
    record: DogRecord,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    val now: @Composable () -> Unit = { ListRow(amount(record.amount)) }
    SectionHeading(stringResource(R.string.amount))
    Rows(listOf(now) + undoOf(state, dogId, R.string.amount, actions) { it is Amount })
    LogreButton(stringResource(R.string.change_amount), { actions.open(dogId, FoodForm.Kind.AMOUNT) })
}

@Composable
internal fun SetAside(
    state: FoodState.Ready,
    record: DogRecord,
    plan: DayPlan,
    actions: FoodActions,
) {
    val dogId = record.dog.id
    val share = record.treatShare
    val now: @Composable () -> Unit = {
        ListRow(
            treatShare(share),
            text =
                (plan as? DayPlan.Calculated)?.treatKcal?.takeIf { it > 0 }?.let {
                    stringResource(R.string.treats_per_day, kcal(it))
                },
        )
    }
    SectionHeading(stringResource(R.string.treats))
    Rows(listOf(now) + undoOf(state, dogId, R.string.treats, actions) { it is TreatShare })
    LogreButton(stringResource(R.string.set_aside_treats), { actions.open(dogId, FoodForm.Kind.TREATS) })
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
    val used = listed.count { !it.deleted }
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    val rows =
        listed.map<_, @Composable () -> Unit> { food ->
            {
                key(food.id) {
                    if (food.deleted) {
                        DeletedFood(dogId, food, actions)
                    } else {
                        FoodRow(food, record.shareOf(food, state.today), record.isComing(food, state.today)) {
                            actions.open(dogId, FoodForm.Kind.FOOD, food)
                        }
                    }
                }
            }
        }
    SectionHeading(stringResource(R.string.foods))
    Rows(rows + undoOf(state, dogId, R.string.change_shares_of, actions) { it is FoodMix })
    for (food in state.coming) Small(stringResource(R.string.being_saved, food.name))
    if (used == 0) {
        LogreButton(
            stringResource(R.string.add_food),
            { actions.open(dogId, FoodForm.Kind.FOOD) },
            kind = ButtonKind.FILLED,
        )
    } else {
        val canShare = used > 1 || record.foodMix == null
        if (canShare) Small(stringResource(R.string.shares_help))
        ButtonRow {
            if (canShare) {
                LogreButton(stringResource(R.string.change_shares), { actions.open(dogId, FoodForm.Kind.SHARES) })
            }
            LogreButton(stringResource(R.string.add_another_food), { actions.open(dogId, FoodForm.Kind.FOOD) })
            if (used > 1 && record.foodMix != null && record.foodMix?.changeOn(state.today) == null) {
                LogreButton(
                    stringResource(R.string.start_food_change),
                    { actions.open(dogId, FoodForm.Kind.START_CHANGE) },
                )
            }
        }
        if (used == 1) Small(stringResource(R.string.start_food_change_help))
    }
    if (deleted.isNotEmpty()) {
        LogreButton(
            stringResource(if (showsDeleted) R.string.hide_deleted_foods else R.string.show_deleted_foods),
            { showsDeleted = !showsDeleted },
            kind = ButtonKind.TEXT,
        )
        if (showsDeleted) {
            Rows(deleted.map { food -> { key(food.id) { DeletedFood(dogId, food, actions) } } })
        }
    }
}

/** What the dog gets today, also on the way from one food to another. */
private fun DogRecord.shareOf(
    food: Food,
    today: LocalDate,
) = foodMix?.percentPerFood(today)?.get(food.id)?.roundToInt() ?: 0

private fun DogRecord.isComing(
    food: Food,
    today: LocalDate,
) = foodMix?.changeOn(today)?.toId == food.id

@Composable
private fun Rows(rows: List<@Composable () -> Unit>) {
    if (rows.isNotEmpty()) RowCard(*rows.toTypedArray())
}

@Composable
private fun FoodRow(
    food: Food,
    share: Int,
    isComing: Boolean,
    onOpen: () -> Unit,
) {
    val kind = stringResource(if (food.kind == FoodKind.DRY) R.string.dry_food else R.string.wet_food)
    val details = stringResource(R.string.food_details, kind, food.kcalPerKg)
    val used =
        when {
            share > 0 -> stringResource(R.string.food_share, share)
            isComing -> stringResource(R.string.food_is_coming)
            else -> stringResource(R.string.food_not_used)
        }
    ListRow(food.name, Modifier.ignoresTapsForOthers(food.id), text = "$details\n$used", onClick = onOpen)
}

@Composable
private fun DeletedFood(
    dogId: String,
    food: Food,
    actions: FoodActions,
) = Column {
    ListRow(food.name, text = stringResource(R.string.food_is_deleted))
    UnderRow {
        UndoButton(food.name, isRestore = true, food.version) { actions.setDeleted(dogId, food, deleted = false) }
    }
}

/** In line with the text of the row above. */
@Composable
private fun UnderRow(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = LogreTheme.spacing.l), content = content)

/** The recent changes of one setting, for as long as they can be taken back. */
private fun undoOf(
    state: FoodState.Ready,
    dogId: String,
    @StringRes what: Int,
    actions: FoodActions,
    isAbout: (SettingValue) -> Boolean,
): List<@Composable () -> Unit> =
    state.undoable.changes.mapNotNull { change ->
        val setting =
            when (change) {
                is PlanChange.BySetting -> change.setting
                is PlanChange.MealsTomorrow -> change.setting
                is PlanChange.SharesAhead -> change.setting
                else -> null
            }
        val record = state.record
        if (setting == null || record == null || !isAbout(setting.value)) return@mapNotNull null
        val undo: @Composable () -> Unit = {
            key(change.id) {
                UndoOf(change, setting, record, what) { actions.undo(dogId, change) }
            }
        }
        undo
    }

@Composable
private fun UndoOf(
    change: PlanChange,
    setting: Setting,
    record: DogRecord,
    @StringRes what: Int,
    onUndo: () -> Unit,
) = UnderRow {
    val isUndone = setting.deletedAt != null
    val before = (change as? PlanChange.BySetting)?.before
    val isFoodChange =
        (setting.value as? FoodMix)?.parts.orEmpty().any { it.change != null } || record.changeEndedBy(setting) != null
    if (isUndone || isFoodChange || before != null) Spacer(Modifier.height(LogreTheme.spacing.s))
    if (isUndone || isFoodChange) Small(described(setting, record))
    if (before != null) {
        Small(stringResource(R.string.per_day_without_change, before.map { grams(it) }.joinToString()))
    }
    UndoButton(stringResource(what), isUndone, change.id, onUndo)
}

/** Red when the plan and the bag are far apart, and yellow when the bag should be read again. */
@Composable
internal fun Bag(
    check: BagCheck,
    onStillRight: () -> Unit,
) = Message(
    when {
        check.differs -> MessageKind.RED
        check.isOutdated -> MessageKind.YELLOW
        else -> MessageKind.NEWS
    },
    stringResource(R.string.bag_check, check.food.name),
) {
    if (check.differs) Text(stringResource(R.string.bag_differs, BAG_DIFFERENCE_PERCENT))
    Text(
        stringResource(R.string.bag_says, check.bag.gramsPerDay, kilos(check.bag.dogGrams), kcal(check.bagKcal)),
    )
    check.estimateKcal?.let { Text(stringResource(R.string.logre_estimate, kcal(it))) }
    Text(stringResource(R.string.bag_plan, kcal(check.planKcal)))
    if (check.isForAnotherWeight) {
        Text(stringResource(R.string.bag_other_weight))
    } else if (check.isOld) {
        Text(stringResource(R.string.bag_old, day(check.bag.readOn)))
        LogreButton(stringResource(R.string.still_right), onStillRight, isOnColour = true)
    }
}
