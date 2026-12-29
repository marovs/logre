package logre.app.dog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.AsksBeforeLeaving
import logre.app.ui.DateField
import logre.app.ui.DialogButton
import logre.app.ui.Field
import logre.app.ui.LogreDialog
import logre.app.ui.isReadyForTyping
import logre.app.ui.rememberTyped
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightField
import logre.domain.dog.problems
import java.time.LocalDate

@Composable
internal fun WeightFields(
    draft: WeightDraft,
    today: LocalDate,
    problems: Set<WeightField>,
    modifier: Modifier = Modifier,
    onChange: (WeightDraft) -> Unit,
) {
    Field(
        label = stringResource(R.string.weight),
        value = draft.kilos,
        onChange = { onChange(draft.copy(kilos = it)) },
        modifier = modifier,
        problem = if (WeightField.KILOS in problems) stringResource(R.string.weight_problem) else null,
        keyboard = KeyboardType.Decimal,
    )
    DateField(
        label = stringResource(R.string.weighed_on),
        date = draft.date,
        today = today,
        onChange = { onChange(draft.copy(date = it)) },
        problem = if (WeightField.DATE in problems) stringResource(R.string.weighed_on_problem) else null,
    )
}

@Composable
internal fun WeightDialog(
    title: String,
    initial: WeightDraft,
    birthDate: LocalDate,
    today: LocalDate,
    onSave: (WeightDraft) -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { initial }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(birthDate, today)
    AsksBeforeLeaving(typed::isChanged, onClose) { leave ->
        LogreDialog(
            title = title,
            onClose = leave,
            confirm = {
                DialogButton(
                    stringResource(R.string.save),
                    onClick = {
                        isChecked = true
                        if (problems.isEmpty()) {
                            onSave(draft)
                            onClose()
                        }
                    },
                )
            },
            dismiss = { DialogButton(stringResource(R.string.cancel), onClick = leave) },
        ) {
            WeightFields(draft, today, if (isChecked) problems else emptySet(), Modifier.isReadyForTyping()) {
                draft = it
            }
        }
    }
}
