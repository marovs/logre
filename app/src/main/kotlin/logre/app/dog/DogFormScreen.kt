package logre.app.dog

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import logre.app.ui.DateField
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.LogreTheme
import logre.app.ui.SectionHeading
import logre.app.ui.TargetQuestion
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.kilos
import logre.app.ui.label
import logre.app.ui.rememberTyped
import logre.app.ui.showsMistake
import logre.app.ui.stage
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogDraft
import logre.domain.dog.DogField
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.SettingValue
import logre.domain.dog.Sex
import logre.domain.dog.WeightDraft
import logre.domain.dog.asShown
import logre.domain.dog.changesAdultWeight
import logre.domain.dog.changesLifeStage
import logre.domain.dog.dogChangedBy
import logre.domain.dog.needsAdultFields
import logre.domain.dog.problems
import logre.domain.dog.settingChangedBy
import logre.domain.dog.targetToConfirm
import logre.domain.dog.toDraft
import java.time.LocalDate

@Composable
fun DogFormScreen(
    form: DogForm,
    /** The dog as it is now. Null for a new dog, and while it is being read. */
    now: DogRecord?,
    today: LocalDate,
    canSave: Boolean,
    onSave: (DogDraft, WeightDraft?) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val shown = form.before
    val before = form.comparedWith(now)
    val typed = rememberTyped { shown?.toDraft(decimalSeparator) ?: DogDraft() }
    var draft by typed
    val typedWeight = rememberTyped { WeightDraft("", today) }
    var weight by typedWeight
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(today, before)
    val weightProblems = if (before == null) weight.problems(draft.birthDate, today) else emptySet()
    val news = if (now == null) News() else form.news(now)

    @Composable
    fun problem(
        field: DogField,
        text: Int,
    ) = if (isChecked && field in problems) stringResource(text) else null

    val title = shown?.let { stringResource(R.string.change_dog, it.dog.name) } ?: stringResource(R.string.add_dog)
    val hasProblems = isChecked && (problems.isNotEmpty() || weightProblems.isNotEmpty())
    val isWarned = form.isWarned && !hasProblems
    val obstacle: @Composable ColumnScope.() -> Unit = {
        CannotSaveYet(onTryAgain, if (shown == null) R.string.cannot_add_yet else R.string.cannot_save_yet)
    }
    Form(
        title,
        onClose,
        save = stringResource(if (form.isWarned) R.string.save_anyway else R.string.save),
        onSave = {
            isChecked = true
            if (problems.isEmpty() && weightProblems.isEmpty()) {
                onSave(draft, weight.takeIf { before == null })
            }
        },
        canSave = canSave,
        mistake = if (hasProblems) stringResource(R.string.form_has_problems) else null,
        obstacle = if (canSave) null else obstacle,
        isChanged = { typed.isChangedAs { it.asShown(today, before) } || typedWeight.isChanged },
        meanwhile = {
            news.birthDate?.let { Told(it, R.string.birth_date) }
            news.adultWeight?.let { Told(it, R.string.adult_weight) }
            news.lifeStage?.let { Told(it) }
        },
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
        news.birthDate?.let {
            val isReplaced = draft.birthDate != before?.dog?.birthDate
            Changed(it, isReplaced, isWarned && isReplaced)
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
        SectionHeading(stringResource(R.string.adult_weight))
        Text(stringResource(R.string.adult_weight_hint))
        news.adultWeight?.let {
            val isReplaced = before != null && draft.changesAdultWeight(before)
            Changed(it, isReplaced, isWarned && (isReplaced || form.reviewsAdultWeight))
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
        news.lifeStage?.let {
            val isReplaced = before != null && draft.changesLifeStage(today, before)
            Changed(it, isReplaced, isWarned && isReplaced)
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
            TargetQuestion(
                draft.targetToConfirm(before),
                draft.confirmed,
                stopsSaving = isChecked && DogField.TARGET_UNEXPECTED in problems,
            ) { draft = draft.copy(confirmed = it) }
            Choice(
                label = stringResource(R.string.activity),
                options = Activity.entries.map { it to stringResource(it.label()) },
                chosen = draft.activity,
                onChoose = { draft = draft.copy(activity = it) },
                problem = problem(DogField.ACTIVITY, R.string.activity_problem),
            )
        }
        if (before == null) {
            SectionHeading(stringResource(R.string.first_weight))
            WeightFields(weight, today, if (isChecked) weightProblems else emptySet()) { weight = it }
        }
    }
}

/** What is no longer as it was shown when the form was opened, and who changed it. */
private class News(
    val birthDate: New? = null,
    val adultWeight: New? = null,
    val lifeStage: New? = null,
)

private class New(
    val value: String,
    val by: ChangedBy,
)

@Composable
private fun DogForm.news(now: DogRecord): News {
    val shown = before ?: return News()

    fun by(isAbout: (SettingValue) -> Boolean) = now.settingChangedBy(shown, under, session.uid, isAbout)
    val range = now.adultWeight?.let { kilos(it) } ?: stringResource(R.string.not_set)
    val stage = stage(now.lifeStage)
    return News(
        birthDate =
            New(day(now.dog.birthDate), now.dogChangedBy(shown, under, session.uid))
                .takeIf { now.dog.birthDate != shown.dog.birthDate },
        adultWeight = New(range, by { it is AdultWeight }).takeIf { now.adultWeight != shown.adultWeight },
        lifeStage = New(stage, by { it is LifeStage }).takeIf { now.lifeStage != shown.lifeStage },
    )
}

/** The form moves here when it [stopsSaving], like to a mistake. */
@Composable
private fun Changed(
    new: New,
    isReplaced: Boolean,
    stopsSaving: Boolean,
) = Column(
    Modifier.showsMistake(new.value.takeIf { stopsSaving }),
    Arrangement.spacedBy(LogreTheme.spacing.m),
) {
    ChangedMeanwhile(new.value, new.by)
    Text(stringResource(if (isReplaced) R.string.save_again else R.string.only_yours_saved))
}

/** Away from its field, so it says what it is about. */
@Composable
private fun Told(
    new: New,
    @StringRes about: Int? = null,
) {
    if (about != null) SectionHeading(stringResource(about))
    ChangedMeanwhile(new.value, new.by)
}
