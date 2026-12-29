package logre.app.food

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Now
import logre.domain.dog.DogRecord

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
        FoodForm.Kind.SHARES -> SharesForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.MEALS -> MealsForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.AMOUNT -> AmountForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
    }
}

@Composable
internal fun SaveButton(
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

/** Tells what somebody else has made of the thing this form changes. */
@Composable
internal fun ChangedMeanwhile(
    form: FoodForm,
    now: Now?,
    value: @Composable (DogRecord) -> String,
) {
    if (now == null || form.edited(now.record) == form.edited(form.before)) return
    ChangedMeanwhile(value(now.record))
    val help = if (form.kind == FoodForm.Kind.FOOD) R.string.only_yours_saved else R.string.save_again
    Text(stringResource(help))
}
