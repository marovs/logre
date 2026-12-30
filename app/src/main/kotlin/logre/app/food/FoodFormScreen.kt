package logre.app.food

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Form
import logre.app.ui.MayStopSaving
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
        FoodForm.Kind.START_CHANGE ->
            StartChangeForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.CHANGE_DAYS ->
            ChangeDaysForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.STOP_CHANGE ->
            StopChangeForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
        FoodForm.Kind.TREATS -> TreatShareForm(form, now, viewModel::save, viewModel::tryAgain, viewModel::closeForm)
    }
}

/** [value] is what the form changes. When it is no longer as it was shown, that is told in the form and when leaving. */
@Composable
internal fun FoodPage(
    title: String,
    form: FoodForm,
    now: Now?,
    typed: Typed<*>,
    onSave: () -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
    value: @Composable (DogRecord) -> String,
    isWrong: Boolean,
    mistake: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val by = now?.let { form.changedBy(it.record, it.today) }
    val isOver = now != null && form.isOnlyOver(now.record, now.today)
    val meanwhile: @Composable ColumnScope.() -> Unit = {
        if (now != null && by != null) ChangedMeanwhile(value(now.record), by)
        if (now != null && isOver) ChangedMeanwhile(stringResource(R.string.change_over_meanwhile, value(now.record)))
    }
    val obstacle: @Composable ColumnScope.() -> Unit = { CannotSaveYet(onTryAgain) }
    Form(
        title,
        onClose,
        save = stringResource(if (form.isWarned) R.string.save_anyway else R.string.save),
        onSave = onSave,
        decidesSave = form to now?.record,
        isChanged = typed::isChanged,
        mistake = mistake,
        obstacle = obstacle.takeIf { now == null },
        meanwhile = meanwhile,
    ) {
        if (now != null && (by != null || isOver)) {
            MayStopSaving(form.isWarned && !isWrong) {
                meanwhile()
                Text(
                    stringResource(
                        if (form.keepsWhatIsStored(now.record)) R.string.only_yours_saved else R.string.save_again,
                    ),
                )
            }
        }
        content()
    }
}
