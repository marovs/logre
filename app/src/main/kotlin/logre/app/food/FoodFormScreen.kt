package logre.app.food

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.dog.TitleBar
import logre.app.today.Small
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.Problem
import logre.app.ui.TimeField
import logre.app.ui.amount
import logre.app.ui.decimalSeparator
import logre.app.ui.kcal
import logre.app.ui.kilos
import logre.app.ui.label
import logre.app.ui.mealName
import logre.app.ui.perDay
import logre.app.ui.rememberSaved
import logre.app.ui.time
import logre.domain.dog.DogRecord
import logre.domain.dog.UsualMeal
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.AmountProblem
import logre.domain.food.EnergyUnit
import logre.domain.food.Estimate
import logre.domain.food.Food
import logre.domain.food.FoodDraft
import logre.domain.food.FoodField
import logre.domain.food.FoodKind
import logre.domain.food.FoodMixDraft
import logre.domain.food.FoodMixProblem
import logre.domain.food.MOST_MEALS
import logre.domain.food.MealSlotDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.MealSlotsProblem
import logre.domain.food.changesBag
import logre.domain.food.check
import logre.domain.food.confirmation
import logre.domain.food.energyQuestion
import logre.domain.food.parseWhole
import logre.domain.food.preview
import logre.domain.food.problem
import logre.domain.food.problems
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft
import logre.domain.food.toFoodMixDraft
import logre.domain.food.uses
import logre.domain.food.with
import logre.domain.food.withChanges
import java.time.LocalDate

