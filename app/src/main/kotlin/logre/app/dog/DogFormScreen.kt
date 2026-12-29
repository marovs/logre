package logre.app.dog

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
import logre.app.R
import logre.app.food.CannotSaveYet
import logre.app.food.ChangedMeanwhile
import logre.app.ui.Choice
import logre.app.ui.DateField
import logre.app.ui.Field
import logre.app.ui.Problem
import logre.app.ui.TargetQuestion
import logre.app.ui.WeightFields
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.kilos
import logre.app.ui.label
import logre.app.ui.rememberSaved
import logre.domain.dog.Activity
import logre.domain.dog.DogDraft
import logre.domain.dog.DogField
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Sex
import logre.domain.dog.WeightDraft
import logre.domain.dog.changesAdultWeight
import logre.domain.dog.changesLifeStage
import logre.domain.dog.needsAdultFields
import logre.domain.dog.problems
import logre.domain.dog.targetToConfirm
import logre.domain.dog.toDraft
import java.time.LocalDate

@Composable
fun DogFormScreen(
    form: DogForm,
    /** The dog as it is now. Null for a new dog, and while it is being read. */
    now: DogRecord?,
    today: LocalDate,
    onSave: (DogDraft, WeightDraft?) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val before = form.before
    var draft by rememberSaved { before?.toDraft(decimalSeparator) ?: DogDraft() }
    var weight by rememberSaved { WeightDraft("", today) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(today, before)
    val weightProblems = if (before == null) weight.problems(draft.birthDate, today) else emptySet()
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
                today = today,
                onChange = { draft = draft.copy(birthDate = it) },
                problem = problem(DogField.BIRTH_DATE, R.string.birth_date_problem),
            )
            if (before != null && now != null && now.dog.birthDate != before.dog.birthDate) {
                Changed(day(now.dog.birthDate), isReplaced = draft.birthDate != before.dog.birthDate)
            }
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
            if (before != null && now != null && now.adultWeight != before.adultWeight) {
                val range = now.adultWeight?.let { kilos(it) } ?: stringResource(R.string.not_set)
                Changed(range, isReplaced = draft.changesAdultWeight(before))
            }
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
            if (before != null && now != null && now.lifeStage != before.lifeStage) {
                Changed(stage(now.lifeStage), isReplaced = draft.changesLifeStage(today, before))
            }
            if (draft.needsAdultFields(today, before)) {
                Text(stringResource(R.string.adult_dog))
                Field(
                    label = stringResource(R.string.target_weight),
                    value = draft.target,
                    onChange = { draft = draft.copy(target = it) },
                    problem = problem(DogField.TARGET, R.string.target_weight_problem),
                    keyboard = KeyboardType.Decimal,
                )
                TargetQuestion(draft.targetToConfirm(before), draft.confirmed) { draft = draft.copy(confirmed = it) }
                Choice(
                    label = stringResource(R.string.activity),
                    options = Activity.entries.map { it to stringResource(it.label()) },
                    chosen = draft.activity,
                    onChoose = { draft = draft.copy(activity = it) },
                    problem = problem(DogField.ACTIVITY, R.string.activity_problem),
                )
            }
            if (before == null) {
                Text(stringResource(R.string.first_weight), style = MaterialTheme.typography.titleMedium)
                WeightFields(weight, today, if (isChecked) weightProblems else emptySet()) { weight = it }
            }
            val hasProblems = isChecked && (problems.isNotEmpty() || weightProblems.isNotEmpty())
            if (hasProblems) Problem(stringResource(R.string.form_has_problems))
            val canSave = before == null || now != null
            if (!canSave) CannotSaveYet(onTryAgain)
            Button(
                enabled = canSave,
                onClick = {
                    isChecked = true
                    if (problems.isEmpty() && weightProblems.isEmpty()) {
                        onSave(draft, weight.takeIf { before == null })
                    }
                },
            ) { Text(stringResource(if (form.isWarned) R.string.save_anyway else R.string.save)) }
        }
    }
}

@Composable
private fun Changed(
    value: String,
    isReplaced: Boolean,
) {
    ChangedMeanwhile(value)
    Text(stringResource(if (isReplaced) R.string.save_again else R.string.only_yours_saved))
}

@Composable
internal fun stage(stage: LifeStage?): String =
    when (stage) {
        null -> stringResource(R.string.not_set)
        LifeStage.Puppy -> stringResource(R.string.fed_as_puppy)
        is LifeStage.Adult ->
            stringResource(R.string.fed_as_adult, kilos(stage.targetGrams), stringResource(stage.activity.label()))
    }
