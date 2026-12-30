package logre.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import logre.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

private const val OLDEST_YEARS = 30L

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    problem: String? = null,
    help: String? = null,
    isEnabled: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
    options: KeyboardOptions = KeyboardOptions(keyboardType = keyboard),
) {
    // Material's own field for a String starts with the cursor before the text, so that 4.3 could become 14.3.
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var last by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        // The form can also fill it in, as Share equally does.
        value = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length)),
        onValueChange = {
            typed = it
            if (it.text != last) onChange(it.text)
            last = it.text
        },
        modifier = modifier.fillMaxWidth().showsMistake(problem),
        enabled = isEnabled,
        textStyle = LogreTheme.text.fieldText,
        label = { Text(label) },
        supportingText =
            when {
                problem != null -> {
                    { FormProblem(problem) }
                }
                help != null -> {
                    { Text(help, style = MaterialTheme.typography.bodyMedium) }
                }
                else -> null
            },
        isError = problem != null,
        singleLine = true,
        keyboardOptions = options,
        shape = LogreTheme.corners.field,
    )
}

/** For the only field in a dialog, so that the keyboard is there at once. */
@Composable
internal fun Modifier.isReadyForTyping(): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    return focusRequester(focus)
}

/** Said with a sign too, never only by colour. */
@Composable
internal fun FormProblem(text: String?) {
    if (text != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s)) {
            val error = MaterialTheme.colorScheme.error
            Sign(R.drawable.ic_error, tint = error)
            Text(text, color = error, style = MaterialTheme.typography.bodyMedium)
        }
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
    isEnabled: Boolean = true,
) = Column(Modifier.showsMistake(problem)) {
    Text(label, style = MaterialTheme.typography.titleSmall)
    ChipRow(Modifier.selectableGroup()) {
        for ((option, text) in options) Chip(text, option == chosen, { onChoose(option) }, isEnabled = isEnabled)
    }
    FormProblem(problem)
}

/** One of several that must be described before anybody can choose. */
internal class Described<T>(
    val value: T,
    val title: String,
    val text: String,
)

/** The problem stands above them, because they can be higher than the screen. */
@Composable
internal fun <T> DescribedChoice(
    label: String,
    options: List<Described<T>>,
    chosen: T?,
    onChoose: (T) -> Unit,
    problem: String? = null,
) {
    Column(Modifier.showsMistake(problem), Arrangement.spacedBy(LogreTheme.spacing.xs)) {
        SectionHeading(label)
        FormProblem(problem)
    }
    val rows =
        options.map<_, @Composable () -> Unit> { option ->
            { DescribedRow(option, option.value == chosen) { onChoose(option.value) } }
        }
    RowCard(*rows.toTypedArray(), modifier = Modifier.selectableGroup())
}

