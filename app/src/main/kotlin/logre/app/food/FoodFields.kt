package logre.app.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.LogreButton
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.decimalSeparator
import logre.app.ui.kilos
import logre.app.ui.rememberTyped
import logre.domain.food.EnergyUnit
import logre.domain.food.Food
import logre.domain.food.FoodDraft
import logre.domain.food.FoodField
import logre.domain.food.FoodKind
import logre.domain.food.changesBag
import logre.domain.food.check
import logre.domain.food.energyQuestion
import logre.domain.food.needs
import logre.domain.food.parseWhole
import logre.domain.food.problems
import logre.domain.food.toDraft
import logre.domain.food.uses
import logre.domain.food.withChanges

@Composable
internal fun FoodFields(
    form: FoodForm,
    now: Now?,
    onSave: (FoodDraft) -> Unit,
    onSetDeleted: (String, Food, Boolean) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val food = form.food
    val typed = rememberTyped { food?.toDraft(decimalSeparator) ?: FoodDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems()

    @Composable
    fun problem(
        field: FoodField,
        text: Int,
    ) = if (isChecked && field in problems) stringResource(text) else null

    val title = stringResource(if (food == null) R.string.add_food else R.string.change_food)
    val isWrong = isChecked && problems.isNotEmpty()
    FoodPage(
        title,
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problems.isEmpty()) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { record -> described(record.foods.find { it.id == food?.id }) },
        isWrong,
        mistake = if (isWrong) stringResource(R.string.form_has_problems) else null,
    ) {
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
        SectionHeading(stringResource(R.string.bag))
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
            val old = now?.let { form.foodBefore(it.record) } ?: food
            val changed = now?.let { draft.check(old, food.id, it.today) }?.takeIf { it.kcalPerKg != old.kcalPerKg }
            if (changed != null) {
                Preview(now) { record ->
                    val foods = record.foods.map { if (it.id == food.id) it.withChanges(old, changed) else it }
                    record.copy(foods = foods)
                }
            }
        }
        if (food != null && now != null) {
            if (now.record.uses(food.id, now.today)) {
                Small(stringResource(R.string.food_in_use))
            } else if (now.record.needs(food.id, now.today)) {
                Small(stringResource(R.string.food_used_yesterday))
            } else {
                LogreButton(
                    stringResource(R.string.delete_food),
                    onClick = {
                        onSetDeleted(form.before.dog.id, food, true)
                        onClose()
                    },
                )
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
