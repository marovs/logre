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
import logre.app.ui.Confirmation
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.FormProblem
import logre.app.ui.MayStopSaving
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.Small
import logre.app.ui.amount
import logre.app.ui.kcal
import logre.app.ui.rememberTyped
import logre.domain.food.AmountDraft
import logre.domain.food.AmountKind
import logre.domain.food.AmountProblem
import logre.domain.food.Estimate
import logre.domain.food.confirmation
import logre.domain.food.preview
import logre.domain.food.problem
import logre.domain.food.toDraft

@Composable
internal fun AmountForm(
    form: FoodForm,
    now: Now?,
    onSave: (AmountDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.amount.toDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = now?.let { draft.problem(it.record, it.today) }
    val estimate = now?.run { record.plan(today).estimate }
    val confirmation = estimate?.let { confirmation(it) }
    val isConfirmed = confirmation != null && draft.confirmation == confirmation
    FoodPage(
        stringResource(R.string.change_amount),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { amount(it.amount) },
        isWrong = isChecked && problem != null,
    ) {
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
        if (isChecked && problem == AmountProblem.TOO_LITTLE_FOOD) {
            FormMistake(stringResource(R.string.stopped_too_little))
        }
        if (isChecked && (problem == AmountProblem.UNUSUAL || isConfirmed)) {
            val isKnown = estimate is Estimate.Calculated
            MayStopSaving(stopsSaving = problem == AmountProblem.UNUSUAL) {
                FormProblem(stringResource(if (isKnown) R.string.amount_unusual else R.string.amount_unchecked))
                Confirmation(stringResource(R.string.amount_is_meant), isConfirmed) {
                    draft = draft.copy(confirmation = confirmation.takeIf { _ -> it })
                }
            }
        }
    }
}