@Composable
private fun DescribedRow(
    option: Described<*>,
    isChosen: Boolean,
    onChoose: () -> Unit,
) = Row(
    Modifier
        .fillMaxWidth()
        .ignoresTapsWhenKeyboardMoves()
        .selectable(isChosen, role = Role.RadioButton, onClick = onChoose)
        .padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.m),
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
) {
    RadioButton(isChosen, onClick = null)
    Column {
        Text(option.title, style = MaterialTheme.typography.titleMedium)
        Text(option.text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** With ordinary text, the room to touch a chip already keeps the rows apart. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = FlowRow(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    verticalArrangement = Arrangement.spacedBy(if (isTextLarge()) LogreTheme.spacing.s else 0.dp),
) { content() }

/** One of several, such as one of the dogs. With [asks] it has a red sign, and that is what is read aloud. */
@Composable
internal fun Chip(
    text: String,
    isChosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    asks: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = isChosen,
        onClick = onClick,
        label = {
            Text(
                text,
                Modifier
                    .padding(vertical = LogreTheme.spacing.s)
                    .semantics { if (asks != null) contentDescription = asks },
                style = MaterialTheme.typography.labelLarge,
            )
        },
        modifier = modifier.ignoresTapsWhenKeyboardMoves(),
        enabled = isEnabled,
        leadingIcon =
            when {
                asks != null -> ({ Sign(R.drawable.ic_error, tint = colors.error) })
                isChosen -> ({ Sign(R.drawable.ic_check) })
                else -> null
            },
        shape = LogreTheme.corners.field,
        colors = FilterChipDefaults.filterChipColors(labelColor = colors.onSurface),
        border =
            FilterChipDefaults.filterChipBorder(
                enabled = isEnabled,
                selected = isChosen,
                borderColor = colors.outline,
                selectedBorderColor = colors.primary,
                selectedBorderWidth = 2.dp,
            ),
    )
}

/** Looks like a field, and opens something to choose from. Read aloud as a button. */
@Composable
internal fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    problem: String? = null,
) = Column(modifier.showsMistake(problem)) {
    Box {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false }.clearAndSetSemantics {},
            readOnly = true,
            textStyle = LogreTheme.text.fieldText,
            label = { Text(label) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_keyboard_arrow_down), contentDescription = null) },
            isError = problem != null,
            shape = LogreTheme.corners.field,
        )
        val words = stringResource(R.string.label_and_value, label, value)
        Box(
            Modifier
                .matchParentSize()
                .clip(LogreTheme.corners.field)
                .ignoresTapsWhenKeyboardMoves()
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    text = AnnotatedString(words)
                    if (problem != null) error(problem)
                },
        )
    }
    if (problem != null) {
        Box(Modifier.padding(start = LogreTheme.spacing.l, top = LogreTheme.spacing.xs)) { FormProblem(problem) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(
    label: String,
    date: LocalDate?,
    today: LocalDate,
    onChange: (LocalDate) -> Unit,
    problem: String? = null,
    days: ClosedRange<LocalDate> = today.minusYears(OLDEST_YEARS).withDayOfYear(1)..today,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val shown = date?.let(::day) ?: stringResource(R.string.choose_date)
    PickerField(label, shown, onClick = { isOpen = true }, problem = problem)
    if (isOpen) {
        val state =
            rememberDatePickerState(
                initialSelectedDateMillis = date?.toUtcMillis(),
                initialDisplayedMonthMillis = (date ?: today).toUtcMillis(),
                yearRange = days.start.year..days.endInclusive.year,
                selectableDates =
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long) = dateFromUtcMillis(utcTimeMillis) in days
                    },
            )
        DatePickerDialog(
            onDismissRequest = { isOpen = false },
            confirmButton = {
                DialogButton(
                    stringResource(R.string.ok),
                    onClick = {
                        state.selectedDateMillis?.let { onChange(dateFromUtcMillis(it)) }
                        isOpen = false
                    },
                )
            },
            dismissButton = { DialogButton(stringResource(R.string.cancel), onClick = { isOpen = false }) },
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
    PickerField(label, time(time), onClick = { isOpen = true })
    if (isOpen) {
        val state = rememberTimePickerState(time.hour, time.minute)
        LogreDialog(
            title = label,
            onClose = { isOpen = false },
            confirm = {
                DialogButton(
                    stringResource(R.string.ok),
                    onClick = {
                        onChange(LocalTime.of(state.hour, state.minute))
                        isOpen = false
                    },
                )
            },
            dismiss = { DialogButton(stringResource(R.string.cancel), onClick = { isOpen = false }) },
        ) { TimeInput(state) }
    }
}

private fun LocalDate.toUtcMillis() = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

private fun dateFromUtcMillis(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
internal fun Confirmation(
    text: String,
    isConfirmed: Boolean,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier
        .fillMaxWidth()
        .ignoresTapsWhenKeyboardMoves()
        .toggleable(isConfirmed, role = Role.Checkbox, onValueChange = onChange)
        .padding(vertical = LogreTheme.spacing.m),
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(isConfirmed, onCheckedChange = null)
    Text(text)
}
