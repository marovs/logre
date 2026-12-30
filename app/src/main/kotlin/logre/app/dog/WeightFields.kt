package logre.app.dog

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
import logre.app.ui.DateField
import logre.app.ui.Field
import logre.app.ui.FormDialog
import logre.app.ui.MayStopSaving
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.isReadyForTyping
import logre.app.ui.kilos
import logre.app.ui.rememberTyped
import logre.domain.dog.DogRecord
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightField
import logre.domain.dog.day
import logre.domain.dog.isReplacedBy
import logre.domain.dog.kilosText
import logre.domain.dog.problems
import logre.domain.dog.saysTheSameAs
import logre.domain.dog.weightChangedBy
import java.time.LocalDate
import java.time.ZoneId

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

/** [news] is what has happened to the weight since the dialog was opened. */
@Composable
internal fun WeightDialog(
    title: String,
    initial: WeightDraft,
    birthDate: LocalDate?,
    today: LocalDate,
    onSave: (WeightDraft) -> Unit,
    onClose: () -> Unit,
    isWarned: Boolean = false,
    decidesSave: Any = Unit,
    obstacle: (@Composable ColumnScope.() -> Unit)? = null,
    news: WeightNews? = null,
) {
    val typed = rememberTyped { initial }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = draft.problems(birthDate, today)
    FormDialog(
        title,
        onClose,
        save = stringResource(if (isWarned) R.string.save_anyway else R.string.save),
        onSave = {
            isChecked = true
            if (problems.isEmpty()) onSave(draft)
        },
        decidesSave = decidesSave,
        isChanged = typed::isChanged,
        obstacle = obstacle,
        meanwhile = { news?.run { Told() } },
    ) {
        if (news != null) {
            MayStopSaving(isWarned && problems.isEmpty()) {
                news.Told()
                news.WhatIsSaved(draft)
            }
        }
        WeightFields(draft, today, if (isChecked) problems else emptySet(), Modifier.isReadyForTyping()) {
            draft = it
        }
    }
}

/** The weight that is being corrected is no longer as it was shown. [now] is the dog, and [weight] is one of its. */
internal class WeightNews(
    private val form: WeightForm,
    private val now: DogRecord,
    private val weight: Weight,
) {
    @Composable
    fun Told() =
        ChangedMeanwhile(described(weight, form.zone), now.weightChangedBy(form.before, form.under, form.session.uid))

    @Composable
    fun WhatIsSaved(draft: WeightDraft) {
        if (weight.deleted) Text(stringResource(R.string.weight_stays_deleted))
        val isReplaced = weight.isReplacedBy(draft, form.before, form.under, form.zone)
        Text(stringResource(if (isReplaced) R.string.save_again else R.string.only_yours_saved))
    }
}

/** With the answer, because that decides whether the weight is used. */
@Composable
private fun described(
    weight: Weight,
    zone: ZoneId,
): String {
    val figure = stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams))
    val state =
        when {
            weight.deleted -> R.string.weight_is_deleted
            weight.use == true -> R.string.weight_is_approved
            weight.use == false -> R.string.weight_refused
            else -> null
        }
    return listOfNotNull(figure, state?.let { stringResource(it) }).joinToString(". ")
}

@Composable
internal fun CorrectWeight(
    form: WeightForm,
    /** The dog as it is now. Null while it is being read. */
    now: DogRecord?,
    today: LocalDate,
    onSave: (WeightDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val weight = now?.weightToCorrect(form.before.id)
    val isOther = weight != null && !weight.saysTheSameAs(form.before, form.zone)
    val obstacle: @Composable ColumnScope.() -> Unit = { CannotSaveYet(onTryAgain) }
    WeightDialog(
        title = stringResource(R.string.change_weight, form.dogName),
        initial = WeightDraft(kilosText(form.before.grams, decimalSeparator), form.before.day(form.zone)),
        birthDate = now?.dog?.birthDate,
        today = today,
        onSave = onSave,
        onClose = onClose,
        isWarned = form.isWarned && isOther,
        decidesSave = form to weight,
        obstacle = obstacle.takeIf { weight == null },
        news = if (isOther) WeightNews(form, now, weight) else null,
    )
}
