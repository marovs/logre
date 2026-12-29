package logre.app.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.ButtonRow
import logre.app.ui.CardTextButton
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.LogreButton
import logre.app.ui.LogreCard
import logre.app.ui.Now
import logre.app.ui.TimeField
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.label
import logre.app.ui.mealName
import logre.app.ui.rememberTyped
import logre.app.ui.time
import logre.domain.dog.DogRecord
import logre.domain.dog.UsualMeal
import logre.domain.food.MOST_MEALS
import logre.domain.food.MealSlotDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.MealSlotsProblem
import logre.domain.food.problem
import logre.domain.food.savedMealSlots
import logre.domain.food.toDraft

@Composable
internal fun MealsForm(
    form: FoodForm,
    now: Now?,
    onSave: (MealSlotsDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val saved = form.before.savedMealSlots
    val typed = rememberTyped { saved?.toDraft() ?: MealSlotsDraft.threeMeals() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = draft.problem()
    val title = stringResource(if (saved == null) R.string.choose_meals else R.string.change_meals)
    val isWrong = isChecked && problem != null
    val isSumWrong = isWrong && problem == MealSlotsProblem.SUM
    FoodPage(
        title,
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { meals(it) },
        isWrong,
        mistake = if (isWrong && !isSumWrong) stringResource(R.string.form_has_problems) else null,
    ) {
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
        ButtonRow {
            if (draft.slots.size < MOST_MEALS) {
                LogreButton(stringResource(R.string.add_meal), { draft = draft.plusMeal() })
            }
            LogreButton(stringResource(R.string.share_equally), { draft = draft.sharedEqually() })
        }
        draft.sum?.let { Text(stringResource(R.string.sum, it)) }
        FormMistake(if (isSumWrong) stringResource(R.string.sum_problem) else null)
    }
}

@Composable
private fun MealFields(
    slot: MealSlotDraft,
    isChecked: Boolean,
    onChange: (MealSlotDraft) -> Unit,
    onRemove: (() -> Unit)?,
) = LogreCard {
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
    if (onRemove != null) {
        // The next meal comes where this one was.
        CardTextButton(stringResource(R.string.remove_meal), onRemove, Modifier.ignoresTapsForOthers(slot.slotId))
    }
}

@Composable
private fun meals(record: DogRecord): String =
    record.savedMealSlots
        ?.slots
        .orEmpty()
        .map {
            val name = stringResource(R.string.name_and_time, mealName(it.name), time(it.time))
            stringResource(R.string.name_and_share, name, it.percent)
        }.joinToString()
