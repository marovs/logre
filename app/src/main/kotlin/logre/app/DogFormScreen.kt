package logre.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import logre.domain.Activity
import logre.domain.DogDraft
import logre.domain.DogField
import logre.domain.Sex
import logre.domain.WeightDraft
import logre.domain.needsAdultFields
import logre.domain.problems
import logre.domain.toDraft

@Composable
fun DogFormScreen(
    form: DogForm,
    onSave: (DogDraft, WeightDraft?) -> Unit,
    onClose: () -> Unit,
) {
    val before = form.before
    var draft by rememberSaveable { mutableStateOf(before?.toDraft(decimalSeparator) ?: DogDraft()) }
    var weight by rememberSaveable { mutableStateOf(WeightDraft("", form.today)) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(form.today, before)
    val weightProblems = if (before == null) weight.problems(draft.birthDate, form.today) else emptySet()
    BackHandler(onBack = onClose)

    @Composable
    fun problem(
        field: DogField,
        text: Int,
    ) = if (isChecked && field in problems) stringResource(text) else null

    val title =
        if (before == null) stringResource(R.string.add_dog) else stringResource(R.string.edit_dog, before.dog.name)
    Scaffold(topBar = { TitleBar(title, onClose) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Field(
                label = stringResource(R.string.name),
                value = draft.name,
                onChange = { draft = draft.copy(name = it) },
                problem = problem(DogField.NAME, R.string.name_problem),
            )
            DateField(
                label = stringResource(R.string.birth_date),
                date = draft.birthDate,
                today = form.today,
                onChange = { draft = draft.copy(birthDate = it) },
                problem = problem(DogField.BIRTH_DATE, R.string.birth_date_problem),
            )
            Choice(
                label = stringResource(R.string.sex),
                options =
                    listOf(
                        Sex.FEMALE to stringResource(R.string.female),
                        Sex.MALE to stringResource(R.string.male),
                    ),
                chosen = draft.sex,
                onChoose = { draft = draft.copy(sex = it) },
                problem = problem(DogField.SEX, R.string.sex_problem),
            )
            Field(
                label = stringResource(R.string.breed),
                value = draft.breed,
                onChange = { draft = draft.copy(breed = it) },
                problem = problem(DogField.BREED, R.string.breed_problem),
            )
            Text(stringResource(R.string.adult_weight), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.adult_weight_hint))
            Field(
                label = stringResource(R.string.lowest),
                value = draft.low,
                onChange = { draft = draft.copy(low = it) },
                keyboard = KeyboardType.Decimal,
            )
            Field(
                label = stringResource(R.string.highest),
                value = draft.high,
                onChange = { draft = draft.copy(high = it) },
                problem = problem(DogField.ADULT_WEIGHT, R.string.adult_weight_problem),
                keyboard = KeyboardType.Decimal,
            )
            if (draft.needsAdultFields(form.today, before)) {
                Text(stringResource(R.string.adult_dog))
                Field(
                    label = stringResource(R.string.target_weight),
                    value = draft.target,
                    onChange = { draft = draft.copy(target = it) },
                    problem = problem(DogField.TARGET, R.string.target_weight_problem),
                    keyboard = KeyboardType.Decimal,
                )
                Choice(
                    label = stringResource(R.string.activity),
                    options =
                        listOf(
                            Activity.LOW to stringResource(R.string.activity_low),
                            Activity.MODERATE to stringResource(R.string.activity_moderate),
                            Activity.HIGH_IMPACT to stringResource(R.string.activity_high_impact),
                        ),
                    chosen = draft.activity,
                    onChoose = { draft = draft.copy(activity = it) },
                    problem = problem(DogField.ACTIVITY, R.string.activity_problem),
                )
            }
            if (before == null) {
                Text(stringResource(R.string.first_weight), style = MaterialTheme.typography.titleMedium)
                WeightFields(weight, form.today, if (isChecked) weightProblems else emptySet()) { weight = it }
            }
            val hasProblems = isChecked && (problems.isNotEmpty() || weightProblems.isNotEmpty())
            if (hasProblems) Problem(stringResource(R.string.form_has_problems))
            Button(
                onClick = {
                    isChecked = true
                    if (problems.isEmpty() && weightProblems.isEmpty()) {
                        onSave(draft, weight.takeIf { before == null })
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        }
    }
}
