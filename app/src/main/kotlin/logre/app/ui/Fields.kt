package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightField
import logre.domain.dog.problems
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

private const val OLDEST_YEARS = 30

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    problem: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    modifier = modifier.fillMaxWidth(),
    label = { Text(label) },
    supportingText = problem?.let { { Text(it) } },
    isError = problem != null,
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
)

@Composable
internal fun FormProblem(text: String?) {
    if (text != null) {
        Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choice(
    label: String,
    options: List<Pair<T, String>>,
    chosen: T?,
    onChoose: (T) -> Unit,
    problem: String? = null,
) = Column {
    Text(label, style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((option, text) in options) {
            FilterChip(selected = option == chosen, onClick = { onChoose(option) }, label = { Text(text) })
        }
    }
    FormProblem(problem)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(
    label: String,
    date: LocalDate?,
    today: LocalDate,
    onChange: (LocalDate) -> Unit,
    problem: String? = null,
) = Column {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val shown = date?.let(::day) ?: stringResource(R.string.choose_date)
    OutlinedButton(onClick = { isOpen = true }) { Text(stringResource(R.string.label_and_value, label, shown)) }
    FormProblem(problem)
    if (isOpen) {
        val state =
            rememberDatePickerState(
                initialSelectedDateMillis = date?.toUtcMillis(),
                initialDisplayedMonthMillis = (date ?: today).toUtcMillis(),
                yearRange = today.year - OLDEST_YEARS..today.year,
                selectableDates =
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.toUtcMillis()
                    },
            )
        DatePickerDialog(
            onDismissRequest = { isOpen = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { onChange(dateFromUtcMillis(it)) }
                        isOpen = false
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { isOpen = false }) { Text(stringResource(R.string.cancel)) }
            },
        ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeField(
    label: String,
    time: LocalTime,
    onChange: (LocalTime) -> Unit,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { isOpen = true }) { Text(stringResource(R.string.label_and_value, label, time(time))) }
    if (isOpen) {
        val state = rememberTimePickerState(time.hour, time.minute)
        AlertDialog(
            onDismissRequest = { isOpen = false },
            title = { Text(label) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimeInput(state) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onChange(LocalTime.of(state.hour, state.minute))
                        isOpen = false
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { isOpen = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

private fun LocalDate.toUtcMillis() = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

private fun dateFromUtcMillis(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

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

@Composable
internal fun Confirmation(
    text: String,
    isConfirmed: Boolean,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier
        .fillMaxWidth()
        .toggleable(isConfirmed, role = Role.Checkbox, onValueChange = onChange)
        .padding(vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(isConfirmed, onCheckedChange = null)
    Text(text)
}
