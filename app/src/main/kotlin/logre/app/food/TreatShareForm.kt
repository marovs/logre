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
import logre.app.ui.Confirmation
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.FormProblem
import logre.app.ui.MayStopSaving
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.rememberTyped
import logre.app.ui.treatShare
import logre.domain.food.TreatShareDraft
import logre.domain.food.TreatShareProblem
import logre.domain.food.parseWhole
import logre.domain.food.preview
import logre.domain.food.problem
import logre.domain.food.toDraft

@Composable
internal fun TreatShareForm(
    form: FoodForm,
    now: Now?,
    onSave: (TreatShareDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.treatShare.toDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = now?.let { draft.problem(it.record, it.today) }
    val percent = parseWhole(draft.percent)
    val isConfirmed = percent != null && draft.confirmed == percent
    FoodPage(
        stringResource(R.string.set_aside_treats),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { treatShare(it.treatShare) },
        isWrong = isChecked && problem != null,
    ) {
        Text(stringResource(R.string.treat_share_help))
        Field(
            stringResource(R.string.percent),
            draft.percent,
            { draft = TreatShareDraft(it) },
            problem =
                stringResource(R.string.treat_share_problem).takeIf {
                    isChecked && problem == TreatShareProblem.NUMBER
                },
            keyboard = KeyboardType.Number,
        )
        Preview(now) { draft.preview(it) }
        if (isChecked && problem == TreatShareProblem.TOO_LITTLE_FOOD) {
            FormMistake(stringResource(R.string.stopped_too_little))
        }
        if (isChecked && (problem == TreatShareProblem.LARGE || isConfirmed)) {
            MayStopSaving(stopsSaving = problem == TreatShareProblem.LARGE) {
                FormProblem(stringResource(R.string.treat_share_large))
                Confirmation(stringResource(R.string.treat_share_is_meant), isConfirmed) {
                    draft = draft.copy(confirmed = percent.takeIf { _ -> it })
                }
            }
        }
    }
}
