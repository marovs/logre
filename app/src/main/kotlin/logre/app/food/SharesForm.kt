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
import logre.domain.food.FoodMixDraft
import logre.domain.food.FoodMixProblem
import logre.domain.food.changeOn
import logre.domain.food.check
import logre.domain.food.problem
import logre.domain.food.settledOn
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
    val typed = rememberTyped { form.before.toFoodMixDraft(form.openedOn) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = draft.problem()
    val isFoodDeleted = problem == null && now != null && draft.check(now.record, now.today) == null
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
        value = { mixText(it, now?.today ?: form.openedOn) },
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
        now?.record?.foodMix?.settledOn(now.today)?.changeOn(now.today)?.let { change ->
            val from =
                form.before.foods
                    .find { it.id == change.fromId }
                    ?.name
                    .orEmpty()
            val to =
                now.record.foods
                    .find { it.id == change.toId }
                    ?.name
                    .orEmpty()
            val goesOn = draft.check(now.record, now.today)?.changeOn(now.today) != null
            if (problem == null) {
                Text(
                    stringResource(
                        if (goesOn) R.string.shares_change_goes_on else R.string.shares_change_ends,
                        from,
                        to,
                    ),
                )
            }
        }
        Preview(now) { record -> now?.let { draft.check(record, it.today) }?.let { record.with(it) } }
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