@Composable
fun FoodFormScreen(
    form: FoodForm,
    state: FoodState.Ready?,
    viewModel: FoodViewModel,
) {
    val now = state?.recordFor(form)?.let { Now(it, state.today) }
    when (form.kind) {
        FoodForm.Kind.FOOD ->
            FoodFields(
                form,
                now,
                viewModel::save,
                viewModel::setDeleted,
                viewModel::tryAgain,
                viewModel::closeForm,
            )
        FoodForm.Kind.SHARES -> Shares(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.MEALS -> Meals(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.AMOUNT -> AmountFields(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
    }
}

/** What a form shows as "now" comes from here, never from when the form was opened. */
internal class Now(
    val record: DogRecord,
    val today: LocalDate,
)

@Composable
private fun SaveButton(
    form: FoodForm,
    now: Now?,
    onTryAgain: () -> Unit,
    onClick: () -> Unit,
) {
    if (now == null) CannotSaveYet(onTryAgain)
    Button(onClick = onClick, enabled = now != null) {
        Text(stringResource(if (form.isWarned) R.string.save_anyway else R.string.save))
    }
}

/** Shown while the dog is being read, and when that fails. */
@Composable
internal fun CannotSaveYet(onTryAgain: () -> Unit) {
    Text(stringResource(R.string.cannot_save_yet))
    OutlinedButton(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
}

/** Tells what somebody else has made of the thing this form changes. */
@Composable
private fun ChangedMeanwhile(
    form: FoodForm,
    now: Now?,
    value: @Composable (DogRecord) -> String,
) {
    if (now == null || form.edited(now.record) == form.edited(form.before)) return
    ChangedMeanwhile(value(now.record))
    val help = if (form.kind == FoodForm.Kind.FOOD) R.string.only_yours_saved else R.string.save_again
    Text(stringResource(help))
}

@Composable
internal fun ChangedMeanwhile(value: String) =
    Text(stringResource(R.string.changed_meanwhile, value), color = MaterialTheme.colorScheme.error)

@Composable
internal fun Form(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    Scaffold(modifier, topBar = { TitleBar(title, onClose) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** What the day's food is now, and what it becomes. Nothing is said about what can't be calculated. */
@Composable
internal fun Preview(
    now: Now?,
    changed: (DogRecord) -> DogRecord?,
) {
    if (now == null) return
    val new = changed(now.record)?.let { perDay(it, now.today) } ?: return
    val old = perDay(now.record, now.today)
    if (old != null) Text(stringResource(R.string.per_day_before, old))
    Text(stringResource(R.string.per_day_after, new), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun FoodFields(
    form: FoodForm,
    now: Now?,
    onSave: (FoodDraft) -> Unit,
    onSetDeleted: (String, Food, Boolean) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val food = form.food
    var draft by rememberSaved { food?.toDraft(decimalSeparator) ?: FoodDraft() }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems()

    @Composable
    fun problem(
        field: FoodField,
        text: Int,
    ) = if (isChecked && field in problems) stringResource(text) else null

    Form(stringResource(if (food == null) R.string.add_food else R.string.edit_food), onClose) {
        ChangedMeanwhile(form, now) { record -> described(record.foods.find { it.id == food?.id }) }
        val bagNow = now?.run { record.foods.find { it.id == food?.id }?.bag }
        if (food != null && now != null && bagNow != food.bag && draft.changesBag(food)) {
            Text(stringResource(R.string.bag_replaced))
        }
        Field(
            label = stringResource(R.string.food_name),
            value = draft.name,
            onChange = { draft = draft.copy(name = it) },
            problem = problem(FoodField.NAME, R.string.food_name_problem),
        )
        Choice(
            label = stringResource(R.string.food_kind),
            options =
                listOf(
                    FoodKind.DRY to stringResource(R.string.dry_food),
                    FoodKind.WET to stringResource(R.string.wet_food),
                ),
            chosen = draft.kind,
            onChoose = { draft = draft.copy(kind = it, unit = null) },
            problem = problem(FoodField.KIND, R.string.food_kind_problem),
        )
        Field(
            label = stringResource(R.string.energy),
            value = draft.energy,
            onChange = { draft = draft.copy(energy = it, unit = null) },
            problem = problem(FoodField.ENERGY, R.string.energy_problem),
            keyboard = KeyboardType.Number,
        )
        Small(stringResource(R.string.energy_help))
        if (isChecked) EnergyQuestion(draft) { draft = draft.copy(unit = it) }
        Text(stringResource(R.string.bag), style = MaterialTheme.typography.titleMedium)
        Small(stringResource(R.string.bag_help))
        Field(
            label = stringResource(R.string.bag_grams),
            value = draft.bagGrams,
            onChange = { draft = draft.copy(bagGrams = it) },
            problem = problem(FoodField.BAG_GRAMS, R.string.bag_grams_problem),
            keyboard = KeyboardType.Number,
        )
        Field(
            label = stringResource(R.string.bag_kilos),
            value = draft.bagKilos,
            onChange = { draft = draft.copy(bagKilos = it) },
            problem = problem(FoodField.BAG_KILOS, R.string.weight_problem),
            keyboard = KeyboardType.Decimal,
        )
        if (food == null) {
            if (form.before.foodMix != null) Small(stringResource(R.string.new_food_not_used))
        } else {
            val changed = now?.let { draft.check(food, food.id, it.today) }?.takeIf { it.kcalPerKg != food.kcalPerKg }
            if (changed != null) {
                Preview(now) { record ->
                    val foods = record.foods.map { if (it.id == food.id) it.withChanges(food, changed) else it }
                    record.copy(foods = foods)
                }
            }
        }
        if (isChecked && problems.isNotEmpty()) Problem(stringResource(R.string.form_has_problems))
        SaveButton(form, now, onTryAgain) {
            isChecked = true
            if (problems.isEmpty()) onSave(draft)
        }
        if (food != null && now != null) {
            if (now.record.uses(food.id)) {
                Small(stringResource(R.string.food_in_use))
            } else {
                TextButton(
                    onClick = {
                        onSetDeleted(form.before.dog.id, food, true)
                        onClose()
                    },
                ) { Text(stringResource(R.string.delete_food)) }
            }
        }
    }
}

@Composable
private fun EnergyQuestion(
    draft: FoodDraft,
    onChoose: (EnergyUnit) -> Unit,
) {
    val typed = parseWhole(draft.energy)
    val options = draft.energyQuestion()
    if (typed == null || options.isEmpty()) return
    Choice(
        label = stringResource(R.string.energy_question, typed),
        options =
            options.map { unit ->
                val text =
                    when (unit) {
                        EnergyUnit.KCAL_PER_KG -> R.string.energy_as_typed
                        EnergyUnit.KCAL_PER_100_G -> R.string.energy_kcal_100
                        EnergyUnit.KJ_PER_KG -> R.string.energy_kj
                        EnergyUnit.KJ_PER_100_G -> R.string.energy_kj_100
                    }
                unit to stringResource(text, typed, unit.toKcalPerKg(typed))
            },
        chosen = draft.unit,
        onChoose = onChoose,
        problem = if (draft.unit == null) stringResource(R.string.energy_unit_problem) else null,
    )
}

@Composable
private fun Shares(
    form: FoodForm,
    now: Now?,
    onSave: (FoodMixDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    var draft by rememberSaved { form.before.toFoodMixDraft() }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = draft.problem()
    Form(stringResource(R.string.change_shares), onClose) {
        ChangedMeanwhile(form, now) { shares(it) }
        Text(stringResource(R.string.shares_help))
        for ((foodId, share) in draft.shares) {
            val name =
                form.before.foods
                    .first { it.id == foodId }
                    .name
            key(foodId) {
                Field(
                    label = stringResource(R.string.share_of, name),
                    value = share,
                    onChange = { draft = draft.copy(shares = draft.shares + (foodId to it)) },
                    keyboard = KeyboardType.Number,
                )
            }
        }
        draft.sum?.let { Text(stringResource(R.string.sum, it)) }
        Preview(now) { record -> draft.check(record)?.let { record.with(it) } }
        if (problem == null && now != null && draft.check(now.record) == null) {
            Problem(stringResource(R.string.stopped_food_deleted))
        }
        if (isChecked && problem != null) {
            Problem(
                stringResource(
                    when (problem) {
                        FoodMixProblem.NUMBER -> R.string.percent_problem
                        FoodMixProblem.SUM -> R.string.sum_problem
                        FoodMixProblem.TOO_MANY -> R.string.too_many_foods
                    },
                ),
            )
        }
        SaveButton(form, now, onTryAgain) {
            isChecked = true
            if (problem == null) onSave(draft)
        }
    }
}

@Composable
private fun Meals(
    form: FoodForm,
    now: Now?,
    onSave: (MealSlotsDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val saved = form.before.savedMealSlots
    var draft by rememberSaved { saved?.toDraft() ?: MealSlotsDraft.threeMeals() }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = draft.problem()
    Form(stringResource(if (saved == null) R.string.choose_meals else R.string.change_meals), onClose) {
        ChangedMeanwhile(form, now) { meals(it) }
        Text(stringResource(R.string.meals_help))
        if (saved != null) Text(stringResource(R.string.meals_from_tomorrow))
        for (slot in draft.slots) {
            key(slot.slotId) {
                MealFields(
                    slot = slot,
                    isChecked = isChecked,
                    onChange = { new ->
                        draft = MealSlotsDraft(draft.slots.map { if (it.slotId == new.slotId) new else it })
                    },
                    onRemove = { draft = draft.withoutMeal(slot.slotId) }.takeIf { draft.slots.size > 1 },
                )
            }
        }
        if (draft.slots.size < MOST_MEALS) {
            OutlinedButton(onClick = { draft = draft.plusMeal() }) { Text(stringResource(R.string.add_meal)) }
        }
        OutlinedButton(onClick = { draft = draft.sharedEqually() }) { Text(stringResource(R.string.share_equally)) }
        draft.sum?.let { Text(stringResource(R.string.sum, it)) }
        if (isChecked && problem != null) {
            val text = if (problem == MealSlotsProblem.SUM) R.string.sum_problem else R.string.form_has_problems
            Problem(stringResource(text))
        }
        SaveButton(form, now, onTryAgain) {
            isChecked = true
            if (problem == null) onSave(draft)
        }
    }
}

@Composable
private fun MealFields(
    slot: MealSlotDraft,
    isChecked: Boolean,
    onChange: (MealSlotDraft) -> Unit,
    onRemove: (() -> Unit)?,
) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val problem = slot.problem()
        Choice(
            label = stringResource(R.string.meal),
            options =
                UsualMeal.entries.map { it to stringResource(it.label()) } +
                    listOf(null to stringResource(R.string.other_meal)),
            chosen = slot.usual,
            onChoose = { onChange(slot.copy(usual = it)) },
        )
        if (slot.usual == null) {
            Field(
                label = stringResource(R.string.name),
                value = slot.own,
                onChange = { onChange(slot.copy(own = it)) },
                problem =
                    if (isChecked && problem == MealSlotsProblem.NAME) stringResource(R.string.name_problem) else null,
            )
        }
        TimeField(stringResource(R.string.time), slot.time) { onChange(slot.copy(time = it)) }
        Field(
            label = stringResource(R.string.share_of_day),
            value = slot.percent,
            onChange = { onChange(slot.copy(percent = it)) },
            problem =
                if (isChecked && problem == MealSlotsProblem.PERCENT) {
                    stringResource(R.string.meal_percent_problem)
                } else {
                    null
                },
            keyboard = KeyboardType.Number,
        )
        if (onRemove != null) TextButton(onClick = onRemove) { Text(stringResource(R.string.remove_meal)) }
    }
}

@Composable
private fun AmountFields(
    form: FoodForm,
    now: Now?,
    onSave: (AmountDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    var draft by rememberSaved { form.before.amount.toDraft() }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = now?.let { draft.problem(it.record, it.today) }
    val estimate = now?.run { record.plan(today).estimate }
    val confirmation = estimate?.let { confirmation(it) }
    val isConfirmed = confirmation != null && draft.confirmation == confirmation
    Form(stringResource(R.string.change_amount), onClose) {
        ChangedMeanwhile(form, now) { amount(it.amount) }
        Text(stringResource(R.string.amount_help))
        if (estimate is Estimate.Calculated) Text(stringResource(R.string.logre_estimate, kcal(estimate.kcal)))
        Choice(
            label = stringResource(R.string.amount),
            options =
                listOf(
                    AmountKind.AS_CALCULATED to stringResource(R.string.amount_as_calculated),
                    AmountKind.LESS to stringResource(R.string.amount_less),
                    AmountKind.MORE to stringResource(R.string.amount_more),
                    AmountKind.PINNED to stringResource(R.string.amount_pinned),
                ),
            chosen = draft.kind,
            onChoose = { draft = AmountDraft(it) },
        )
        if (draft.kind != AmountKind.AS_CALCULATED) {
            val isPinned = draft.kind == AmountKind.PINNED
            Field(
                label = stringResource(if (isPinned) R.string.kcal_per_day else R.string.percent),
                value = draft.number,
                onChange = { draft = draft.copy(number = it, confirmation = null) },
                problem =
                    if (isChecked && problem == AmountProblem.NUMBER) {
                        stringResource(
                            when (draft.kind) {
                                AmountKind.PINNED -> R.string.pinned_problem
                                AmountKind.LESS -> R.string.less_problem
                                else -> R.string.more_problem
                            },
                        )
                    } else {
                        null
                    },
                keyboard = KeyboardType.Number,
            )
            if (isPinned) Small(stringResource(R.string.pinned_help))
        }
        Preview(now) { draft.preview(it) }
        if (isChecked && problem == AmountProblem.TOO_LITTLE_FOOD) Problem(stringResource(R.string.stopped_too_little))
        if (isChecked && (problem == AmountProblem.UNUSUAL || isConfirmed)) {
            Text(
                stringResource(
                    if (estimate is Estimate.Calculated) R.string.amount_unusual else R.string.amount_unchecked,
                ),
                color = MaterialTheme.colorScheme.error,
            )
            Confirmation(stringResource(R.string.amount_is_meant), isConfirmed) {
                draft = draft.copy(confirmation = confirmation.takeIf { _ -> it })
            }
        }
        SaveButton(form, now, onTryAgain) {
            isChecked = true
            if (problem == null) onSave(draft)
        }
    }
}

@Composable
internal fun Confirmation(
    text: String,
    isConfirmed: Boolean,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier
        .fillMaxWidth()
        .toggleable(isConfirmed, role = Role.Checkbox, onValueChange = onChange)
        .padding(vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(isConfirmed, onCheckedChange = null)
    Text(text)
}

@Composable
private fun described(food: Food?): String {
    if (food == null || food.deleted) return stringResource(R.string.weight_is_deleted)
    val kind = stringResource(if (food.kind == FoodKind.DRY) R.string.dry_food else R.string.wet_food)
    val details = stringResource(R.string.food_details, kind, food.kcalPerKg)
    val bag = food.bag ?: return stringResource(R.string.name_and_time, food.name, details)
    return stringResource(
        R.string.food_with_bag,
        food.name,
        details,
        stringResource(R.string.bag_short, bag.gramsPerDay, kilos(bag.dogGrams)),
    )
}

@Composable
private fun shares(record: DogRecord): String =
    record.foodMix
        ?.parts
        .orEmpty()
        .map { part ->
            val name = record.foods.find { it.id == part.foodId }?.name ?: stringResource(R.string.weight_is_deleted)
            stringResource(R.string.name_and_share, name, part.percent)
        }.joinToString()

@Composable
private fun meals(record: DogRecord): String =
    record.savedMealSlots
        ?.slots
        .orEmpty()
        .map {
            val name = stringResource(R.string.name_and_time, mealName(it.name), time(it.time))
            stringResource(R.string.name_and_share, name, it.percent)
        }.joinToString()
