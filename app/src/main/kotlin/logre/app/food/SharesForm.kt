package logre.app.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.rememberTyped
import logre.domain.dog.DogRecord
import logre.domain.food.FoodMixDraft
import logre.domain.food.FoodMixProblem
import logre.domain.food.check
import logre.domain.food.problem
import logre.domain.food.toFoodMixDraft
import logre.domain.food.with

@Composable
internal fun SharesForm(
    form: FoodForm,
    now: Now?,
    onSave: (FoodMixDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.toFoodMixDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = draft.problem()
    val isFoodDeleted = problem == null && now != null && draft.check(now.record) == null
    FoodPage(
        stringResource(R.string.change_shares),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { shares(it) },
        isWrong = isFoodDeleted || (isChecked && problem != null),
    ) {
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
        if (isFoodDeleted) FormMistake(stringResource(R.string.stopped_food_deleted))
        if (isChecked && problem != null) {
            FormMistake(
                stringResource(
                    when (problem) {
                        FoodMixProblem.NUMBER -> R.string.percent_problem
                        FoodMixProblem.SUM -> R.string.sum_problem
                        FoodMixProblem.TOO_MANY -> R.string.too_many_foods
                    },
                ),
            )
        }
    }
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
