package logre.app.food

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Form
import logre.app.ui.Now
import logre.app.ui.Typed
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

/** [value] is what the form changes. When it is no longer as it was shown, that is told in the form and when leaving. */
@Composable
internal fun FoodPage(
    title: String,
    form: FoodForm,
    now: Now?,
    typed: Typed<*>,
    onClose: () -> Unit,
    value: @Composable (DogRecord) -> String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val by = now?.let { form.changedBy(it.record) }
    val meanwhile: @Composable ColumnScope.() -> Unit = {
        if (now != null && by != null) ChangedMeanwhile(value(now.record), by)
    }
    Form(title, onClose, isChanged = typed::isChanged, meanwhile = meanwhile) {
        meanwhile()
        if (by != null) {
            Text(stringResource(if (form.keepsOthersChanges(by)) R.string.only_yours_saved else R.string.save_again))
        }
        content()
    }
}
