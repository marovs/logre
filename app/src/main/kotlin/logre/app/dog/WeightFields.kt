package logre.app.dog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.ui.DateField
import logre.app.ui.Field
import logre.app.ui.rememberSaved
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightField
import logre.domain.dog.problems
import java.time.LocalDate

@Composable
internal fun WeightFields(
    draft: WeightDraft,
    today: LocalDate,
    problems: Set<WeightField>,
    onChange: (WeightDraft) -> Unit,
) {
    Field(
        label = stringResource(R.string.weight),
        value = draft.kilos,
        onChange = { onChange(draft.copy(kilos = it)) },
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
    var draft by rememberSaved { initial }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(birthDate, today)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { WeightFields(draft, today, if (isChecked) problems else emptySet()) { draft = it } }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    isChecked = true
                    if (problems.isEmpty()) {
                        onSave(draft)
                        onClose()
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
