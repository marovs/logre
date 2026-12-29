package logre.app.today

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.Small
import logre.app.ui.TargetQuestion
import logre.app.ui.decimalSeparator
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.label
import logre.app.ui.rememberTyped
import logre.app.ui.stage
import logre.domain.dog.Activity
import logre.domain.dog.AdultDraft
import logre.domain.dog.DogField
import logre.domain.dog.LifeStage
import logre.domain.dog.adultDraft
import logre.domain.dog.check
import logre.domain.dog.problems
import logre.domain.dog.settingChangedBy
import logre.domain.dog.targetToConfirm
import logre.domain.food.with

@Composable
internal fun AdultFormScreen(
    form: AdultForm,
    state: TodayState.Ready?,
    onSave: (AdultDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.adultDraft(decimalSeparator) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val now = state?.shown?.takeIf { it.record.dog.id == form.before.dog.id }?.let { Now(it.expected, it.date) }
    val expected = now?.record?.adultWeight
    val problems = draft.problems(expected)
    val isOther = now != null && now.record.lifeStage != form.before.lifeStage
    val meanwhile: @Composable ColumnScope.() -> Unit = {
        if (now != null && isOther) {
            ChangedMeanwhile(
                stage(now.record.lifeStage),
                now.record.settingChangedBy(form.before, form.under, form.session.uid) { it is LifeStage },
            )
        }
    }
    Form(
        stringResource(R.string.feed_as_adult),
        onClose,
        Modifier.ignoresTapsForOthers(form to now?.record),
        isChanged = typed::isChanged,
        question = { Modifier.ignoresTapsForOthers(now?.record) },
        meanwhile = meanwhile,
    ) {
        meanwhile()
        if (isOther) Text(stringResource(R.string.save_again))
        Text(stringResource(R.string.can_be_adult))
        Field(
            label = stringResource(R.string.target_weight),
            value = draft.target,
            onChange = { draft = draft.copy(target = it) },
            problem =
                if (isChecked && DogField.TARGET in problems) {
                    stringResource(R.string.target_weight_problem)
                } else {
                    null
                },
            keyboard = KeyboardType.Decimal,
        )
        Small(stringResource(R.string.target_help))
        TargetQuestion(
            draft.targetToConfirm(expected),
            draft.confirmed,
            isChecked && DogField.TARGET_UNEXPECTED in problems,
        ) { draft = draft.copy(confirmed = it) }
        Choice(
            label = stringResource(R.string.activity),
            options = Activity.entries.map { it to stringResource(it.label()) },
            chosen = draft.activity,
            onChoose = { draft = draft.copy(activity = it) },
            problem =
                if (isChecked && DogField.ACTIVITY in problems) stringResource(R.string.activity_problem) else null,
        )
        Preview(now) { record -> draft.check(record.adultWeight)?.let { record.with(it) } }
        if (now == null) CannotSaveYet(onTryAgain)
        Button(
            enabled = now != null,
            onClick = {
                isChecked = true
                if (problems.isEmpty()) onSave(draft)
            },
        ) { Text(stringResource(if (form.isWarned) R.string.save_anyway else R.string.save)) }
    }
}
